// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets

/**
 * Off-Heap Memory-Mapped (`MappedByteBuffer`) Binary Lexicon & Static Quantized Mandarin Bigram Engine.
 *
 * File format (`assets/crisptype_mmap.bin`, stored uncompressed `ZIP_STORED` in APK):
 * - Header (32 bytes, little-endian):
 *   [0..3]   Magic: 0x32425443 ("CTB2")
 *   [4..7]   Version: 1
 *   [8..11]  Bigram count `B` (sorted ascending by 64-bit FNV-1a composite key)
 *   [12..15] Bigram table byte offset
 *   [16..19] CN fast-entry count `C`
 *   [20..23] CN stream byte offset
 *   [24..27] EN fast-entry count `E`
 *   [28..31] EN stream byte offset
 *
 * - Bigram Table (`B * 12` bytes, zero-heap O(log B) binary search directly in OS page cache):
 *   Each record: `hash64: Long` (8 bytes) + `bonusScore: Int` (4 bytes).
 *   `hash64 = fnv1a64(prevWord + "\u0000" + nextWord)`.
 *
 * - Packed Binary CN & EN Streams:
 *   Pre-tokenized binary records (`u8 keyLen`, `keyBytes`, `u8 wordLen`, `wordBytes`, `i32 weight`)
 *   eliminating `BufferedReader.readLine()` and `String.split('\t')` regex/char-array churn on cold start.
 */
object BinaryMmapLexicon {
    private const val ASSET_NAME = "crisptype_mmap.bin"
    private const val MAGIC_CTB2 = 0x32425443
    private const val FNV_OFFSET_64 = -0x340d631b7bdddcdbL // 0xcbf29ce484222325UL
    private const val FNV_PRIME_64 = 0x100000001b3L

    @Volatile
    private var mappedBuffer: MappedByteBuffer? = null

    @Volatile
    private var bigramCount: Int = 0

    @Volatile
    private var bigramOffset: Int = 0

    fun isMappedHealthy(): Boolean = mappedBuffer != null && bigramCount > 0

    fun mapFileDirectly(binFile: java.io.File): Boolean {
        synchronized(this) {
            return try {
                java.io.RandomAccessFile(binFile, "r").use { raf ->
                    val buf = raf.channel.map(FileChannel.MapMode.READ_ONLY, 0L, raf.length())
                    buf.order(ByteOrder.LITTLE_ENDIAN)
                    if (buf.capacity() >= 32 && buf.getInt(0) == MAGIC_CTB2 && buf.getInt(4) == 1) {
                        bigramCount = buf.getInt(8)
                        bigramOffset = buf.getInt(12)
                        mappedBuffer = buf
                        true
                    } else false
                }
            } catch (_: Throwable) {
                false
            }
        }
    }

    fun ensureMapped(context: Context): Boolean {
        if (mappedBuffer != null) return true
        synchronized(this) {
            if (mappedBuffer != null) return true
            return try {
                context.assets.openFd(ASSET_NAME).use { afd ->
                    afd.createInputStream().use { fis ->
                        val buf = fis.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.length)
                        buf.order(ByteOrder.LITTLE_ENDIAN)
                        if (buf.capacity() >= 32 && buf.getInt(0) == MAGIC_CTB2 && buf.getInt(4) == 1) {
                            bigramCount = buf.getInt(8)
                            bigramOffset = buf.getInt(12)
                            mappedBuffer = buf
                            true
                        } else {
                            false
                        }
                    }
                }
            } catch (_: Throwable) {
                false
            }
        }
    }

    /**
     * Zero-allocation 64-bit FNV-1a hash over UTF-16 code units of `prevWord + '\u0000' + nextWord`.
     */
    fun computePairHash64(prevWord: String, nextWord: String): Long {
        var h = FNV_OFFSET_64
        for (i in 0 until prevWord.length) {
            val c = prevWord[i].code
            h = (h xor (c and 0xFF).toLong()) * FNV_PRIME_64
            h = (h xor ((c ushr 8) and 0xFF).toLong()) * FNV_PRIME_64
        }
        h = (h xor 0L) * FNV_PRIME_64
        for (i in 0 until nextWord.length) {
            val c = nextWord[i].code
            h = (h xor (c and 0xFF).toLong()) * FNV_PRIME_64
            h = (h xor ((c ushr 8) and 0xFF).toLong()) * FNV_PRIME_64
        }
        return h
    }

    /**
     * Queries the off-heap memory-mapped static Chinese Bigram table in O(log B) (< 0.004ms, 0 heap bytes).
     */
    fun queryStaticBigramBonus(context: Context?, prevWord: String?, nextWord: String): Int {
        if (prevWord.isNullOrEmpty() || nextWord.isEmpty()) return 0
        val buf = mappedBuffer ?: run {
            if (context != null && ensureMapped(context)) mappedBuffer else null
        } ?: return 0

        val count = bigramCount
        val base = bigramOffset
        if (count <= 0 || base <= 0) return 0

        val target = computePairHash64(prevWord, nextWord)
        var lo = 0
        var hi = count - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val recPos = base + mid * 12
            val midKey = buf.getLong(recPos)
            when {
                midKey < target -> lo = mid + 1
                midKey > target -> hi = mid - 1
                else -> return buf.getInt(recPos + 8)
            }
        }
        return 0
    }

    /**
     * Fast binary stream reader for pre-compiled CN & EN lexicons (avoids TSV line-splitting GC churn).
     */
    fun readPackedLexiconsIfPresent(
        context: Context,
        onCnEntry: (pinyin: String, word: String, weight: Int) -> Unit,
        onEnEntry: (lowerKey: String, word: String, weight: Int) -> Unit
    ): Boolean {
        if (!ensureMapped(context)) return false
        val rawBuf = mappedBuffer ?: return false
        return try {
            val dup: ByteBuffer = rawBuf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            val cnCount = dup.getInt(16)
            val cnOff = dup.getInt(20)
            val enCount = dup.getInt(24)
            val enOff = dup.getInt(28)
            if (cnCount <= 0 || cnOff < 32) return false

            val scratch = ByteArray(256)
            dup.position(cnOff)
            for (i in 0 until cnCount) {
                val kLen = dup.get().toInt() and 0xFF
                dup.get(scratch, 0, kLen)
                val py = String(scratch, 0, kLen, StandardCharsets.US_ASCII)
                val wLen = dup.get().toInt() and 0xFF
                dup.get(scratch, 0, wLen)
                val wd = String(scratch, 0, wLen, StandardCharsets.UTF_8)
                val wt = dup.getInt()
                onCnEntry(py, wd, wt)
            }

            if (enCount > 0 && enOff > cnOff) {
                dup.position(enOff)
                for (i in 0 until enCount) {
                    val kLen = dup.get().toInt() and 0xFF
                    dup.get(scratch, 0, kLen)
                    val lk = String(scratch, 0, kLen, StandardCharsets.US_ASCII)
                    val wLen = dup.get().toInt() and 0xFF
                    dup.get(scratch, 0, wLen)
                    val wd = String(scratch, 0, wLen, StandardCharsets.UTF_8)
                    val wt = dup.getInt()
                    onEnEntry(lk, wd, wt)
                }
            }
            true
        } catch (_: Throwable) {
            false
        }
    }
}
