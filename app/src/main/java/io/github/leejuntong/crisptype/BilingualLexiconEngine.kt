// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/**
 * CrispType (轻言) v1.5.0 — Contextual Bigram Language Model, Strict Quanpin-Over-Jianpin Hierarchy,
 * Log-Calibrated Rime-Ice + Tencent Phrase Merger & 26-Key QWERTY Spatial Typo Error-Correction Engine.
 */
class BilingualLexiconEngine(private val context: Context) {

    data class WordEntry(val word: String, val weight: Int)
    data class EnSpellItem(val word: String, val lower: String, val weight: Int, val charMask: Int)

    data class SyllableWordEntry(val word: String, val weight: Int, val syllables: Array<String>)

    data class SegmentedInput(val syllables: List<String>, val charEndOffsets: IntArray)

    data class Candidate(
        val text: String,
        val consumedLen: Int,
        val score: Int,
        val isEnglish: Boolean = false,
        val isTypoCorrected: Boolean = false
    )

    data class UserWordStat(var count: Int, var lastSeq: Long)
    data class CustomPhraseRecord(val segmentedPinyin: String, val word: String, var count: Int)

    @Volatile
    var isLoaded: Boolean = false
        private set

    private val lock = Any()
    private var exactSyllableMap = HashMap<String, MutableList<WordEntry>>(163840)
    private var exactCompactMap = HashMap<String, MutableList<WordEntry>>(163840)
    private var singleInitialMap = HashMap<String, MutableList<WordEntry>>(64)
    private var jianpinMap = HashMap<String, MutableList<WordEntry>>(32768)
    private var mixedInitialBucket = HashMap<String, MutableList<SyllableWordEntry>>(1024)
    private var enPrefixBucket = HashMap<String, MutableList<WordEntry>>(4096)
    private var enExactMap = HashMap<String, WordEntry>(32768)
    private var enSpellBuckets = Array<MutableList<EnSpellItem>>(24) { ArrayList() }
    private var corpusContinuationMap = HashMap<String, MutableList<WordEntry>>(24576)
    private var charPrimaryPinyin = HashMap<Char, String>(12288)
    private var speechHotwordByPinyin = HashMap<String, MutableList<String>>(512)
    @Volatile
    private var knownCjkWordSet: Set<String> = emptySet()

    private val loadingInFlight = AtomicBoolean(false)
    private val pendingForceReload = AtomicBoolean(false)
    private val pendingReadyCallbacks = CopyOnWriteArrayList<() -> Unit>()

    private var learningSeqCounter: Long = 1L
    private val userWordStats = ConcurrentHashMap<String, UserWordStat>()
    private val userQueryWordStats = ConcurrentHashMap<String, UserWordStat>()
    private val userBigramStats = ConcurrentHashMap<String, ConcurrentHashMap<String, UserWordStat>>()
    private val userCustomPhrases = ConcurrentHashMap<String, CustomPhraseRecord>()
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "CrispType-LexiconLoader").apply { isDaemon = true }
    }

    init {
        activeInstance = WeakReference(this)
        seedCoreEmergencyLexiconLocked()
        ContextualLexiconIntelligence.lexiconWordValidator = { term -> isKnownCjkWord(term) }
    }

    fun isKnownCjkWord(word: String): Boolean {
        if (word.length !in 2..6) return false
        return word in knownCjkWordSet
    }

    private fun seedCoreEmergencyLexiconLocked() {
        synchronized(lock) {
            if (exactSyllableMap.isNotEmpty()) return
            val seedSyl = HashMap<String, MutableList<WordEntry>>(2048)
            val seedComp = HashMap<String, MutableList<WordEntry>>(2048)
            val seedInit = HashMap<String, MutableList<WordEntry>>(64)
            val seedJp = HashMap<String, MutableList<WordEntry>>(1024)
            val seedMix = HashMap<String, MutableList<SyllableWordEntry>>(512)
            val seedKnown = HashSet<String>(1024)

            MandarinLexiconCalibration.forEachModernSingleChar { py, wStr, wt ->
                val entry = WordEntry(wStr, wt)
                seedSyl.getOrPut(py) { ArrayList(8) }.add(entry)
                seedComp.getOrPut(py) { ArrayList(8) }.add(entry)
                val k1 = py.substring(0, 1)
                val l1 = seedInit.getOrPut(k1) { ArrayList(24) }
                if (l1.size < 24 && l1.none { it.word == wStr }) l1.add(entry)
                if (py.startsWith("zh") || py.startsWith("ch") || py.startsWith("sh")) {
                    val k2 = py.substring(0, 2)
                    val l2 = seedInit.getOrPut(k2) { ArrayList(24) }
                    if (l2.size < 24 && l2.none { it.word == wStr }) l2.add(entry)
                }
            }
            for ( list in seedSyl.values ) list.sortByDescending { it.weight }
            for ( list in seedComp.values ) list.sortByDescending { it.weight }
            for ( list in seedInit.values ) list.sortByDescending { it.weight }

            val sortedPhrases = MandarinLexiconCalibration.CORE_MANDARIN_PHRASE_WEIGHTS.entries
                .sortedByDescending { it.value }
            for ((pair, wt) in sortedPhrases) {
                val pySeg = pair.first
                val word = pair.second
                val syls = pySeg.split('\'').filter { it.isNotEmpty() }
                if (syls.size < 2) continue
                seedKnown.add(word)
                val entry = WordEntry(word, wt)
                seedSyl.getOrPut(pySeg) { ArrayList(4) }.add(entry)
                seedComp.getOrPut(pySeg.replace("'", "")) { ArrayList(4) }.add(entry)
                val jpKey = buildString(syls.size) { for (s in syls) append(s[0]) }
                val jpList = seedJp.getOrPut(jpKey) { ArrayList(8) }
                if (jpList.size < 24) jpList.add(entry)
                val bKey = "${syls[0][0]}${syls[1][0]}"
                val bList = seedMix.getOrPut(bKey) { ArrayList(24) }
                if (bList.size < 64) bList.add(SyllableWordEntry(word, wt, syls.toTypedArray()))
            }

            exactSyllableMap = seedSyl
            exactCompactMap = seedComp
            singleInitialMap = seedInit
            jianpinMap = seedJp
            mixedInitialBucket = seedMix
            knownCjkWordSet = seedKnown
        }
    }

    companion object {
        @Volatile
        private var sharedSingleton: BilingualLexiconEngine? = null

        @Volatile
        private var activeInstance: WeakReference<BilingualLexiconEngine>? = null

        fun getSharedInstance(context: Context): BilingualLexiconEngine {
            sharedSingleton?.let { return it }
            synchronized(BilingualLexiconEngine::class.java) {
                sharedSingleton?.let { return it }
                val appCtx = context.applicationContext ?: context
                val created = BilingualLexiconEngine(appCtx)
                sharedSingleton = created
                return created
            }
        }

        private const val OVERLAY_DIR = "lexicons"
        private const val LEGACY_BROKEN_OVERLAY_V1 = "rime_ice_cn.tsv"
        private const val LEGACY_FLATTENED_OVERLAY_V2 = "rime_ice_cn_v2.tsv"
        private const val OVERLAY_CN = "rime_ice_cn_v3.tsv"
        private const val OVERLAY_EN = "rime_ice_en_v3.tsv"
        private const val OVERLAY_META = "rime_ice_meta_v3.txt"
        private const val ONLINE_HOTWORDS_CN = "online_hotwords_cn_v1.tsv"
        private const val ONLINE_HOTWORDS_EN = "online_hotwords_en_v1.tsv"
        private const val ONLINE_HOTWORDS_META = "online_hotwords_meta_v1.txt"
        private const val CUSTOM_HOTWORDS_FILE = "custom_hotwords_v1.txt"
        private const val USER_LEARNING_FILE_V2 = "user_learning_v2.tsv"

        private val RIME_ICE_URLS = listOf(
            "https://ghfast.top/https://github.com/iDvel/rime-ice/releases/download/nightly/full.zip",
            "https://github.com/iDvel/rime-ice/releases/download/nightly/full.zip"
        )

        private val FAST_HOTWORD_FEED_URLS: List<Pair<String, List<String>>> = listOf(
            "cn_hot" to listOf(
                "https://ghfast.top/https://raw.githubusercontent.com/gaboolic/rime-frost/master/cn_dicts_cell/exthot.dict.yaml",
                "https://raw.githubusercontent.com/gaboolic/rime-frost/master/cn_dicts_cell/exthot.dict.yaml"
            ),
            "cn_others" to listOf(
                "https://ghfast.top/https://raw.githubusercontent.com/iDvel/rime-ice/main/cn_dicts/others.dict.yaml",
                "https://raw.githubusercontent.com/iDvel/rime-ice/main/cn_dicts/others.dict.yaml"
            ),
            "en_ext" to listOf(
                "https://ghfast.top/https://raw.githubusercontent.com/iDvel/rime-ice/main/en_dicts/en_ext.dict.yaml",
                "https://raw.githubusercontent.com/iDvel/rime-ice/main/en_dicts/en_ext.dict.yaml"
            )
        )

        private val BUILTIN_VOICE_PROPER_HOTWORDS = listOf(
            "轻言", "能天使", "阿噗噜派", "Neon", "Astra", "Opus", "Sonnet", "Carbon", "OpenCode", "Windsurf", "MiniCPM", "MNN", "DeepSeek", "Gemini", "Claude", "ChatGPT", "豆包", "通义千问", "千问",
            "硅基流动", "阿里云百炼", "智谱清言", "月之暗面", "文心一言", "智能体", "具身智能",
            "思维链", "提示词", "多模态", "算力", "原生鸿蒙", "三折叠", "高阶智驾", "无图智驾",
            "固态电池", "低空经济", "宇树科技", "人形机器人", "黑神话悟空", "胖东来", "霸王茶姬",
            "泡泡玛特", "拉布布", "瑞幸咖啡", "库迪咖啡", "情绪价值", "松弛感", "草台班子", "谷子经济"
        )

        /**
         * Physical 26-Key QWERTY neighbor layout for mobile fat-finger typo correction.
         */
        private val QWERTY_NEIGHBORS: Map<Char, CharArray> = mapOf(
            'q' to charArrayOf('w', 'a'),
            'w' to charArrayOf('q', 'e', 'a', 's'),
            'e' to charArrayOf('w', 'r', 's', 'd'),
            'r' to charArrayOf('e', 't', 'd', 'f'),
            't' to charArrayOf('r', 'y', 'f', 'g'),
            'y' to charArrayOf('t', 'u', 'g', 'h'),
            'u' to charArrayOf('y', 'i', 'h', 'j'),
            'i' to charArrayOf('u', 'o', 'j', 'k'),
            'o' to charArrayOf('i', 'p', 'k', 'l'),
            'p' to charArrayOf('o', 'l'),
            'a' to charArrayOf('q', 'w', 's', 'z'),
            's' to charArrayOf('a', 'w', 'e', 'd', 'z', 'x'),
            'd' to charArrayOf('s', 'e', 'r', 'f', 'x', 'c'),
            'f' to charArrayOf('d', 'r', 't', 'g', 'c', 'v'),
            'g' to charArrayOf('f', 't', 'y', 'h', 'v', 'b'),
            'h' to charArrayOf('g', 'y', 'u', 'j', 'b', 'n'),
            'j' to charArrayOf('h', 'u', 'i', 'k', 'n', 'm'),
            'k' to charArrayOf('j', 'i', 'o', 'l', 'm'),
            'l' to charArrayOf('k', 'o', 'p'),
            'z' to charArrayOf('a', 's', 'x'),
            'x' to charArrayOf('z', 's', 'd', 'c'),
            'c' to charArrayOf('x', 'd', 'f', 'v'),
            'v' to charArrayOf('c', 'f', 'g', 'b'),
            'b' to charArrayOf('v', 'g', 'h', 'n'),
            'n' to charArrayOf('b', 'h', 'j', 'm'),
            'm' to charArrayOf('n', 'j', 'k')
        )

        private val PINYIN_VOWELS = charArrayOf('a', 'e', 'i', 'o', 'u')

        private fun purgeLegacyBrokenOverlays(context: Context) {
            val dir = File(context.filesDir, OVERLAY_DIR)
            runCatching { File(dir, LEGACY_BROKEN_OVERLAY_V1).delete() }
            runCatching { File(dir, LEGACY_FLATTENED_OVERLAY_V2).delete() }
            runCatching { File(dir, "rime_ice_meta_v2.txt").delete() }
        }

        fun getOverlayStatus(context: Context): Pair<Boolean, String> {
            purgeLegacyBrokenOverlays(context)
            val dir = File(context.filesDir, OVERLAY_DIR)
            val cn = File(dir, OVERLAY_CN)
            val meta = File(dir, OVERLAY_META)
            val hotMeta = File(dir, ONLINE_HOTWORDS_META)
            val hotSuffix = if (hotMeta.exists()) " · " + hotMeta.readText(Charsets.UTF_8).lines().firstOrNull().orEmpty() else ""
            return if (cn.exists() && cn.length() > 500_000L) {
                val desc = if (meta.exists()) meta.readText(Charsets.UTF_8).trim() else "已启用在线扩展词库"
                true to (desc + hotSuffix)
            } else {
                val builtInTotal = BinaryMmapLexicon.getTotalBuiltInCnCount(context) + BinaryMmapLexicon.getTotalBuiltInEnCount(context)
                val wan = (builtInTotal.coerceAtLeast(1_850_000) / 10_000)
                false to ("内置 ${wan} 万+ 现代全领域双语词库（含 2026 消费品牌与新热词）" + hotSuffix)
            }
        }

        fun resetToBuiltInLexicon(context: Context): String {
            purgeLegacyBrokenOverlays(context)
            val dir = File(context.filesDir, OVERLAY_DIR)
            runCatching { File(dir, OVERLAY_CN).delete() }
            runCatching { File(dir, OVERLAY_EN).delete() }
            runCatching { File(dir, OVERLAY_META).delete() }
            runCatching { File(dir, ONLINE_HOTWORDS_CN).delete() }
            runCatching { File(dir, ONLINE_HOTWORDS_EN).delete() }
            runCatching { File(dir, ONLINE_HOTWORDS_META).delete() }
            activeInstance?.get()?.reloadAsync()
            return "已恢复内置词库"
        }

        fun getUserLearningSummary(context: Context): String {
            val inst = activeInstance?.get()
            val customCnt = getCustomHotwordsList(context).size
            val customTag = if (customCnt > 0) " · $customCnt 个自定义热词" else ""
            if (inst != null && inst.isLoaded) {
                val qCnt = inst.userQueryWordStats.size
                val pCnt = inst.userCustomPhrases.size
                val bCnt = inst.userBigramStats.size
                return "已记录 $qCnt 项选词偏好 · $pCnt 个自造词 · $bCnt 组联想$customTag"
            }
            val f = File(context.filesDir, USER_LEARNING_FILE_V2)
            if (!f.exists()) return "自动记录常选词频、自造词与前后词搭配$customTag"
            val lines = runCatching { f.readLines(Charsets.UTF_8).size }.getOrDefault(0)
            return "本地已保存 $lines 条个人词频记录$customTag"
        }

        fun clearUserLearning(context: Context): String {
            runCatching { File(context.filesDir, USER_LEARNING_FILE_V2).delete() }
            runCatching { File(context.filesDir, "user_learning.tsv").delete() }
            activeInstance?.get()?.clearInMemoryLearning()
            return "已清空个人词频记忆"
        }

        fun getCustomHotwordsList(context: Context): List<String> {
            val f = File(File(context.filesDir, OVERLAY_DIR), CUSTOM_HOTWORDS_FILE)
            if (!f.exists()) return emptyList()
            return runCatching {
                f.readLines(Charsets.UTF_8).map { it.trim() }.filter { it.isNotEmpty() }
            }.getOrDefault(emptyList())
        }

        fun addCustomHotwords(context: Context, rawInput: String): Pair<Int, String> {
            val tokens = rawInput.split(Regex("[\\s,，、;；\\n\\r]+"))
                .map { it.trim() }
                .filter { it.length in 2..24 }
            if (tokens.isEmpty()) return 0 to "请输入至少 2 个字的热词（多个词可用空格或逗号分隔）"

            val dir = File(context.filesDir, OVERLAY_DIR).apply { mkdirs() }
            val f = File(dir, CUSTOM_HOTWORDS_FILE)
            val existing = LinkedHashSet<String>(getCustomHotwordsList(context))
            var added = 0
            for (t in tokens) {
                if (existing.add(t)) added++
            }
            f.writeText(existing.joinToString("\n"), Charsets.UTF_8)
            activeInstance?.get()?.reloadAsync()
            return added to "已同步 ${tokens.size} 个热词（打字与语音识别均已生效，当前共 ${existing.size} 个自定义热词）"
        }

        fun clearCustomHotwords(context: Context): String {
            val f = File(File(context.filesDir, OVERLAY_DIR), CUSTOM_HOTWORDS_FILE)
            runCatching { f.delete() }
            activeInstance?.get()?.reloadAsync()
            return "已清空自定义热词"
        }

        /**
         * Returns comma-joined top custom & proper-noun hotwords for Qwen3-ASR native `hotwords` biasing.
         */
        fun getVoiceHotwordsPromptString(context: Context, maxCount: Int = 55): String {
            val custom = getCustomHotwordsList(context)
            val merged = LinkedHashSet<String>()
            for (w in custom) if (w.length in 2..14) merged.add(w)
            for (w in BUILTIN_VOICE_PROPER_HOTWORDS) {
                if (merged.size >= maxCount) break
                merged.add(w)
            }
            return merged.take(maxCount).joinToString(",")
        }

        /**
         * Fast (<0.3ms) post-ASR exact-pinyin proper-noun & custom-hotword homophone rectifier:
         * When ASR outputs an exact same-pinyin sequence for a registered custom hotword or 3+ char proper hotword
         * (with at least 1 shared anchor character so normal phrases are never false-triggered), rectifies to the hotword!
         */
        fun rectifySpeechHotwords(transcript: String): String {
            val inst = activeInstance?.get() ?: return transcript
            if (!inst.isLoaded || transcript.length < 2) return transcript
            val charPy: HashMap<Char, String>
            val hotByPy: HashMap<String, MutableList<String>>
            synchronized(inst.lock) {
                charPy = inst.charPrimaryPinyin
                hotByPy = inst.speechHotwordByPinyin
            }
            if (hotByPy.isEmpty() || charPy.isEmpty()) return transcript

            val sb = StringBuilder(transcript.length)
            var i = 0
            val n = transcript.length
            while (i < n) {
                var replaced = false
                // Try longest hotword window first (6 down to 2 chars)
                val maxLen = min(6, n - i)
                for (wLen in maxLen downTo 2) {
                    val sub = transcript.substring(i, i + wLen)
                    if (sub.any { it.code !in 0x4E00..0x9FFF }) continue
                    val pyParts = ArrayList<String>(wLen)
                    var allMapped = true
                    for (ch in sub) {
                        val p = charPy[ch]
                        if (p == null) {
                            allMapped = false
                            break
                        }
                        pyParts.add(p)
                    }
                    if (!allMapped) continue
                    val pyKey = pyParts.joinToString("'")
                    val candidates = hotByPy[pyKey] ?: continue
                    val target = candidates.firstOrNull { hw ->
                        hw.length == wLen && hw != sub && (
                            // 2-char custom hotword requires 1 matching char; 3+ char hotword requires >= (wLen - 1) matching chars!
                            (wLen == 2 && (hw[0] == sub[0] || hw[1] == sub[1])) ||
                                (wLen >= 3 && hw.indices.count { idx -> hw[idx] == sub[idx] } >= wLen - 1)
                            )
                    }
                    if (target != null) {
                        sb.append(target)
                        i += wLen
                        replaced = true
                        break
                    }
                }
                if (!replaced) {
                    sb.append(transcript[i])
                    i++
                }
            }
            return sb.toString()
        }

        /**
         * Quietly refreshes online hotwords in background at most once every 72 hours when `autoSyncHotwords` is enabled.
         */
        fun maybeAutoSyncOnlineHotwords(context: Context, prefs: ImePrefs) {
            if (!prefs.autoSyncHotwords) return
            val dir = File(context.filesDir, OVERLAY_DIR)
            val f = File(dir, ONLINE_HOTWORDS_CN)
            val threeDaysMs = 72L * 3600_000L
            if (f.exists() && (System.currentTimeMillis() - f.lastModified()) < threeDaysMs) return
            syncOnlineHotwordsAsync(context, onProgress = {}, onComplete = { _, _ -> })
        }

        private fun buildBuiltInCharPinyinLookup(context: Context): HashMap<Char, String> {
            activeInstance?.get()?.let { inst ->
                val snapshot = synchronized(inst.lock) { HashMap(inst.charPrimaryPinyin) }
                if (snapshot.size >= 3000) return snapshot
            }
            val map = HashMap<Char, Pair<String, Int>>(12288)
            MandarinLexiconCalibration.forEachModernSingleChar { py, wStr, wt ->
                if (wStr.length == 1 && '\'' !in py) {
                    val ch = wStr[0]
                    val prev = map[ch]
                    if (prev == null || wt > prev.second) {
                        map[ch] = py to wt
                    }
                }
            }
            BinaryMmapLexicon.readPackedLexiconsIfPresent(
                context = context,
                onCnEntry = { py, word, wt ->
                    if (word.length == 1 && '\'' !in py) {
                        val ch = word[0]
                        val prev = map[ch]
                        if (prev == null || wt > prev.second) {
                            map[ch] = py to wt
                        }
                    }
                },
                onEnEntry = { _, _, _ -> }
            )
            val out = HashMap<Char, String>(map.size)
            for ((k, v) in map) out[k] = v.first
            return out
        }

        /**
         * Fast 1–2s incremental online hotword sync (~200 KB):
         * Pulls live Rime open-source network hotword & extended bilingual YAML feeds, preserves 0-weight hotwords,
         * auto-annotates unannotated Chinese phrases, and hot-reloads immediately!
         */
        fun syncOnlineHotwordsAsync(
            context: Context,
            onProgress: (String) -> Unit,
            onComplete: (Boolean, String) -> Unit
        ) {
            Thread({
                val dir = File(context.filesDir, OVERLAY_DIR).apply { mkdirs() }
                try {
                    val charPy = buildBuiltInCharPinyinLookup(context)
                    val cnHot = HashMap<Pair<String, String>, Int>(16384)
                    val enHot = HashMap<String, Pair<String, Int>>(8192)
                    var fetchedFeeds = 0

                    for ((feedType, urls) in FAST_HOTWORD_FEED_URLS) {
                        val tmpFile = File(dir, "hot_tmp_$feedType.yaml")
                        var ok = false
                        for (u in urls) {
                            try {
                                onProgress("正在同步在线热词源…")
                                downloadFileWithRedirects(u, tmpFile) { _ -> }
                                if (tmpFile.exists() && tmpFile.length() > 1000L) {
                                    ok = true
                                    break
                                }
                            } catch (_: Throwable) {
                            }
                        }
                        if (!ok) {
                            tmpFile.delete()
                            continue
                        }
                        fetchedFeeds++
                        val content = tmpFile.readText(Charsets.UTF_8)
                        tmpFile.delete()

                        if (feedType == "en_ext") {
                            parseRimeEnglishDictText(content, enHot, baseWeight = 2200)
                        } else {
                            parseRimeChineseDictText(content, charPy, cnHot, defaultHotwordWeight = 18_500)
                        }
                    }

                    if (fetchedFeeds == 0 || (cnHot.isEmpty() && enHot.isEmpty())) {
                        onComplete(false, "热词源连接超时，请检查网络后重试")
                        return@Thread
                    }

                    if (cnHot.isNotEmpty()) {
                        val tmpCn = File(dir, "$ONLINE_HOTWORDS_CN.tmp")
                        BufferedWriter(OutputStreamWriter(FileOutputStream(tmpCn), Charsets.UTF_8)).use { bw ->
                            for ((pair, wt) in cnHot.entries.sortedByDescending { it.value }) {
                                bw.write("${pair.second}\t${pair.first}\t$wt\n")
                            }
                        }
                        tmpCn.renameTo(File(dir, ONLINE_HOTWORDS_CN))
                    }
                    if (enHot.isNotEmpty()) {
                        val tmpEn = File(dir, "$ONLINE_HOTWORDS_EN.tmp")
                        BufferedWriter(OutputStreamWriter(FileOutputStream(tmpEn), Charsets.UTF_8)).use { bw ->
                            for ((k, pair) in enHot.entries.sortedByDescending { it.value.second }) {
                                bw.write("$k\t${pair.first}\t${pair.second}\n")
                            }
                        }
                        tmpEn.renameTo(File(dir, ONLINE_HOTWORDS_EN))
                    }

                    val totalSynced = cnHot.size + enHot.size
                    File(dir, ONLINE_HOTWORDS_META).writeText("已同步 $totalSynced 条在线热词", Charsets.UTF_8)
                    activeInstance?.get()?.reloadAsync()
                    onComplete(true, "已同步 $totalSynced 条最新网络与行业热词")
                } catch (e: Throwable) {
                    onComplete(false, "热词同步失败: ${e.message}")
                }
            }, "CrispType-HotwordSync").start()
        }

        /**
         * Imports any user-placed Rime `.dict.yaml` or plain-text `.txt` word lists from `Download/crisptype_dicts` or `Download`.
         */
        fun importLocalDictFiles(context: Context): Pair<Boolean, String> {
            return try {
                val dlRoot = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                val subDir = File(dlRoot, "crisptype_dicts")
                val candidates = ArrayList<File>()
                if (subDir.exists() && subDir.isDirectory) {
                    subDir.walkTopDown().filter { it.isFile && (it.name.endsWith(".yaml") || it.name.endsWith(".txt") || it.name.endsWith(".tsv")) }
                        .forEach { candidates.add(it) }
                }
                dlRoot?.listFiles()?.filter { it.isFile && it.name.endsWith(".dict.yaml") }?.forEach { candidates.add(it) }

                if (candidates.isEmpty()) {
                    return false to "未找到词表文件（可将 .dict.yaml 或 .txt 词表放入 Download/crisptype_dicts 目录）"
                }

                val dir = File(context.filesDir, OVERLAY_DIR).apply { mkdirs() }
                val charPy = buildBuiltInCharPinyinLookup(context)
                val cnHot = HashMap<Pair<String, String>, Int>(32768)
                val enHot = HashMap<String, Pair<String, Int>>(8192)

                // Preserve existing synced hotwords when merging local dict imports
                val existingCn = File(dir, ONLINE_HOTWORDS_CN)
                if (existingCn.exists()) {
                    existingCn.forEachLine(Charsets.UTF_8) { line ->
                        val p = line.split('\t')
                        if (p.size >= 3) cnHot[p[1] to p[0]] = (p[2].toIntOrNull() ?: 18_500).coerceAtMost(22_000)
                    }
                }

                var importedCount = 0
                for (f in candidates) {
                    val text = f.readText(Charsets.UTF_8)
                    val before = cnHot.size + enHot.size
                    parseRimeChineseDictText(text, charPy, cnHot, defaultHotwordWeight = 20_500)
                    parseRimeEnglishDictText(text, enHot, baseWeight = 2400)
                    importedCount += (cnHot.size + enHot.size - before).coerceAtLeast(0)
                }

                if (cnHot.isNotEmpty()) {
                    val tmpCn = File(dir, "$ONLINE_HOTWORDS_CN.tmp")
                    BufferedWriter(OutputStreamWriter(FileOutputStream(tmpCn), Charsets.UTF_8)).use { bw ->
                        for ((pair, wt) in cnHot.entries.sortedByDescending { it.value }) {
                            bw.write("${pair.second}\t${pair.first}\t$wt\n")
                        }
                    }
                    tmpCn.renameTo(existingCn)
                }
                if (enHot.isNotEmpty()) {
                    val tmpEn = File(dir, "$ONLINE_HOTWORDS_EN.tmp")
                    BufferedWriter(OutputStreamWriter(FileOutputStream(tmpEn), Charsets.UTF_8)).use { bw ->
                        for ((k, pair) in enHot.entries.sortedByDescending { it.value.second }) {
                            bw.write("$k\t${pair.first}\t${pair.second}\n")
                        }
                    }
                    tmpEn.renameTo(File(dir, ONLINE_HOTWORDS_EN))
                }
                File(dir, ONLINE_HOTWORDS_META).writeText("已导入 ${cnHot.size + enHot.size} 条扩展热词", Charsets.UTF_8)
                activeInstance?.get()?.reloadAsync()
                true to "已从 ${candidates.size} 个词表文件导入热词（共生效 ${cnHot.size + enHot.size} 条）"
            } catch (e: Throwable) {
                false to "导入词表失败: ${e.message}"
            }
        }

        private fun parseRimeChineseDictText(
            content: String,
            charPy: Map<Char, String>,
            outCn: MutableMap<Pair<String, String>, Int>,
            defaultHotwordWeight: Int
        ) {
            val hasYamlEnd = content.lineSequence().take(80).any { it.trim() == "..." }
            var inBody = !hasYamlEnd
            for (rawLine in content.lineSequence()) {
                val s = rawLine.trim()
                if (s == "...") {
                    inBody = true
                    continue
                }
                if (!inBody || s.isEmpty() || s.startsWith("#") || s.startsWith("---")) continue
                val cols = s.split('\t').map { it.trim() }
                val w = cols[0]
                if (w.length !in 2..10) continue
                if (w.any { it.code !in 0x4E00..0x9FFF }) continue

                var pyJoined = ""
                var rawWt = 0L
                if (cols.size >= 2) {
                    val c1 = cols[1]
                    if (c1.any { it in 'a'..'z' || it in 'A'..'Z' }) {
                        val parts = c1.lowercase().replace("'", " ").split(' ')
                            .filter { p -> p.isNotEmpty() && p.all { ch -> ch in 'a'..'z' } && p in VALID_SYLLABLE_SET }
                        if (parts.size == w.length) {
                            pyJoined = parts.joinToString("'")
                        }
                        if (cols.size >= 3) {
                            rawWt = cols[2].trimEnd('%').toDoubleOrNull()?.toLong() ?: 0L
                        }
                    } else {
                        rawWt = c1.trimEnd('%').toDoubleOrNull()?.toLong() ?: 0L
                    }
                }
                if (pyJoined.isEmpty()) {
                    val autoParts = ArrayList<String>(w.length)
                    var ok = true
                    for (ch in w) {
                        val p = charPy[ch]
                        if (p == null) {
                            ok = false
                            break
                        }
                        autoParts.add(p)
                    }
                    if (!ok) continue
                    pyJoined = autoParts.joinToString("'")
                }

                // Crucial fix: 0-weight / 1-weight entries in Rime hotword YAML dicts ARE active hotwords!
                val normWt = if (rawWt <= 10L) {
                    defaultHotwordWeight + rawWt.toInt() * 400
                } else {
                    max(defaultHotwordWeight, calibrateRimeCorpusWeight(rawWt * 6L, false))
                }
                val k = w to pyJoined
                val prev = outCn[k] ?: -1
                if (normWt > prev) outCn[k] = normWt
            }
        }

        private fun parseRimeEnglishDictText(
            content: String,
            outEn: MutableMap<String, Pair<String, Int>>,
            baseWeight: Int
        ) {
            val hasYamlEnd = content.lineSequence().take(80).any { it.trim() == "..." }
            var inBody = !hasYamlEnd
            var idx = 0
            for (rawLine in content.lineSequence()) {
                val s = rawLine.trim()
                if (s == "...") {
                    inBody = true
                    continue
                }
                if (!inBody || s.isEmpty() || s.startsWith("#") || s.startsWith("---")) continue
                val cols = s.split('\t')
                val word = cols[0].trim()
                if (word.length !in 2..28 || word.any { it.code > 127 }) continue
                val key = word.lowercase().filter { it.isLetterOrDigit() }
                if (key.length < 2) continue
                var wt = maxOf(200, baseWeight + (20000 - minOf(idx, 19000)) / 20)
                if (cols.size >= 3) {
                    wt = cols[2].trim().toDoubleOrNull()?.toInt()?.takeIf { it > 0 } ?: wt
                }
                val prev = outEn[key]
                if (prev == null || wt > prev.second) {
                    outEn[key] = word to wt
                }
                idx++
            }
        }

        private fun calibrateRimeCorpusWeight(rawWt: Long, isSingleChar: Boolean): Int {
            val safe = max(1L, rawWt)
            val lg = ln(1.0 + safe.toDouble())
            val scaled = if (isSingleChar) {
                (lg * lg * 810.0 + 250.0).toInt()
            } else {
                (lg * lg * 790.0 + 600.0).toInt()
            }
            return scaled.coerceIn(200, 242_000)
        }

        fun downloadOnlineRimeIceAsync(
            context: Context,
            onProgress: (String) -> Unit,
            onComplete: (Boolean, String) -> Unit
        ) {
            Thread({
                purgeLegacyBrokenOverlays(context)
                val dir = File(context.filesDir, OVERLAY_DIR)
                dir.mkdirs()
                val tmpZip = File(dir, "rime_ice_tmp.zip")
                try {
                    var downloaded = false
                    var lastErr = ""
                    for (u in RIME_ICE_URLS) {
                        try {
                            onProgress("正在连接在线词库源…")
                            downloadFileWithRedirects(u, tmpZip) { mb ->
                                onProgress("正在下载完整扩展词库 (${String.format("%.1f", mb)} MB)…")
                            }
                            if (tmpZip.exists() && tmpZip.length() > 5_000_000L) {
                                downloaded = true
                                break
                            }
                        } catch (e: Throwable) {
                            lastErr = e.message ?: e.javaClass.simpleName
                        }
                    }
                    if (!downloaded) {
                        onComplete(false, "下载失败 ($lastErr)，请检查网络后重试")
                        return@Thread
                    }

                    onProgress("正在解析基础词库与现代扩展热词…")
                    val cnMap = HashMap<Pair<String, String>, Int>(450_000)
                    val enMap = HashMap<String, Pair<String, Int>>(32_768)
                    val charBestPy = HashMap<Char, Pair<String, Long>>(12_288)
                    // Pre-seed with built-in 8105 character table so tencent.dict.yaml never misses chars regardless of zip order!
                    for ((ch, py) in buildBuiltInCharPinyinLookup(context)) {
                        charBestPy[ch] = py to 50L
                    }
                    var tencentBytes: ByteArray? = null

                    val annotatedFiles = setOf(
                        "cn_dicts/8105.dict.yaml",
                        "cn_dicts/base.dict.yaml",
                        "cn_dicts/ext.dict.yaml",
                        "cn_dicts/others.dict.yaml"
                    )

                    ZipInputStream(BufferedInputStream(FileInputStream(tmpZip), 65536)).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            val name = entry.name
                            val matchedCn = annotatedFiles.firstOrNull { name == it || name.endsWith("/$it") }
                            if (!entry.isDirectory && matchedCn != null) {
                                val entryBytes = readCurrentZipEntryBytes(zis)
                                val isSingle = matchedCn.endsWith("8105.dict.yaml")
                                var inBody = false
                                for (rawLine in entryBytes.toString(Charsets.UTF_8).lineSequence()) {
                                    val s = rawLine.trim()
                                    if (s == "...") {
                                        inBody = true
                                        continue
                                    }
                                    if (!inBody || s.isEmpty() || s.startsWith("#")) continue
                                    val t1 = s.indexOf('\t')
                                    if (t1 <= 0) continue
                                    val t2 = s.indexOf('\t', t1 + 1)
                                    val w = s.substring(0, t1).trim()
                                    if (w.length !in 1..8) continue
                                    val pyRaw = (if (t2 > t1) s.substring(t1 + 1, t2) else s.substring(t1 + 1)).trim()
                                    if (pyRaw == "zhei" || pyRaw == "nei") continue
                                    var rawWt = 60L
                                    if (t2 > t1) {
                                        val wStr = s.substring(t2 + 1).trim().trimEnd('%')
                                        rawWt = wStr.toDoubleOrNull()?.toLong() ?: 60L
                                    }
                                    val pyParts = pyRaw.lowercase().split(' ').filter { part ->
                                        part.isNotEmpty() && part.all { it in 'a'..'z' }
                                    }
                                    if (pyParts.size != w.length && isSingle) continue
                                    if (pyParts.isNotEmpty()) {
                                        if (isSingle && w.length == 1) {
                                            val ch = w[0]
                                            val prevBest = charBestPy[ch]
                                            if (prevBest == null || rawWt > prevBest.second) {
                                                charBestPy[ch] = pyParts[0] to rawWt
                                            }
                                        }
                                        // Preserve 0-weight new words in ext.dict.yaml / others.dict.yaml with clean 28,000 floor!
                                        val normWt = if (!isSingle && rawWt <= 5L) 28_000 else calibrateRimeCorpusWeight(rawWt, isSingle)
                                        val k = w to pyParts.joinToString("'")
                                        val prev = cnMap[k] ?: -1
                                        if (normWt > prev) cnMap[k] = normWt
                                    }
                                }
                            } else if (!entry.isDirectory && (name == "cn_dicts/tencent.dict.yaml" || name.endsWith("/cn_dicts/tencent.dict.yaml"))) {
                                tencentBytes = readCurrentZipEntryBytes(zis)
                            } else if (!entry.isDirectory && (name.endsWith("en_dicts/en.dict.yaml") || name.endsWith("en_dicts/en_ext.dict.yaml"))) {
                                val entryBytes = readCurrentZipEntryBytes(zis)
                                val baseW = if (name.endsWith("en_ext.dict.yaml")) 2000 else 1000
                                parseRimeEnglishDictText(entryBytes.toString(Charsets.UTF_8), enMap, baseW)
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                    }

                    // Fixed Tencent modern phrase importer: tencent.dict.yaml uses weight=100 (previously skipped by rawWt < 115L!)
                    tencentBytes?.let { tBytes ->
                        var inBody = false
                        var addedTencent = 0
                        for (rawLine in tBytes.toString(Charsets.UTF_8).lineSequence()) {
                            val s = rawLine.trim()
                            if (s == "...") {
                                inBody = true
                                continue
                            }
                            if (!inBody || s.isEmpty() || s.startsWith("#")) continue
                            val cols = s.split('\t')
                            val w = cols[0].trim()
                            if (w.length !in 2..6) continue
                            if (w.any { it.code !in 0x4E00..0x9FFF }) continue
                            val rawWt = cols.lastOrNull()?.trim()?.toLongOrNull()?.takeIf { cols.size >= 2 } ?: 100L
                            if (rawWt < 50L) continue
                            val pyList = ArrayList<String>(w.length)
                            var allOk = true
                            for (ch in w) {
                                val p = charBestPy[ch]?.first
                                if (p == null) {
                                    allOk = false
                                    break
                                }
                                pyList.add(p)
                            }
                            if (allOk) {
                                val key = w to pyList.joinToString("'")
                                // Preserve file order boost (sorted by frequency in tencent.dict.yaml) so top phrases rank higher
                                val orderBonus = ((130_000 - addedTencent).coerceAtLeast(0)) / 12
                                val normWt = max(46_000 + orderBonus, calibrateRimeCorpusWeight(rawWt * 8L, false))
                                val prev = cnMap[key] ?: -1
                                if (normWt > prev) {
                                    cnMap[key] = normWt
                                    addedTencent++
                                }
                                if (addedTencent >= 130_000) break
                            }
                        }
                    }

                    val singles = cnMap.entries.filter { it.key.first.length == 1 }.sortedByDescending { it.value }
                    val multis = cnMap.entries.filter { it.key.first.length >= 2 }
                        .sortedWith(compareByDescending<Map.Entry<Pair<String, String>, Int>> { it.value }.thenBy { it.key.first.length })
                        .take(330_000)
                    val sortedCn = (singles + multis).sortedByDescending { it.value }

                    val tmpCn = File(dir, "$OVERLAY_CN.tmp")
                    BufferedWriter(OutputStreamWriter(FileOutputStream(tmpCn), Charsets.UTF_8), 65536).use { bw ->
                        for (e in sortedCn) {
                            bw.write(e.key.second)
                            bw.write("\t")
                            bw.write(e.key.first)
                            bw.write("\t")
                            bw.write(e.value.toString())
                            bw.write("\n")
                        }
                    }
                    tmpCn.renameTo(File(dir, OVERLAY_CN))

                    val enCount = enMap.size.coerceAtMost(32_000)
                    if (enMap.isNotEmpty()) {
                        val tmpEn = File(dir, "$OVERLAY_EN.tmp")
                        BufferedWriter(OutputStreamWriter(FileOutputStream(tmpEn), Charsets.UTF_8), 32768).use { bw ->
                            for ((k, pair) in enMap.entries.sortedByDescending { it.value.second }.take(32_000)) {
                                bw.write(k)
                                bw.write("\t")
                                bw.write(pair.first)
                                bw.write("\t")
                                bw.write(pair.second.toString())
                                bw.write("\n")
                            }
                        }
                        tmpEn.renameTo(File(dir, OVERLAY_EN))
                    }

                    val totalWan = (sortedCn.size + enCount) / 10000.0
                    val summary = String.format("已启用扩展词库（共 %.1f 万词条）", totalWan)
                    File(dir, OVERLAY_META).writeText(summary, Charsets.UTF_8)
                    tmpZip.delete()

                    // Also trigger fast online hotword feed merge right after
                    activeInstance?.get()?.reloadAsync()
                    onComplete(true, String.format("扩展词库已更新（%.1f 万词条生效）", totalWan))
                } catch (e: Throwable) {
                    tmpZip.delete()
                    onComplete(false, "解析失败: ${e.message}")
                }
            }, "CrispType-LexiconImporter").start()
        }

        private fun readCurrentZipEntryBytes(zis: ZipInputStream): ByteArray {
            val bos = ByteArrayOutputStream(262144)
            val buf = ByteArray(16384)
            while (true) {
                val n = zis.read(buf)
                if (n < 0) break
                bos.write(buf, 0, n)
            }
            return bos.toByteArray()
        }

        private fun downloadFileWithRedirects(urlStr: String, dest: File, onMb: (Double) -> Unit) {
            var currentUrl = urlStr
            var redirects = 0
            while (redirects < 6) {
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 45000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "CrispType-Android/1.5.0")
                }
                val code = conn.responseCode
                if (code in 301..308) {
                    val loc = conn.getHeaderField("Location") ?: throw IllegalStateException("Redirect missing Location")
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    conn.disconnect()
                    redirects++
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    conn.disconnect()
                    throw IllegalStateException("HTTP $code")
                }
                conn.inputStream.use { ins ->
                    FileOutputStream(dest).use { outs ->
                        val buf = ByteArray(32768)
                        var total = 0L
                        var lastReport = 0L
                        while (true) {
                            val n = ins.read(buf)
                            if (n < 0) break
                            outs.write(buf, 0, n)
                            total += n
                            if (total - lastReport >= 512 * 1024L) {
                                lastReport = total
                                onMb(total / (1024.0 * 1024.0))
                            }
                        }
                    }
                }
                conn.disconnect()
                return
            }
            throw IllegalStateException("Too many redirects")
        }

        private val VALID_SYLLABLES = arrayOf(
            "zhuang", "shuang", "chuang",
            "zhong", "zheng", "zhang", "zhuan", "zhuai", "zhao", "zhan", "zhai", "zhua", "zhuo", "zhui", "zhun", "zhou", "zhei", "zhen",
            "chong", "cheng", "chang", "chuan", "chuai", "chao", "chan", "chai", "chua", "chuo", "chui", "chun", "chou", "chen",
            "shong", "sheng", "shang", "shuan", "shuai", "shao", "shan", "shai", "shua", "shuo", "shui", "shun", "shou", "shei", "shen",
            "liang", "niang", "jiang", "qiang", "xiang", "guang", "kuang", "huang", "xiong", "qiong", "jiong",
            "zong", "zeng", "zang", "zuan", "zao", "zan", "zai", "zuo", "zui", "zun", "zou", "zei", "zen",
            "cong", "ceng", "cang", "cuan", "cao", "can", "cai", "cuo", "cui", "cun", "cou", "cen",
            "song", "seng", "sang", "suan", "sao", "san", "sai", "suo", "sui", "sun", "sou", "sen",
            "dong", "deng", "dang", "ding", "dian", "diao", "duan", "dao", "dan", "dai", "duo", "dui", "dun", "dou", "dei", "den", "dia", "die", "diu",
            "tong", "teng", "tang", "ting", "tian", "tiao", "tuan", "tao", "tan", "tai", "tuo", "tui", "tun", "tou", "tei", "tie",
            "nong", "neng", "nang", "ning", "nian", "niao", "nuan", "nao", "nan", "nai", "nuo", "nou", "nei", "nen", "nie", "niu", "nin", "nve", "nue",
            "long", "leng", "lang", "ling", "lian", "liao", "luan", "lao", "lan", "lai", "luo", "lou", "lei", "lie", "liu", "lia", "lin", "lve", "lue", "lun", "lo",
            "gong", "geng", "gang", "guan", "guai", "gao", "gan", "gai", "gua", "guo", "gui", "gun", "gou", "gei", "gen",
            "kong", "keng", "kang", "kuan", "kuai", "kao", "kan", "kai", "kua", "kuo", "kui", "kun", "kou", "kei", "ken",
            "hong", "heng", "hang", "huan", "huai", "hao", "han", "hai", "hua", "huo", "hui", "hun", "hou", "hei", "hen",
            "jing", "jia", "jie", "jiu", "jiao", "jian", "jin", "juan", "jue", "jun",
            "qing", "qia", "qie", "qiu", "qiao", "qian", "qin", "quan", "que", "qun",
            "xing", "xia", "xie", "xiu", "xiao", "xian", "xin", "xuan", "xue", "xun",
            "bing", "bang", "beng", "bao", "ban", "bai", "bei", "ben", "bie", "biao", "bian", "bin",
            "ping", "pang", "peng", "pao", "pan", "pai", "pei", "pen", "pie", "piao", "pian", "pin", "pou",
            "ming", "mang", "meng", "mao", "man", "mai", "mei", "men", "mie", "miu", "miao", "mian", "min", "mou",
            "fang", "feng", "fan", "fai", "fei", "fen", "fou", "fiao",
            "wang", "weng", "wan", "wai", "wei", "wen",
            "yang", "yong", "ying", "yao", "yan", "you", "yin", "yuan", "yue", "yun",
            "rong", "reng", "rang", "rao", "ran", "ruo", "rui", "run", "rou", "ren", "ruan",
            "zhi", "zha", "zhe", "zhu", "chi", "cha", "che", "chu", "shi", "sha", "she", "shu",
            "zi", "za", "ze", "zu", "ci", "ca", "ce", "cu", "si", "sa", "se", "su",
            "ba", "bo", "bi", "bu", "pa", "po", "pi", "pu", "ma", "mo", "me", "mi", "mu", "fa", "fo", "fu",
            "da", "de", "di", "du", "ta", "te", "ti", "tu", "na", "ne", "ni", "nu", "nv", "la", "le", "li", "lu", "lv",
            "ga", "ge", "gu", "ka", "ke", "ku", "ha", "he", "hu",
            "ji", "ju", "qi", "qu", "xi", "xu", "ri", "re", "ru",
            "yi", "ya", "ye", "yo", "yu", "wu", "wa", "wo",
            "ang", "eng", "ai", "ei", "ao", "ou", "an", "en", "er", "a", "o", "e"
        )

        private val VALID_SYLLABLE_SET: HashSet<String> = VALID_SYLLABLES.toHashSet()
        fun getValidSyllableSet(): Set<String> = VALID_SYLLABLE_SET
        fun reloadActiveFromBackup() {
            activeInstance?.get()?.reloadAllWithUserLearningAsync()
        }
        private val SYLLABLE_PREFIX_SET: HashSet<String> = HashSet<String>(512).apply {
            for (s in VALID_SYLLABLES) {
                for (k in 1 until s.length) add(s.substring(0, k))
            }
        }
        private val INITIAL_CONSONANTS = "bpmfdtnlgkhjqxrzcsyw"

        private val DEFAULT_CN_BIGRAMS: Map<String, List<String>> = mapOf(
            "我" to listOf("们", "的", "要", "想", "在", "觉得", "已经", "现在", "可以", "看", "知道", "也"),
            "我们" to listOf("的", "可以", "要", "现在", "一起", "已经", "需要", "今天", "先", "也"),
            "你" to listOf("好", "的", "们", "可以", "看看", "在", "觉得", "说", "怎么", "要"),
            "你们" to listOf("的", "可以", "现在", "在", "有", "今天"),
            "他" to listOf("们", "的", "说", "在", "已经", "也"),
            "她" to listOf("的", "们", "说", "在", "已经", "也"),
            "这" to listOf("个", "样", "里", "下面", "种", "次", "边", "是", "些"),
            "这个" to listOf("问题", "功能", "时候", "可以", "地方", "怎么", "是", "很"),
            "这样" to listOf("子", "的", "可以", "就", "做", "吧"),
            "那" to listOf("个", "么", "样", "里", "边", "就", "种"),
            "不" to listOf("是", "会", "要", "能", "够", "甚", "好", "知道", "用", "可以"),
            "不是" to listOf("很", "太", "说", "因为", "这个", "一个"),
            "不甚" to listOf("理想", "了解", "满意", "清楚"),
            "没" to listOf("有", "事", "关系", "问题", "办法", "做"),
            "没有" to listOf("做", "问题", "办法", "关系", "什么", "出现", "适配"),
            "可以" to listOf("吗", "的", "直接", "试试", "看看", "用", "先", "把"),
            "需要" to listOf("我", "修改", "注意", "什么", "重新", "一个"),
            "希望" to listOf("能", "能够", "可以", "你", "大家"),
            "现在" to listOf("可以", "已经", "按键", "似乎", "在", "怎么", "开始", "还是"),
            "目前" to listOf("已经", "还", "的", "这个", "来看", "没有"),
            "今天" to listOf("晚上", "下午", "上午", "有", "去", "怎么"),
            "明天" to listOf("见", "上午", "下午", "晚上", "有", "去"),
            "已经" to listOf("可以", "完成", "好了", "发了", "把", "在"),
            "什么" to listOf("时候", "意思", "样", "东西", "问题", "情况"),
            "怎么" to listOf("样", "办", "回事", "做", "提升", "设计"),
            "为" to listOf("什么", "了", "止"),
            "为什么" to listOf("首字", "会", "不", "没有", "要", "我"),
            "因为" to listOf("我", "这个", "现在", "没有", "它"),
            "所以" to listOf("我", "需要", "可以", "就", "现在"),
            "但是" to listOf("我", "现在", "还是", "没有", "这个"),
            "如果" to listOf("有", "你", "可以", "没有", "需要"),
            "虽然" to listOf("但是", "没有", "很", "现在"),
            "而且" to listOf("还", "很", "可以", "也"),
            "或者" to listOf("直接", "用", "是", "我们"),
            "另外" to listOf("我", "现在", "目前", "还有", "一个", "需要"),
            "此外" to listOf("现在", "还", "我们", "还有"),
            "然后" to listOf("词库", "智能", "功能", "再", "把", "我", "就"),
            "觉得" to listOf("有点", "很", "这个", "可以", "还是", "不错"),
            "感觉" to listOf("效果", "很", "有点", "还不错", "可以"),
            "效果" to listOf("不甚理想", "很好", "不错", "还是", "怎么"),
            "谢谢" to listOf("你", "大家", "啦", "老板", "支持"),
            "不好" to listOf("意思", "看", "用"),
            "麻烦" to listOf("你", "帮我", "看一下", "发一下"),
            "全面屏" to listOf("适配", "的", "手势", "底部"),
            "智能" to listOf("纠错", "联想", "识别", "词库"),
            "打字" to listOf("快", "按错", "的时候", "速度", "体验"),
            "按键" to listOf("觉得", "有点", "声音", "震动", "失灵"),
            "识别" to listOf("不到", "率", "准确", "速度", "语种"),
            "功能" to listOf("按键", "行", "很", "比较"),
            "首字" to listOf("不是", "是", "候选"),
            "输入" to listOf("法", "框", "内容", "模式", "速度"),
            "输入法" to listOf("设置", "键盘", "词库", "功能"),
            "输入框" to listOf("里面", "字体", "内容", "显示"),
            "候选" to listOf("词", "框", "栏", "字"),
            "选词" to listOf("功能", "记忆", "准确", "体验"),
            "词库" to listOf("就算", "不够", "增强", "更新"),
            "键盘" to listOf("高度", "布局", "大小", "底部", "模式"),
            "单手" to listOf("模式", "操作", "打字", "键盘"),
            "语音" to listOf("输入", "识别", "大模型", "流式", "转文字"),
            "流式" to listOf("输出", "语音", "识别", "上屏"),
            "大写" to listOf("锁定", "字母", "固化", "状态"),
            "小写" to listOf("字母", "状态", "模式"),
            "剪贴" to listOf("板", "历史"),
            "常用" to listOf("语", "功能", "符号"),
            "符号" to listOf("面板", "表情", "大全"),
            "设置" to listOf("界面", "里面", "功能"),
            "手机" to listOf("打开", "上", "屏幕", "全面屏"),
            "打开" to listOf("设置", "看看", "应用", "键盘"),
            "上滑" to listOf("的时候", "特效", "输入", "符号"),
            "轻言" to listOf("输入法", "键盘", "语音", "双语"),
            "也" to listOf("是", "有", "可以", "不", "会", "好", "没"),
            "是" to listOf("的", "不是", "一个", "因为", "什么", "在"),
            "在" to listOf("输入框", "手机", "哪里", "一起", "这里"),
            "有" to listOf("点", "时候", "没有", "一个", "一些", "问题"),
            "有点" to listOf("卡", "冗余", "小", "少", "奇怪", "慢"),
            "很" to listOf("好", "多", "快", "方便", "理想", "喜欢"),
            "一" to listOf("个", "下", "起", "点", "样", "直", "定"),
            "一下" to listOf("吧", "看看", "可以", "子"),
            "看" to listOf("看", "一下", "到", "起来", "见"),
            "把" to listOf("它", "这个", "输入框", "词库", "字体"),
            "给" to listOf("我", "你", "常选的", "大家"),
            "能" to listOf("力", "不能", "够", "有", "用"),
            "会" to listOf("识别不到", "不会", "有", "自动", "出现"),
            "要" to listOf("有", "不要", "是", "去", "求"),
            "去" to listOf("看看", "掉", "哪", "做"),
            "好" to listOf("的", "吧", "像", "看", "用", "了"),
            "对" to listOf("了", "不对", "于", "吧")
        )

        private val EN_COMMON_SPELL_FIXES: Map<String, List<String>> = mapOf(
            "tpye" to listOf("type", "typed"),
            "teh" to listOf("the"),
            "recieve" to listOf("receive"),
            "beleive" to listOf("believe"),
            "acheive" to listOf("achieve"),
            "wierd" to listOf("weird"),
            "definately" to listOf("definitely"),
            "definatly" to listOf("definitely"),
            "definitly" to listOf("definitely"),
            "seperate" to listOf("separate"),
            "occured" to listOf("occurred"),
            "occurence" to listOf("occurrence"),
            "accomodate" to listOf("accommodate"),
            "acommodate" to listOf("accommodate"),
            "enviroment" to listOf("environment"),
            "goverment" to listOf("government"),
            "tommorow" to listOf("tomorrow"),
            "tomorow" to listOf("tomorrow"),
            "becuase" to listOf("because"),
            "beacuse" to listOf("because"),
            "untill" to listOf("until"),
            "thier" to listOf("their"),
            "wich" to listOf("which"),
            "whcih" to listOf("which"),
            "frist" to listOf("first"),
            "calender" to listOf("calendar"),
            "grammer" to listOf("grammar"),
            "independance" to listOf("independence"),
            "persue" to listOf("pursue"),
            "neccessary" to listOf("necessary"),
            "necesary" to listOf("necessary"),
            "adress" to listOf("address"),
            "begining" to listOf("beginning"),
            "buisness" to listOf("business"),
            "collegue" to listOf("colleague"),
            "comming" to listOf("coming"),
            "concious" to listOf("conscious"),
            "curiousity" to listOf("curiosity"),
            "disapoint" to listOf("disappoint"),
            "embarass" to listOf("embarrass"),
            "existance" to listOf("existence"),
            "foriegn" to listOf("foreign"),
            "freind" to listOf("friend"),
            "garantee" to listOf("guarantee"),
            "happend" to listOf("happened"),
            "immediatly" to listOf("immediately"),
            "knowlege" to listOf("knowledge"),
            "liason" to listOf("liaison"),
            "maintenence" to listOf("maintenance"),
            "millenium" to listOf("millennium"),
            "noticable" to listOf("noticeable"),
            "oppurtunity" to listOf("opportunity"),
            "parliment" to listOf("parliament"),
            "posession" to listOf("possession"),
            "prefered" to listOf("preferred"),
            "priviledge" to listOf("privilege"),
            "publically" to listOf("publicly"),
            "recomend" to listOf("recommend"),
            "reccomend" to listOf("recommend"),
            "refered" to listOf("referred"),
            "religous" to listOf("religious"),
            "remeber" to listOf("remember"),
            "resistence" to listOf("resistance"),
            "senseable" to listOf("sensible"),
            "succesful" to listOf("successful"),
            "successfull" to listOf("successful"),
            "suprise" to listOf("surprise"),
            "tendancy" to listOf("tendency"),
            "therefor" to listOf("therefore"),
            "threshhold" to listOf("threshold"),
            "truely" to listOf("truly"),
            "unfortunatly" to listOf("unfortunately"),
            "alot" to listOf("a lot", "allot"),
            "dont" to listOf("don't"),
            "cant" to listOf("can't"),
            "wont" to listOf("won't"),
            "didnt" to listOf("didn't"),
            "doesnt" to listOf("doesn't"),
            "isnt" to listOf("isn't"),
            "arent" to listOf("aren't"),
            "wasnt" to listOf("wasn't"),
            "werent" to listOf("weren't"),
            "havent" to listOf("haven't"),
            "hasnt" to listOf("hasn't"),
            "hadnt" to listOf("hadn't"),
            "wouldnt" to listOf("wouldn't"),
            "couldnt" to listOf("couldn't"),
            "shouldnt" to listOf("shouldn't"),
            "im" to listOf("I'm"),
            "ive" to listOf("I've"),
            "ill" to listOf("I'll"),
            "youre" to listOf("you're"),
            "theyre" to listOf("they're"),
            "weve" to listOf("we've"),
            "thats" to listOf("that's"),
            "whats" to listOf("what's"),
            "heres" to listOf("here's"),
            "theres" to listOf("there's")
        )

        private fun computeAlphaMask(s: String): Int {
            var m = 0
            for (ch in s) {
                val idx = ch - 'a'
                if (idx in 0..25) m = m or (1 shl idx)
            }
            return m
        }

        private fun isPhoneticConfusable(a: Char, b: Char): Boolean {
            val vowels = "aeiouy"
            if (a in vowels && b in vowels) return true
            return (a == 'c' && (b == 's' || b == 'k')) ||
                (b == 'c' && (a == 's' || a == 'k')) ||
                (a == 's' && b == 'z') || (a == 'z' && b == 's') ||
                (a == 'f' && b == 'v') || (a == 'v' && b == 'f') ||
                (a == 'm' && b == 'n') || (a == 'n' && b == 'm')
        }

        private fun isQwertyNeighborChar(a: Char, b: Char): Boolean {
            val arr = QWERTY_NEIGHBORS[a] ?: return false
            for (c in arr) if (c == b) return true
            return false
        }

        private val DEFAULT_EN_BIGRAMS: Map<String, List<String>> = mapOf(
            "i" to listOf("am", "think", "want", "need", "have", "will", "can"),
            "you" to listOf("can", "are", "have", "want", "need", "know"),
            "we" to listOf("can", "need", "have", "will", "are", "should"),
            "it" to listOf("is", "works", "looks", "will", "can"),
            "this" to listOf("is", "one", "feature", "works", "looks"),
            "thank" to listOf("you", "goodness"),
            "thanks" to listOf("for", "a", "so"),
            "how" to listOf("to", "are", "much", "about", "many"),
            "what" to listOf("is", "are", "about", "do"),
            "why" to listOf("is", "are", "not", "did"),
            "can" to listOf("you", "we", "be", "i"),
            "please" to listOf("check", "let", "help", "fix", "send"),
            "let" to listOf("me", "us", "it")
        )
    }

    fun clearInMemoryLearning() {
        userWordStats.clear()
        userQueryWordStats.clear()
        userBigramStats.clear()
        userCustomPhrases.clear()
        reloadAsync()
    }

    fun isHealthyFullLexiconLoaded(): Boolean {
        if (!isLoaded) return false
        synchronized(lock) {
            return exactSyllableMap.size >= 8_000 && enExactMap.size >= 5_000
        }
    }

    fun ensureHealthyOrReloadAsync(onReady: (() -> Unit)? = null) {
        if (isHealthyFullLexiconLoaded()) {
            onReady?.invoke()
            return
        }
        triggerFullLoadInternal(forceReload = false, reloadUserLearning = !isLoaded, onReady = onReady)
    }

    fun loadAsync(onReady: (() -> Unit)? = null) {
        if (isHealthyFullLexiconLoaded()) {
            onReady?.invoke()
            return
        }
        triggerFullLoadInternal(forceReload = false, reloadUserLearning = true, onReady = onReady)
    }

    fun reloadAllWithUserLearningAsync(onReady: (() -> Unit)? = null) {
        userWordStats.clear()
        userQueryWordStats.clear()
        userBigramStats.clear()
        userCustomPhrases.clear()
        triggerFullLoadInternal(forceReload = true, reloadUserLearning = true, onReady = onReady)
    }

    fun reloadAsync(onReady: (() -> Unit)? = null) {
        triggerFullLoadInternal(forceReload = true, reloadUserLearning = false, onReady = onReady)
    }

    private fun triggerFullLoadInternal(
        forceReload: Boolean,
        reloadUserLearning: Boolean,
        onReady: (() -> Unit)?
    ) {
        if (onReady != null) pendingReadyCallbacks.add(onReady)
        if (forceReload) pendingForceReload.set(true)
        if (!loadingInFlight.compareAndSet(false, true)) return

        ioExecutor.execute {
            try {
                do {
                    pendingForceReload.set(false)
                    purgeLegacyBrokenOverlays(context)
                    if (reloadUserLearning || !isLoaded) {
                        loadUserLearningInternal()
                    }
                    loadLexiconsInternal()
                    applyCustomPhrasesToMaps()
                    isLoaded = isHealthyFullLexiconLoaded() || synchronized(lock) { exactSyllableMap.isNotEmpty() }
                } while (pendingForceReload.get())
            } catch (_: Throwable) {
                synchronized(lock) {
                    if (exactSyllableMap.isEmpty()) seedCoreEmergencyLexiconLocked()
                }
            } finally {
                loadingInFlight.set(false)
                val callbacks = ArrayList<() -> Unit>(pendingReadyCallbacks)
                pendingReadyCallbacks.removeAll(callbacks.toSet())
                for (cb in callbacks) {
                    runCatching { cb.invoke() }
                }
            }
        }
    }

    private fun loadLexiconsInternal() {
        val mergedCn = HashMap<Pair<String, String>, Int>(320_000)

        fun readCnStreamIntoMap(ins: InputStream, isOnlineHotwordFeed: Boolean = false) {
            BufferedReader(InputStreamReader(ins, Charsets.UTF_8), 65536).useLines { lines ->
                for (line in lines) {
                    val t1 = line.indexOf('\t')
                    if (t1 <= 0) continue
                    val t2 = line.indexOf('\t', t1 + 1)
                    if (t2 <= t1) continue
                    val pySegmented = line.substring(0, t1)
                    val word = line.substring(t1 + 1, t2)
                    val rawWeight = line.substring(t2 + 1).toIntOrNull() ?: 100
                    val weight = MandarinLexiconCalibration.calibrateBuiltInCnWeight(
                        pySegmented = pySegmented,
                        word = word,
                        rawWeight = rawWeight,
                        isOnlineHotwordFeed = isOnlineHotwordFeed
                    ) ?: continue
                    val k = pySegmented to word
                    val prev = mergedCn[k] ?: -1
                    if (weight > prev) mergedCn[k] = weight
                }
            }
        }

        val newCharPy = HashMap<Char, Pair<String, Int>>(12288)
        val newSpeechHotByPy = HashMap<String, MutableList<String>>(512)

        // 1. Load built-in calibrated lexicon via off-heap MappedByteBuffer binary asset (falls back to .tsv if absent)
        val preloadedEnFromMmap = ArrayList<Triple<String, String, Int>>(26000)
        val loadedFromMmap = BinaryMmapLexicon.readPackedLexiconsIfPresent(
            context = context,
            onCnEntry = { pySeg, word, wt ->
                val calWt = MandarinLexiconCalibration.calibrateBuiltInCnWeight(
                    pySegmented = pySeg,
                    word = word,
                    rawWeight = wt,
                    isOnlineHotwordFeed = false,
                    isPrecalibratedMmap = true
                ) ?: return@readPackedLexiconsIfPresent
                val k = pySeg to word
                val prev = mergedCn[k] ?: -1
                if (calWt > prev) mergedCn[k] = calWt
            },
            onEnEntry = { lk, wd, wt ->
                preloadedEnFromMmap.add(Triple(lk, wd, wt))
            }
        )
        if (!loadedFromMmap) {
            runCatching { context.assets.open("cn_lexicon.tsv").use { readCnStreamIntoMap(it) } }
        }
        for ((k, cwt) in MandarinLexiconCalibration.CORE_MANDARIN_PHRASE_WEIGHTS) {
            val prev = mergedCn[k] ?: -1
            if (cwt > prev) mergedCn[k] = cwt
        }
        MandarinLexiconCalibration.forEachModernSingleChar { py, wStr, swt ->
            val k = py to wStr
            val prev = mergedCn[k] ?: -1
            if (swt > prev) mergedCn[k] = swt
        }
        // Build primary single-character pinyin map for auto-annotating custom & speech hotwords
        for ((pair, wt) in mergedCn) {
            val py = pair.first
            val w = pair.second
            if (w.length == 1 && '\'' !in py) {
                val ch = w[0]
                val prev = newCharPy[ch]
                if (prev == null || wt > prev.second) {
                    newCharPy[ch] = py to wt
                }
            }
        }
        val flatCharPy = HashMap<Char, String>(newCharPy.size)
        for ((ch, pv) in newCharPy) flatCharPy[ch] = pv.first

        // 2. Merge optional full Rime-Ice + Tencent v3 overlay
        val lexDir = File(context.filesDir, OVERLAY_DIR)
        val overlayCnFile = File(lexDir, OVERLAY_CN)
        if (overlayCnFile.exists() && overlayCnFile.length() > 500_000L) {
            runCatching { FileInputStream(overlayCnFile).use { readCnStreamIntoMap(it) } }
        }

        // 3. Merge synced online hotwords (`ONLINE_HOTWORDS_CN`)
        val onlineHotCnFile = File(lexDir, ONLINE_HOTWORDS_CN)
        if (onlineHotCnFile.exists() && onlineHotCnFile.length() > 50L) {
            runCatching { FileInputStream(onlineHotCnFile).use { readCnStreamIntoMap(it, isOnlineHotwordFeed = true) } }
        }

        // 4. Merge user custom hotwords (`CUSTOM_HOTWORDS_FILE`) at top priority (235,000) & register for Voice ASR rectification!
        val customList = getCustomHotwordsList(context)
        val customEnWords = ArrayList<String>()
        for (cw in customList) {
            if (cw.length in 2..10 && cw.all { it.code in 0x4E00..0x9FFF }) {
                val parts = cw.mapNotNull { flatCharPy[it] }
                if (parts.size == cw.length) {
                    val pySeg = parts.joinToString("'")
                    mergedCn[pySeg to cw] = 235_000
                    newSpeechHotByPy.getOrPut(pySeg) { ArrayList(2) }.add(cw)
                }
            } else if (cw.length in 2..28 && cw.all { it.code < 128 }) {
                customEnWords.add(cw)
            }
        }
        for (bw in BUILTIN_VOICE_PROPER_HOTWORDS) {
            if (bw.length in 3..6 && bw.all { it.code in 0x4E00..0x9FFF }) {
                val parts = bw.mapNotNull { flatCharPy[it] }
                if (parts.size == bw.length) {
                    val pySeg = parts.joinToString("'")
                    val list = newSpeechHotByPy.getOrPut(pySeg) { ArrayList(2) }
                    if (bw !in list) list.add(bw)
                }
            }
        }

        val sortedCn = ArrayList<Pair<Pair<String, String>, Int>>(mergedCn.size)
        for (e in mergedCn.entries) sortedCn.add(e.key to e.value)
        mergedCn.clear()
        sortedCn.sortByDescending { it.second }
        val newKnownWords = HashSet<String>(180_000)

        val newExactSyl = HashMap<String, MutableList<WordEntry>>(163840)
        val newExactCompact = HashMap<String, MutableList<WordEntry>>(163840)
        val newSingleInit = HashMap<String, MutableList<WordEntry>>(64)
        val newJianpin = HashMap<String, MutableList<WordEntry>>(32768)
        val newMixedBucket = HashMap<String, MutableList<SyllableWordEntry>>(1024)
        val newEnBucket = HashMap<String, MutableList<WordEntry>>(4096)
        val newEnExact = HashMap<String, WordEntry>(32768)
        val newEnSpellBuckets = Array<MutableList<EnSpellItem>>(24) { ArrayList() }
        val newContMap = HashMap<String, MutableList<WordEntry>>(24576)

        for ((pair, weight) in sortedCn) {
            val pySegmented = pair.first
            val word = pair.second
            if (word.length in 2..6) newKnownWords.add(word)
            val entry = WordEntry(word, weight)

            newExactSyl.getOrPut(pySegmented) { ArrayList(2) }.add(entry)
            val compact = pySegmented.replace("'", "")
            newExactCompact.getOrPut(compact) { ArrayList(2) }.add(entry)

            val syls = pySegmented.split('\'').filter { it.isNotEmpty() }
            if (syls.isEmpty()) continue

            if (syls.size == 1 && word.length == 1) {
                val s0 = syls[0]
                val k1 = s0.substring(0, 1)
                val list1 = newSingleInit.getOrPut(k1) { ArrayList(40) }
                if (list1.size < 40 && list1.none { it.word == word }) list1.add(entry)
                if (s0.startsWith("zh") || s0.startsWith("ch") || s0.startsWith("sh")) {
                    val k2 = s0.substring(0, 2)
                    val list2 = newSingleInit.getOrPut(k2) { ArrayList(40) }
                    if (list2.size < 40 && list2.none { it.word == word }) list2.add(entry)
                }
            } else if (syls.size in 2..6) {
                val sb = StringBuilder(syls.size)
                for (s in syls) sb.append(s[0])
                val jpKey = sb.toString()
                val jpList = newJianpin.getOrPut(jpKey) { ArrayList(16) }
                if (jpList.size < 48) jpList.add(entry)

                val bucketKey = "${syls[0][0]}${syls[1][0]}"
                val bList = newMixedBucket.getOrPut(bucketKey) { ArrayList(96) }
                if (bList.size < 360) {
                    bList.add(SyllableWordEntry(word, weight, syls.toTypedArray()))
                }

                if (word.length in 2..4 && weight >= 850) {
                    val p1 = word.substring(0, 1)
                    val s1 = word.substring(1)
                    val cList1 = newContMap.getOrPut(p1) { ArrayList(12) }
                    if (cList1.size < 14 && cList1.none { it.word == s1 }) {
                        cList1.add(WordEntry(s1, weight))
                    }
                    if (word.length >= 3) {
                        val p2 = word.substring(0, 2)
                        val s2 = word.substring(2)
                        val cList2 = newContMap.getOrPut(p2) { ArrayList(10) }
                        if (cList2.size < 12 && cList2.none { it.word == s2 }) {
                            cList2.add(WordEntry(s2, weight))
                        }
                    }
                }
            }
        }

        fun readEnStream(ins: InputStream) {
            BufferedReader(InputStreamReader(ins, Charsets.UTF_8), 32768).useLines { lines ->
                for (line in lines) {
                    val t1 = line.indexOf('\t')
                    if (t1 <= 0) continue
                    val t2 = line.indexOf('\t', t1 + 1)
                    if (t2 <= t1) continue
                    val key = line.substring(0, t1)
                    val word = line.substring(t1 + 1, t2)
                    val weight = line.substring(t2 + 1).toIntOrNull() ?: 500
                    val prev = newEnExact[key]
                    if (prev == null || weight > prev.weight) {
                        val entry = WordEntry(word, weight)
                        newEnExact[key] = entry
                        val pfx = key.take(2)
                        newEnBucket.getOrPut(pfx) { ArrayList(16) }.add(entry)
                    }
                }
            }
        }

        if (loadedFromMmap && preloadedEnFromMmap.isNotEmpty()) {
            for ((key, word, weight) in preloadedEnFromMmap) {
                val prev = newEnExact[key]
                if (prev == null || weight > prev.weight) {
                    val entry = WordEntry(word, weight)
                    newEnExact[key] = entry
                    newEnBucket.getOrPut(key.take(2)) { ArrayList(16) }.add(entry)
                }
            }
        } else {
            runCatching { context.assets.open("en_lexicon.tsv").use { readEnStream(it) } }
        }
        val overlayEnFile = File(lexDir, OVERLAY_EN)
        if (overlayEnFile.exists() && overlayEnFile.length() > 20_000L) {
            runCatching { FileInputStream(overlayEnFile).use { readEnStream(it) } }
        }
        val onlineHotEnFile = File(lexDir, ONLINE_HOTWORDS_EN)
        if (onlineHotEnFile.exists() && onlineHotEnFile.length() > 50L) {
            runCatching { FileInputStream(onlineHotEnFile).use { readEnStream(it) } }
        }
        for (ew in customEnWords) {
            val key = ew.lowercase().filter { it.isLetterOrDigit() }
            if (key.length >= 2) {
                val entry = WordEntry(ew, 30_000)
                newEnExact[key] = entry
                newEnBucket.getOrPut(key.take(2)) { ArrayList(16) }.add(0, entry)
            }
        }

        synchronized(lock) {
            exactSyllableMap = newExactSyl
            exactCompactMap = newExactCompact
            singleInitialMap = newSingleInit
            jianpinMap = newJianpin
            mixedInitialBucket = newMixedBucket
            for (entry in newEnExact.entries.sortedByDescending { it.value.weight }) {
                val k = entry.key
                val e = entry.value
                if (k.length in 2..22 && k.all { it in 'a'..'z' }) {
                    val bList = newEnSpellBuckets[k.length]
                    if (bList.size < 2600) {
                        bList.add(EnSpellItem(e.word, k, e.weight, computeAlphaMask(k)))
                    }
                }
            }
            enPrefixBucket = newEnBucket
            enExactMap = newEnExact
            enSpellBuckets = newEnSpellBuckets
            corpusContinuationMap = newContMap
            charPrimaryPinyin = flatCharPy
            speechHotwordByPinyin = newSpeechHotByPy
            knownCjkWordSet = newKnownWords
        }
    }

    private fun applyCustomPhrasesToMaps() {
        synchronized(lock) {
            for (rec in userCustomPhrases.values) {
                if (rec.count >= 2) {
                    injectCustomPhraseLocked(rec.segmentedPinyin, rec.word, 165_000 + min(80_000, rec.count * 20_000))
                }
            }
        }
    }

    private fun injectCustomPhraseLocked(pySegmented: String, word: String, weight: Int) {
        val cleanSeg = pySegmented.lowercase().trim('\'')
        if (cleanSeg.isEmpty() || word.isEmpty()) return
        val entry = WordEntry(word, weight)
        val sylList = exactSyllableMap.getOrPut(cleanSeg) { ArrayList(4) }
        sylList.removeAll { it.word == word }
        sylList.add(0, entry)

        val compact = cleanSeg.replace("'", "")
        val compList = exactCompactMap.getOrPut(compact) { ArrayList(4) }
        compList.removeAll { it.word == word }
        compList.add(0, entry)

        val syls = cleanSeg.split('\'').filter { it.isNotEmpty() }
        if (syls.size in 2..6) {
            val sb = StringBuilder(syls.size)
            for (s in syls) sb.append(s[0])
            val jpKey = sb.toString()
            val jpList = jianpinMap.getOrPut(jpKey) { ArrayList(8) }
            jpList.removeAll { it.word == word }
            jpList.add(0, entry)

            val bucketKey = "${syls[0][0]}${syls[1][0]}"
            val bList = mixedInitialBucket.getOrPut(bucketKey) { ArrayList(32) }
            bList.removeAll { it.word == word }
            bList.add(0, SyllableWordEntry(word, weight, syls.toTypedArray()))
        }
    }

    private val URL_OR_EXT_TOKENS = setOf(
        "www", "http", "https", "ftp", "ssh", "localhost",
        "com", "cn", "net", "org", "io", "gov", "edu", "dev", "app", "ai", "me", "cc", "tv", "gg", "xyz", "top",
        "github", "gitlab", "gitee", "google", "gmail", "outlook", "icloud", "qq", "163", "126",
        "readme", "license", "index", "config", "build", "gradle", "kotlin", "main",
        "apk", "aab", "jar", "zip", "tar", "gz", "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
        "md", "txt", "json", "yaml", "yml", "xml", "html", "css", "js", "ts", "py", "kt", "sh",
        "mr", "mrs", "ms", "dr", "prof", "etc", "vs", "eg", "ie", "fig", "vol"
    )

    /**
     * Determines whether an unconfirmed composing buffer in BILINGUAL_CN_EN mode should be committed
     * as raw ASCII letters (rather than forced into partial Chinese Pinyin) when followed immediately
     * by smart punctuation (`.`, `:`, `,`) or a Shift-uppercase letter (`iPhone`, `weChat`).
     */
    fun shouldCommitRawAsciiOnSmartPunct(
        rawComposing: String,
        beforeCursor: String,
        isUriOrEmailField: Boolean
    ): Boolean {
        val clean = rawComposing.replace("'", "").trim()
        if (clean.isEmpty()) return false
        if (isUriOrEmailField) return true
        if (clean.any { it in 'A'..'Z' || it in '0'..'9' }) return true

        // Continuation of an active URL / email / filename chain (e.g. "www." + "baidu" + ".", "user@" + "qq" + ".", "https://" + "api" + ".")
        val trimmedBefore = beforeCursor
        if (trimmedBefore.isNotEmpty()) {
            val prev = trimmedBefore.last()
            if (prev == '@' || prev == '/' || prev == '_') return true
            if (prev == '.' && trimmedBefore.length >= 2) {
                val beforeDot = trimmedBefore[trimmedBefore.length - 2]
                if (beforeDot in 'a'..'z' || beforeDot in 'A'..'Z' || beforeDot in '0'..'9') {
                    return true
                }
            }
        }

        val lower = clean.lowercase()
        if (lower in URL_OR_EXT_TOKENS) return true

        val segs = segmentSyllables(lower)
        val allValidQuanpin = segs.isNotEmpty() && segs.all { it in VALID_SYLLABLE_SET }
        if (!allValidQuanpin) {
            val isKnownEn = synchronized(lock) { enExactMap.containsKey(lower) }
            if (isKnownEn || lower.length >= 3) return true
        }
        return false
    }

    private fun lookupExactSyllablesMerged(
        segKey: String,
        exactSyl: HashMap<String, MutableList<WordEntry>>,
        maxItems: Int = 32
    ): List<WordEntry> {
        val ramHits = exactSyl[segKey]
        val mmapHits = BinaryMmapLexicon.queryCnBySegmentedPinyin(context, segKey, maxItems)
        if (mmapHits.isEmpty()) return ramHits?.take(maxItems) ?: emptyList()
        if (ramHits.isNullOrEmpty()) return mmapHits
        val merged = LinkedHashMap<String, Int>(min(maxItems * 2, ramHits.size + mmapHits.size))
        for (e in ramHits) {
            val prev = merged[e.word] ?: -1
            if (e.weight > prev) merged[e.word] = e.weight
        }
        for (e in mmapHits) {
            val prev = merged[e.word] ?: -1
            if (e.weight > prev) merged[e.word] = e.weight
        }
        return merged.entries
            .sortedByDescending { it.value }
            .take(maxItems)
            .map { WordEntry(it.key, it.value) }
    }

    private fun lookupExactCompactMerged(
        compactKey: String,
        exactCompact: HashMap<String, MutableList<WordEntry>>,
        maxItems: Int = 24,
        minWeight: Int = 0
    ): List<WordEntry> {
        val ramHits = exactCompact[compactKey]
        val mmapHits = BinaryMmapLexicon.queryCnByCompactPinyin(context, compactKey, maxItems, minWeight)
        if (mmapHits.isEmpty()) {
            return ramHits?.filter { it.weight >= minWeight }?.take(maxItems) ?: emptyList()
        }
        if (ramHits.isNullOrEmpty()) return mmapHits
        val merged = LinkedHashMap<String, Int>(min(maxItems * 2, ramHits.size + mmapHits.size))
        for (e in ramHits) {
            if (e.weight >= minWeight) {
                val prev = merged[e.word] ?: -1
                if (e.weight > prev) merged[e.word] = e.weight
            }
        }
        for (e in mmapHits) {
            val prev = merged[e.word] ?: -1
            if (e.weight > prev) merged[e.word] = e.weight
        }
        return merged.entries
            .sortedByDescending { it.value }
            .take(maxItems)
            .map { WordEntry(it.key, it.value) }
    }

    private fun lookupJianpinMerged(
        jpKey: String,
        jpMap: HashMap<String, MutableList<WordEntry>>,
        maxItems: Int = 32
    ): List<WordEntry> {
        val ramHits = jpMap[jpKey]
        val mmapHits = BinaryMmapLexicon.queryCnByJianpin(context, jpKey, maxItems)
        if (mmapHits.isEmpty()) return ramHits?.take(maxItems) ?: emptyList()
        if (ramHits.isNullOrEmpty()) return mmapHits
        val merged = LinkedHashMap<String, Int>(min(maxItems * 2, ramHits.size + mmapHits.size))
        for (e in ramHits) {
            val prev = merged[e.word] ?: -1
            if (e.weight > prev) merged[e.word] = e.weight
        }
        for (e in mmapHits) {
            val prev = merged[e.word] ?: -1
            if (e.weight > prev) merged[e.word] = e.weight
        }
        return merged.entries
            .sortedByDescending { it.value }
            .take(maxItems)
            .map { WordEntry(it.key, it.value) }
    }

    fun segmentSyllables(rawLower: String): List<String> =
        segmentSyllablesWithOffsets(rawLower, exactSyllableMap).syllables

    private fun segmentSyllablesWithOffsets(
        rawInput: String,
        exactSyl: HashMap<String, MutableList<WordEntry>>
    ): SegmentedInput {
        val lower = rawInput.lowercase()
        val n = lower.length
        if (n == 0) return SegmentedInput(emptyList(), IntArray(0))

        val dp = DoubleArray(n + 1) { 1e18 }
        val prev = IntArray(n + 1) { -1 }
        val tok = Array(n + 1) { "" }
        dp[0] = 0.0

        for (i in 0 until n) {
            if (dp[i] >= 1e17) continue
            if (lower[i] == '\'') {
                if (dp[i] < dp[i + 1]) {
                    dp[i + 1] = dp[i]
                    prev[i + 1] = i
                    tok[i + 1] = "'"
                }
                continue
            }
            val maxL = min(6, n - i)
            for (len in 1..maxL) {
                val sub = lower.substring(i, i + len)
                if (sub.contains('\'')) break
                var cost: Double? = null
                if (VALID_SYLLABLE_SET.contains(sub)) {
                    var c = 100.0 - len * 3.0
                    val prevTok = tok[i]
                    if (prevTok.isNotEmpty() && prevTok != "'") {
                        val pairKey = "$prevTok'$sub"
                        val pairWt = exactSyl[pairKey]?.firstOrNull()?.weight
                            ?: BinaryMmapLexicon.queryTopWeightBySegmentedPinyin(context, pairKey)
                        if (pairWt > 0) {
                            c -= min(38.0, log10(max(10, pairWt).toDouble()) * 7.5)
                        }
                    }
                    cost = c
                } else if (sub == "zh" || sub == "ch" || sub == "sh") {
                    cost = 235.0
                } else if (i + len == n && SYLLABLE_PREFIX_SET.contains(sub)) {
                    cost = 225.0 - len * 2.0
                } else if (len == 1 && INITIAL_CONSONANTS.indexOf(sub[0]) >= 0) {
                    cost = 260.0
                } else if (len == 1) {
                    cost = 420.0
                }
                if (cost != null && dp[i] + cost < dp[i + len]) {
                    dp[i + len] = dp[i] + cost
                    prev[i + len] = i
                    tok[i + len] = sub
                }
            }
        }

        val segsRev = ArrayList<String>(12)
        val endsRev = ArrayList<Int>(12)
        var cur = n
        while (cur > 0) {
            val t = tok[cur]
            if (t != "'" && t.isNotEmpty()) {
                segsRev.add(t)
                endsRev.add(cur)
            }
            val p = prev[cur]
            cur = if (p >= 0) p else cur - 1
        }
        segsRev.reverse()
        endsRev.reverse()
        return SegmentedInput(segsRev, endsRev.toIntArray())
    }

    private fun computeUserBoostScore(queryCompact: String, querySegmented: String, word: String): Int {
        val qStat1 = userQueryWordStats["$queryCompact\t$word"]
        val qStat2 = if (querySegmented != queryCompact) userQueryWordStats["$querySegmented\t$word"] else null
        val bestQ = when {
            qStat1 != null && qStat2 != null -> if (qStat1.lastSeq >= qStat2.lastSeq) qStat1 else qStat2
            qStat1 != null -> qStat1
            else -> qStat2
        }
        var bonus = 0
        if (bestQ != null && bestQ.count > 0) {
            val recencyRank = (24_000L - (learningSeqCounter - bestQ.lastSeq).coerceAtLeast(0L) * 400L).coerceIn(1_500L, 24_000L).toInt()
            bonus += when (bestQ.count) {
                1 -> 28_000 + recencyRank / 4
                2 -> 78_000 + recencyRank / 2
                else -> 155_000 + (ln(1.0 + bestQ.count) * 40_000.0).toInt() + recencyRank
            }
        }
        // CRITICAL (v2.3.0): Never apply query-blind `userWordStats` to single Chinese characters (`word.length == 1`),
        // otherwise high-frequency characters (`说`, `和`, `不`, `么`, `大`, `都`, `着`) leak global counts onto archaic
        // polyphone readings (`yue -> 说`, `shui -> 说`, `huo -> 和`, `dun -> 不`, `ma -> 么`, `dai -> 大`, `du -> 都`)!
        if (word.length >= 2) {
            val gStat = userWordStats[word]
            if (gStat != null && gStat.count > 0) {
                bonus += min(12_000, (ln(1.0 + gStat.count) * 3_500.0).toInt())
            }
        }
        return bonus
    }

    /**
     * Contextual Bigram Language-Model Bonus `P(word | prevWord)` (v2.3.0):
     * - Progressive user-bigram curve so 1 accidental selection never locks an uncommon word at #1.
     * - Eliminates cross-word `tail1` suffix gluing (`打字`+`dian`->`典`, `时候`+`bu`->`补`, `逗号`+`yi`->`衣`)
     *   whenever `prev` is already a multi-character word, and guards single-char `prev` against low-weight polyphones.
     */
    private fun computeContextBigramBonus(
        prevWord: String?,
        candidateWord: String,
        contMap: HashMap<String, MutableList<WordEntry>>,
        candidateBaseWeight: Int = 20_000
    ): Int {
        val prev = prevWord?.trim().orEmpty()
        if (prev.isEmpty() || candidateWord.isEmpty()) return 0
        if (candidateWord.length == 1 && candidateBaseWeight < 2_500) return 0

        userBigramStats[prev]?.get(candidateWord)?.let { st ->
            return when (st.count) {
                1 -> 24_000
                2 -> 64_000
                else -> 115_000 + min(75_000, (st.count - 2) * 18_000)
            }
        }
        val curList = DEFAULT_CN_BIGRAMS[prev]
        if (curList != null) {
            val idx = curList.indexOf(candidateWord)
            if (idx >= 0) {
                val cap = if (candidateWord.length == 1) 52_000 else 92_000
                return (cap - idx * 4_500).coerceAtLeast(22_000)
            }
        }
        val staticMmapBonus = BinaryMmapLexicon.queryStaticBigramBonus(context, prev, candidateWord)
        if (staticMmapBonus > 0) {
            val base = if (candidateWord.length == 1) 24_000 + staticMmapBonus / 2 else 52_000 + staticMmapBonus
            return base.coerceAtMost(if (candidateWord.length == 1) 48_000 else 110_000)
        }
        if (prev.length >= 2) {
            val tail2 = prev.takeLast(2)
            DEFAULT_CN_BIGRAMS[tail2]?.let { list2 ->
                val idx2 = list2.indexOf(candidateWord)
                if (idx2 >= 0) {
                    val cap2 = if (candidateWord.length == 1) 42_000 else 80_000
                    return (cap2 - idx2 * 4_500).coerceAtLeast(18_000)
                }
            }
            contMap[tail2]?.firstOrNull { it.word == candidateWord }?.let { ce ->
                if (candidateWord.length >= 2 || (ce.weight >= 18_000 && candidateBaseWeight >= 4_000)) {
                    val maxB = if (candidateWord.length == 1) 26_000 else 65_000
                    return (18_000 + ce.weight / 3).coerceAtMost(maxB)
                }
            }
            // Do NOT fall through to `tail1` when `prev` is already a >=2-char closed word!
            return 0
        }
        // `prev.length == 1`: only gently boost genuine high-frequency 2-char collocations (`这`+`个`, `中`+`心`, `好`+`像`)
        if (candidateBaseWeight >= 6_000) {
            contMap[prev]?.firstOrNull { it.word == candidateWord }?.let { ce ->
                if (ce.weight >= 24_000) {
                    return min(22_000, ce.weight / 3)
                }
            }
        }
        return 0
    }

    /**
     * Context-Aware Bigram Viterbi DP Sentence Composer over segmented syllables.
     */
    private fun composeViterbiSentence(
        segs: List<String>,
        prevCommittedWord: String?,
        exactSyl: HashMap<String, MutableList<WordEntry>>,
        mixedBkt: HashMap<String, MutableList<SyllableWordEntry>>,
        singleInit: HashMap<String, MutableList<WordEntry>>,
        contMap: HashMap<String, MutableList<WordEntry>>
    ): String? {
        val m = segs.size
        if (m < 2) return null
        val bestScore = DoubleArray(m + 1) { -1e18 }
        val bestPrev = IntArray(m + 1) { -1 }
        val bestWord = Array(m + 1) { "" }
        bestScore[0] = 0.0
        val normMass = 50_000_000.0

        for (i in 0 until m) {
            if (bestScore[i] <= -1e17) continue
            val leftContextWord = if (i == 0) prevCommittedWord else bestWord[i]
            val maxSpan = min(6, m - i)
            for (len in 1..maxSpan) {
                val span = segs.subList(i, i + len)
                val key = span.joinToString("'")
                val compactSpan = span.joinToString("")
                var cand: WordEntry? = null
                var isBareSingleInitialStep = false
                val list = lookupExactSyllablesMerged(key, exactSyl, 10)
                if (list.isNotEmpty()) {
                    cand = list.take(8).maxByOrNull { e ->
                        e.weight +
                            computeUserBoostScore(compactSpan, key, e.word) +
                            computeContextBigramBonus(leftContextWord, e.word, contMap)
                    }
                }

                if (cand == null && len >= 2 && (i + len == m || span.any { !VALID_SYLLABLE_SET.contains(it) })) {
                    val bKey = "${span[0][0]}${span[1][0]}"
                    val bucket = mixedBkt[bKey]
                    if (bucket != null) {
                        var bestSw: SyllableWordEntry? = null
                        var bestSwScore = Int.MIN_VALUE
                        var evaluated = 0
                        for (sw in bucket) {
                            if (sw.syllables.size == len) {
                                var allMatch = true
                                for (k in 0 until len) {
                                    if (!sw.syllables[k].startsWith(span[k])) {
                                        allMatch = false
                                        break
                                    }
                                }
                                if (allMatch) {
                                    val sc = sw.weight +
                                        computeUserBoostScore(compactSpan, key, sw.word) +
                                        computeContextBigramBonus(leftContextWord, sw.word, contMap)
                                    if (sc > bestSwScore) {
                                        bestSwScore = sc
                                        bestSw = sw
                                    }
                                    evaluated++
                                    if (evaluated >= 10) break
                                }
                            }
                        }
                        if (bestSw != null) {
                            cand = WordEntry(bestSw.word, bestSw.weight)
                        }
                    }
                } else if (cand == null && len == 1 && !VALID_SYLLABLE_SET.contains(span[0])) {
                    val tok = span[0]
                    cand = singleInit[tok]?.firstOrNull()
                    if (cand == null && tok.length >= 2 && i + 1 == m) {
                        var bestPrefEntry: WordEntry? = null
                        for (vs in VALID_SYLLABLES) {
                            if (vs.startsWith(tok)) {
                                val topE = exactSyl[vs]?.firstOrNull()
                                if (topE != null && (bestPrefEntry == null || topE.weight > bestPrefEntry.weight)) {
                                    bestPrefEntry = topE
                                }
                            }
                        }
                        cand = bestPrefEntry
                    }
                    isBareSingleInitialStep = (cand != null)
                }

                if (cand != null) {
                    val isTrailingStep = (i + len == m)
                    val uBoost = if (isBareSingleInitialStep) 0 else computeUserBoostScore(compactSpan, key, cand.word)
                    val ctxBonus = computeContextBigramBonus(leftContextWord, cand.word, contMap, cand.weight)
                    val spokenNat = if (len >= 2) ContextualLexiconIntelligence.scoreSpokenCompositionNaturalness(cand.word) else 0
                    val effectiveWt = if (isBareSingleInitialStep) {
                        max(cand.weight / 2 + ctxBonus / 2, 650)
                    } else {
                        cand.weight + uBoost + ctxBonus + spokenNat
                    }
                    val bigramLogBonus = when {
                        ctxBonus >= 70_000 -> 1.65
                        ctxBonus >= 45_000 -> 0.95
                        else -> 0.0
                    }
                    val singleInitPenalty = when {
                        !isBareSingleInitialStep -> 0.0
                        isTrailingStep -> -1.15
                        else -> -3.40
                    }
                    val stepLogProb = ln(max(effectiveWt, 10).toDouble() / normMass) + (len - 1) * 1.52 + bigramLogBonus + singleInitPenalty
                    if (bestScore[i] + stepLogProb > bestScore[i + len]) {
                        bestScore[i + len] = bestScore[i] + stepLogProb
                        bestPrev[i + len] = i
                        bestWord[i + len] = cand.word
                    }
                }
            }
        }
        if (bestScore[m] <= -1e17) return null
        val parts = ArrayList<String>(m)
        var cur = m
        while (cur > 0) {
            parts.add(bestWord[cur])
            cur = bestPrev[cur]
        }
        parts.reverse()
        return parts.joinToString("")
    }

    /**
     * 26-Key Physical QWERTY Key-Typo Error Generator (<1.0ms):
     * Handles adjacent-key fat-finger hits (`nihso` -> `nihao`), two-thumb transpositions (`nhiao` -> `nihao`),
     * dropped vowels (`niho` -> `nihao`), and accidental double taps (`nihaao` -> `nihao`).
     */
    private fun generateQwertyTypoKeys(compact: String): List<Pair<String, Int>> {
        val len = compact.length
        if (len !in 2..20) return emptyList()
        val variants = LinkedHashMap<String, Int>(64)

        fun addVar(v: String, penalty: Int) {
            if (v != compact && !variants.containsKey(v)) {
                variants[v] = penalty
            }
        }

        // 1. Two-thumb adjacent letter transposition (`nhiao` -> `nihao`, `shnag` -> `shang`, `xeixie` -> `xiexie`)
        val chars = compact.toCharArray()
        for (i in 0 until len - 1) {
            if (chars[i] != chars[i + 1]) {
                val t = chars[i]
                chars[i] = chars[i + 1]
                chars[i + 1] = t
                addVar(String(chars), 0)
                chars[i + 1] = chars[i]
                chars[i] = t
            }
        }

        // 2. Accidental double-letter collapse (`nihaao` -> `nihao`, `shangg` -> `shang`)
        for (i in 0 until len - 1) {
            if (compact[i] == compact[i + 1]) {
                addVar(compact.removeRange(i, i + 1), 2_000)
            }
        }

        // 3. 26-Key Physical Neighbor Substitution (`nihso` -> `nihao`, `jintisn` -> `jintian`, `shutu` -> `shuru`)
        for (i in 0 until len) {
            val orig = chars[i]
            val neighbors = QWERTY_NEIGHBORS[orig] ?: continue
            for (nb in neighbors) {
                chars[i] = nb
                addVar(String(chars), 5_000)
            }
            chars[i] = orig
        }

        // 4. Dropped vowel recovery (`niho` -> `nihao`, `shnghua` -> `shanghua`)
        if (len in 3..9) {
            val sb = StringBuilder(len + 1)
            for (i in 1..len) {
                for (v in PINYIN_VOWELS) {
                    sb.setLength(0)
                    sb.append(compact, 0, i).append(v).append(compact, i, len)
                    addVar(sb.toString(), 11_000)
                }
            }
        }

        return variants.entries.map { it.key to it.value }
    }

    /**
     * Pure Chinese Candidate Query (v1.5.0):
     * - Strict Quanpin >> Typo-Corrected >> Mixed Quanpin+Jianpin >> Pure Jianpin hierarchy (`ye -> 也` ALWAYS #1!)
     * - Context-Aware Bigram Reranking using `prevCommittedWord`
     * - 26-Key QWERTY Fat-Finger & Transposition Smart Error Correction
     */
    fun queryChineseOnly(
        rawInput: String,
        enableFuzzy: Boolean,
        enableTypoCorrection: Boolean = true,
        prevCommittedWord: String? = null,
        editorContext: ContextualLexiconIntelligence.EditorContextSnapshot = ContextualLexiconIntelligence.EditorContextSnapshot.EMPTY,
        limit: Int = 48
    ): List<Candidate> {
        val lowerClean = rawInput.lowercase().filter { it in 'a'..'z' || it == '\'' }
        if (lowerClean.isBlank()) return emptyList()

        val exactSyl: HashMap<String, MutableList<WordEntry>>
        val exactCompact: HashMap<String, MutableList<WordEntry>>
        val singleInit: HashMap<String, MutableList<WordEntry>>
        val jpMap: HashMap<String, MutableList<WordEntry>>
        val mixedBkt: HashMap<String, MutableList<SyllableWordEntry>>
        val contMap: HashMap<String, MutableList<WordEntry>>
        synchronized(lock) {
            exactSyl = exactSyllableMap
            exactCompact = exactCompactMap
            singleInit = singleInitialMap
            jpMap = jianpinMap
            mixedBkt = mixedInitialBucket
            contMap = corpusContinuationMap
        }

        val compactNoQuote = lowerClean.replace("'", "")
        val segInfo = segmentSyllablesWithOffsets(rawInput, exactSyl)
        val segs = segInfo.syllables
        val endOffsets = segInfo.charEndOffsets
        val fullLen = rawInput.length
        val segJoined = segs.joinToString("'")
        val allValidQuanpin = segs.isNotEmpty() && segs.all { VALID_SYLLABLE_SET.contains(it) }

        val seen = LinkedHashMap<String, Candidate>(limit * 2)
        fun putCnCandidate(
            c: Candidate,
            queryCompactKey: String = compactNoQuote,
            querySegKey: String = segJoined,
            applyContextBigram: Boolean = true,
            rawLexWeight: Int = 20_000
        ) {
            if (c.text.isEmpty() || c.text.all { it.code < 128 }) return
            val effectivePrev = if (editorContext.leftCjkTail.isNotEmpty()) {
                editorContext.leftCjkTail.takeLast(2)
            } else prevCommittedWord
            val uBoost = computeUserBoostScore(queryCompactKey, querySegKey, c.text)
            val ctxBoost = if (applyContextBigram) {
                computeContextBigramBonus(effectivePrev, c.text, contMap, rawLexWeight)
            } else 0
            val editorBoost = if (applyContextBigram && editorContext.hasUsableContext) {
                ContextualLexiconIntelligence.scoreCandidateInContext(
                    word = c.text,
                    snapshot = editorContext,
                    fallbackPrevWord = prevCommittedWord,
                    staticBigramLookup = { w1, w2 -> BinaryMmapLexicon.queryStaticBigramBonus(context, w1, w2) },
                    includeLeftStaticBigram = false
                )
            } else 0
            val totalCtx = ctxBoost + editorBoost
            val finalScore = if (c.consumedLen < fullLen) {
                // Strict Full-Span Precedence (v2.2.0+): partial 1-char prefix fallbacks (`d -> 的` on `dz`)
                // never jump ahead of full-span multi-initial words (`>= 920,000`), even with heavy user history!
                val scaledPartialBoost = min(56_000, (uBoost + totalCtx) / 6)
                min(760_000, c.score + scaledPartialBoost)
            } else {
                c.score + uBoost + totalCtx
            }
            val boosted = c.copy(score = finalScore, isEnglish = false)
            val prev = seen[boosted.text]
            if (prev == null || boosted.score > prev.score) {
                seen[boosted.text] = boosted
            }
        }

        var hasExactQuanpinHit = false
        var bestExactPhraseWeight = 0

        val exactSylBase = if (segs.size >= 2) 1_325_000 else 1_280_000
        val exactCompactBase = if (segs.size >= 2) 1_320_000 else 1_275_000
        val maxExactSylItems = if (segs.size == 1) 42 else 24
        val exactSylHits = lookupExactSyllablesMerged(segJoined, exactSyl, maxExactSylItems)
        if (exactSylHits.isNotEmpty()) {
            hasExactQuanpinHit = true
            if (exactSylHits[0].weight > bestExactPhraseWeight) {
                bestExactPhraseWeight = exactSylHits[0].weight
            }
            for ((idx, e) in exactSylHits.withIndex()) {
                val lowFreqAdj = if (segs.size >= 2 && e.weight < 1_800) -(1_800 - e.weight) * 3 else 0
                putCnCandidate(
                    c = Candidate(e.word, fullLen, exactSylBase + min(e.weight, 245_000) + lowFreqAdj - idx * 30),
                    rawLexWeight = e.weight
                )
            }
        }
        val maxExactCompactItems = if (segs.size == 1) 42 else 18
        val exactCompactHits = lookupExactCompactMerged(compactNoQuote, exactCompact, maxExactCompactItems)
        if (exactCompactHits.isNotEmpty()) {
            hasExactQuanpinHit = true
            if (exactCompactHits[0].weight > bestExactPhraseWeight) {
                bestExactPhraseWeight = exactCompactHits[0].weight
            }
            for ((idx, e) in exactCompactHits.withIndex()) {
                val lowFreqAdj = if (segs.size >= 2 && e.weight < 1_800) -(1_800 - e.weight) * 3 else 0
                putCnCandidate(
                    c = Candidate(e.word, fullLen, exactCompactBase + min(e.weight, 245_000) + lowFreqAdj - idx * 35),
                    rawLexWeight = e.weight
                )
            }
        }

        // Incomplete Trailing-Syllable Phrase Completion (`wojued -> 我觉得`, `lekecik -> 乐刻次卡`)
        if (!rawInput.contains('\'') && compactNoQuote.length in 4..18 && (!hasExactQuanpinHit || bestExactPhraseWeight < 12_000)) {
            for (v in charArrayOf('e', 'a', 'i', 'o', 'u', 'n', 'g')) {
                val ext1 = compactNoQuote + v
                lookupExactCompactMerged(ext1, exactCompact, maxItems = 2, minWeight = 35_000).forEachIndexed { idx, e ->
                    putCnCandidate(
                        c = Candidate(e.word, fullLen, 1_318_000 + min(e.weight, 200_000) - idx * 1_200),
                        rawLexWeight = e.weight
                    )
                }
            }
            for (suf in arrayOf("an", "en", "in", "un", "ao", "ou", "ai", "ei", "ia", "ie", "iu", "uo", "ui", "ang", "eng", "ing", "ong", "ian", "uan", "iao")) {
                val ext2 = compactNoQuote + suf
                lookupExactCompactMerged(ext2, exactCompact, maxItems = 1, minWeight = 55_000).firstOrNull()?.let { e ->
                    putCnCandidate(
                        c = Candidate(e.word, fullLen, 1_314_000 + min(e.weight, 190_000)),
                        rawLexWeight = e.weight
                    )
                }
            }
        }

        // TIER 1B: Context-Aware Bigram Viterbi Multi-Syllable Sentence Composition
        val effectivePrevForVit = if (editorContext.leftCjkTail.isNotEmpty()) {
            editorContext.leftCjkTail.takeLast(2)
        } else prevCommittedWord
        if (segs.size >= 2 && (allValidQuanpin || segs.size >= 3)) {
            val composed = composeViterbiSentence(segs, effectivePrevForVit, exactSyl, mixedBkt, singleInit, contMap)
            if (!composed.isNullOrEmpty() && composed.length >= 2) {
                val natBonus = ContextualLexiconIntelligence.scoreSpokenCompositionNaturalness(composed)
                val hasAnyValidQuanpin = allValidQuanpin || segs.any { VALID_SYLLABLE_SET.contains(it) }
                val baseViterbi = when {
                    allValidQuanpin -> 1_310_000
                    hasAnyValidQuanpin -> 1_065_000
                    else -> 985_000
                } + natBonus
                putCnCandidate(Candidate(composed, fullLen, baseViterbi))
            }
        }

        // Single-Initial Consonant (`b`, `l`, `zh`, `ch`, `sh` when NOT a complete Quanpin syllable)
        if (segs.size == 1 && !VALID_SYLLABLE_SET.contains(segs[0])) {
            val token0 = segs[0]
            // For 2-letter retroflex tokens (`zh`, `ch`, `sh`), also surface top 2-initial conversational phrases (`sh -> 时候/生活/社会/上海`)
            if (token0.length == 2 && !rawInput.contains('\'')) {
                lookupJianpinMerged(token0, jpMap, 6).forEachIndexed { idx, e ->
                    putCnCandidate(Candidate(e.word, fullLen, 1_245_000 + min(e.weight, 95_000) - idx * 1_500))
                }
            }
            singleInit[token0]?.let { list ->
                for ((idx, e) in list.take(36).withIndex()) {
                    putCnCandidate(Candidate(e.word, fullLen, 1_120_000 + min(e.weight, 220_000) - idx * 30))
                }
            }
            for (syl in VALID_SYLLABLES) {
                if (syl.startsWith(token0)) {
                    exactSyl[syl]?.take(4)?.forEachIndexed { idx, e ->
                        putCnCandidate(Candidate(e.word, fullLen, 1_080_000 + min(e.weight, 200_000) - idx * 40))
                    }
                }
            }
        }

        // TIER 2 (920,000 .. 1,235,000): Mixed Quanpin + Jianpin & Multi-Initial Jianpin (`dz -> 打字/地址`, `ling'w -> 另外`)
        if (segs.size in 2..6 && !allValidQuanpin) {
            val bKey = "${segs[0][0]}${segs[1][0]}"
            mixedBkt[bKey]?.let { bucket ->
                var matched = 0
                for (sw in bucket) {
                    if (sw.syllables.size == segs.size) {
                        var ok = true
                        for (k in segs.indices) {
                            if (!sw.syllables[k].startsWith(segs[k])) {
                                ok = false
                                break
                            }
                        }
                        if (ok) {
                            val hasFullSyl = segs.any { it.length >= 2 && VALID_SYLLABLE_SET.contains(it) }
                            val baseMix = if (hasFullSyl) 1_040_000 else 920_000
                            putCnCandidate(
                                Candidate(
                                    text = sw.word,
                                    consumedLen = fullLen,
                                    score = baseMix + min(sw.weight, 195_000) - matched * 20
                                )
                            )
                            matched++
                            if (matched >= 32) break
                        }
                    }
                }
            }
        }

        // TIER 3: 26-Key QWERTY Fat-Finger & Valid-Quanpin Frequency-Ratio Rescue (`keyu -> 可以`, `shutu -> 输入`, `zhudao -> 知道`, `shenne -> 什么`)
        if (enableTypoCorrection && compactNoQuote.length in 3..20 && !rawInput.contains('\'')) {
            val isNonQuanpinTypo = !hasExactQuanpinHit && !allValidQuanpin
            var typoAdded = 0
            val typoFloor = if (isNonQuanpinTypo) (if (compactNoQuote.length == 2) 45_000 else 2_200) else 22_000
            for ((variantKey, penalty) in generateQwertyTypoKeys(compactNoQuote)) {
                val hits = lookupExactCompactMerged(variantKey, exactCompact, maxItems = 3, minWeight = typoFloor)
                if (hits.isEmpty()) continue
                for ((idx, e) in hits.take(if (isNonQuanpinTypo) 3 else 2).withIndex()) {
                    val dominantRescue = !isNonQuanpinTypo && compactNoQuote.length >= 4 && (
                        (!hasExactQuanpinHit && e.weight >= 48_000) ||
                        (bestExactPhraseWeight < 14_000 && e.weight >= max(52_000, bestExactPhraseWeight * 8)) ||
                        (bestExactPhraseWeight in 14_000..64_999 && e.weight >= max(85_000, bestExactPhraseWeight * 4))
                    )
                    val minRequiredWeight = when {
                        isNonQuanpinTypo -> if (compactNoQuote.length == 2) 45_000 else 2_200
                        dominantRescue -> 48_000
                        else -> 22_000
                    }
                    if (e.weight >= minRequiredWeight) {
                        val typoBaseScore = when {
                            dominantRescue -> 1_328_000
                            isNonQuanpinTypo -> 1_210_000
                            else -> 1_060_000
                        }
                        putCnCandidate(
                            Candidate(
                                text = e.word,
                                consumedLen = fullLen,
                                score = typoBaseScore + min(e.weight, 220_000) - penalty - idx * 2_000,
                                isTypoCorrected = true
                            ),
                            rawLexWeight = e.weight
                        )
                        typoAdded++
                    }
                }
                if (typoAdded >= 12) break
            }
        }

        // TIER 4: Pure Multi-Initial Jianpin (`lkck -> 乐刻次卡`, `bwcj -> 霸王茶姬`, `dz -> 打字/地址`; when `allValidQuanpin` e.g. `ye`, stays 360,000+ pts BELOW `也`!)
        val jpBaseScore = if (!allValidQuanpin) 1_125_000 else 920_000
        val jpHits = lookupJianpinMerged(compactNoQuote, jpMap, 32)
        for ((idx, e) in jpHits.withIndex()) {
            putCnCandidate(
                c = Candidate(e.word, fullLen, jpBaseScore + min(e.weight, 195_000) - idx * 20),
                rawLexWeight = e.weight
            )
        }

        // TIER 5: Fuzzy Pinyin (`z/zh`, `c/ch`, `s/sh`, `in/ing`, `en/eng`)
        if (enableFuzzy && compactNoQuote.length in 2..14) {
            for (variant in generateFuzzyVariants(compactNoQuote)) {
                lookupExactCompactMerged(variant, exactCompact, 6).forEachIndexed { idx, e ->
                    putCnCandidate(Candidate(e.word, fullLen, 760_000 + (e.weight * 45) / 100 - idx * 30))
                }
            }
        }

        // TIER 6: Progressive Prefix Phrases & First-Syllable Single-Char Step-by-Step Candidates
        if (segs.size >= 2) {
            val maxPrefixSyl = min(segs.size - 1, 4)
            for (k in maxPrefixSyl downTo 2) {
                val pSegs = segs.subList(0, k)
                val pKey = pSegs.joinToString("'")
                val pCompact = pSegs.joinToString("")
                val consumedChars = endOffsets[k - 1]
                lookupExactSyllablesMerged(pKey, exactSyl, 8).forEachIndexed { idx, e ->
                    putCnCandidate(
                        Candidate(
                            text = e.word,
                            consumedLen = consumedChars,
                            score = 680_000 + k * 25_000 + min(e.weight, 160_000) / 3 - idx * 45
                        ),
                        queryCompactKey = pCompact,
                        querySegKey = pKey
                    )
                }
            }
            val firstSyl = segs[0]
            val firstConsumed = endOffsets[0]
            if (VALID_SYLLABLE_SET.contains(firstSyl)) {
                exactSyl[firstSyl]?.take(28)?.forEachIndexed { idx, e ->
                    putCnCandidate(
                        Candidate(
                            text = e.word,
                            consumedLen = firstConsumed,
                            score = 560_000 + min(e.weight, 180_000) / 4 - idx * 36
                        ),
                        queryCompactKey = firstSyl,
                        querySegKey = firstSyl
                    )
                }
            } else {
                singleInit[firstSyl]?.take(20)?.forEachIndexed { idx, e ->
                    putCnCandidate(
                        Candidate(
                            text = e.word,
                            consumedLen = firstConsumed,
                            score = 545_000 + min(e.weight, 180_000) / 4 - idx * 36
                        ),
                        queryCompactKey = firstSyl,
                        querySegKey = firstSyl
                    )
                }
            }
        }

        val sortedAll = seen.values.sortedByDescending { it.score }.toMutableList()
        if (segs.size >= 3 && sortedAll.size >= 3 && sortedAll[0].consumedLen == fullLen) {
            var bestPrefixIdx = -1
            for (idx in 1 until sortedAll.size) {
                val cand = sortedAll[idx]
                if (cand.consumedLen in 2 until fullLen && cand.text.length in 2..4) {
                    bestPrefixIdx = idx
                    break
                }
            }
            if (bestPrefixIdx > 1) {
                val promoted = sortedAll.removeAt(bestPrefixIdx)
                sortedAll.add(1, promoted)
            }
        }
        return sortedAll.take(limit)
    }

    fun formatChinesePreedit(
        rawInput: String,
        shuangpinSchema: ShuangpinSchema,
        expandShuangpinPreedit: Boolean
    ): String {
        if (rawInput.isEmpty()) return ""
        if (rawInput.startsWith("=") || ((rawInput.startsWith("v") || rawInput.startsWith("V")) && rawInput.any { it.isDigit() })) {
            return rawInput
        }
        if (shuangpinSchema != ShuangpinSchema.QUANPIN) {
            val plan = ShuangpinMapper.decodeShuangpinBuffer(rawInput, shuangpinSchema, VALID_SYLLABLE_SET)
            if (plan != null) {
                return if (expandShuangpinPreedit) plan.primarySegmentedPreedit else rawInput
            }
        }
        return segmentSyllables(rawInput.lowercase()).joinToString("'")
    }

    /**
     * v2.0.0 Unified Chinese + Shuangpin + Single-Buffer Mixed CN/EN + Dynamic Macros Candidate Query.
     */
    fun queryChineseEnhanced(
        rawInput: String,
        shuangpinSchema: ShuangpinSchema,
        enableMixedCnEn: Boolean,
        enableDynamicMacros: Boolean,
        enableFuzzy: Boolean,
        enableTypoCorrection: Boolean = true,
        prevCommittedWord: String? = null,
        editorContext: ContextualLexiconIntelligence.EditorContextSnapshot = ContextualLexiconIntelligence.EditorContextSnapshot.EMPTY,
        limit: Int = 48
    ): List<Candidate> {
        if (rawInput.isBlank()) return emptyList()
        val fullLen = rawInput.length

        val macros = if (enableDynamicMacros) DynamicCandidateMacros.resolveTriggerMacros(rawInput) else emptyList()
        // Pure calculator expression (`=128*3.5` or `v128*3.5`): return crisp math results immediately!
        if (macros.isNotEmpty() && (rawInput[0] == '=' || ((rawInput[0] == 'v' || rawInput[0] == 'V') && rawInput.any { it.isDigit() }))) {
            return macros.mapIndexed { idx, mc ->
                Candidate(text = mc.text, consumedLen = fullLen, score = 1_650_000 - idx * 10_000)
            }
        }

        val baseList = ArrayList<Candidate>(limit + 8)
        val seenWords = HashSet<String>(limit * 2)

        fun addBase(c: Candidate) {
            if (c.text.isNotEmpty() && seenWords.add(c.text)) {
                baseList.add(c)
            }
        }

        var decodedViaShuangpin = false
        if (shuangpinSchema != ShuangpinSchema.QUANPIN) {
            val plan = ShuangpinMapper.decodeShuangpinBuffer(rawInput, shuangpinSchema, VALID_SYLLABLE_SET)
            if (plan != null) {
                decodedViaShuangpin = true
                val rawCleanLen = rawInput.replace("'", "").length
                val pooled = LinkedHashMap<String, Candidate>(limit * 2)
                for ((pathIdx, sylPath) in plan.alternativeSyllablePaths.take(6).withIndex()) {
                    val joinedSeg = sylPath.joinToString("'")
                    val joinedLen = joinedSeg.length
                    val firstSylLen = sylPath.firstOrNull()?.length ?: joinedLen
                    val pathPenalty = pathIdx * 45
                    val subCands = queryChineseOnly(
                        rawInput = joinedSeg,
                        enableFuzzy = enableFuzzy,
                        enableTypoCorrection = false,
                        prevCommittedWord = prevCommittedWord,
                        editorContext = editorContext,
                        limit = 28
                    )
                    for (sc in subCands) {
                        val mappedConsumed = when {
                            sc.consumedLen >= joinedLen -> fullLen
                            sc.consumedLen <= firstSylLen -> min(fullLen, 2)
                            else -> {
                                // Count how many syllables were consumed in joinedSeg (`a'b'c`)
                                val consumedPrefix = joinedSeg.substring(0, sc.consumedLen.coerceAtMost(joinedLen))
                                val sylConsumed = consumedPrefix.count { it == '\'' } + 1
                                min(fullLen, min(rawCleanLen, sylConsumed * 2))
                            }
                        }
                        val adj = sc.copy(consumedLen = mappedConsumed, score = sc.score - pathPenalty)
                        val prev = pooled[adj.text]
                        if (prev == null || adj.score > prev.score) {
                            pooled[adj.text] = adj
                        }
                    }
                }
                for (c in pooled.values.sortedByDescending { it.score }) {
                    addBase(c)
                }
            }
        }

        if (!decodedViaShuangpin) {
            for (c in queryChineseOnly(rawInput, enableFuzzy, enableTypoCorrection, prevCommittedWord, editorContext, limit)) {
                addBase(c)
            }
        }

        // Single-Buffer Chinese + English Mixed Viterbi Lattice (`wozaiyonggithubxiedaima` -> `我在用GitHub写代码`)
        if (enableMixedCnEn && !decodedViaShuangpin && rawInput.length in 5..56 && rawInput.all { it in 'a'..'z' || it in 'A'..'Z' || it == '\'' }) {
            val exactSyl: HashMap<String, MutableList<WordEntry>>
            val exactCompact: HashMap<String, MutableList<WordEntry>>
            val enExact: HashMap<String, WordEntry>
            val contMap: HashMap<String, MutableList<WordEntry>>
            synchronized(lock) {
                exactSyl = exactSyllableMap
                exactCompact = exactCompactMap
                enExact = enExactMap
                contMap = corpusContinuationMap
            }
            val mixedHits = MixedCnEnLatticeDecoder.decodeMixedSentence(
                rawBuffer = rawInput,
                validSyllables = VALID_SYLLABLE_SET,
                segmentPinyin = { s -> segmentSyllablesWithOffsets(s, exactSyl).syllables },
                lookupChinesePhrase = { compactKey, segKey ->
                    val list = lookupExactSyllablesMerged(segKey, exactSyl, 8)
                        .ifEmpty { lookupExactCompactMerged(compactKey, exactCompact, 8) }
                    val best = list.take(6).maxByOrNull { e ->
                        e.weight + computeUserBoostScore(compactKey, segKey, e.word) +
                            computeContextBigramBonus(prevCommittedWord, e.word, contMap)
                    }
                    best?.let { it.word to (it.weight + computeUserBoostScore(compactKey, segKey, it.word)) }
                },
                lookupEnglishWord = { lk ->
                    enExact[lk]?.let { it.word to it.weight }
                }
            )
            if (mixedHits.isNotEmpty()) {
                val segs = segmentSyllables(rawInput.lowercase())
                val hasUpper = rawInput.any { it in 'A'..'Z' }
                val isPureValidQuanpin = segs.isNotEmpty() && segs.all { it in VALID_SYLLABLE_SET }
                val protectPureCnTop1 = isPureValidQuanpin && !hasUpper && baseList.isNotEmpty() && baseList[0].consumedLen == fullLen
                for ((mIdx, mh) in mixedHits.withIndex()) {
                    if (seenWords.add(mh.text)) {
                        val mappedConsumed = if (mh.consumedChars >= rawInput.replace("'", "").length) fullLen else mh.consumedChars.coerceAtMost(fullLen)
                        val isFullMixed = (mappedConsumed == fullLen)
                        val insertIdx = when {
                            !isFullMixed -> min(2, baseList.size)
                            protectPureCnTop1 -> (1 + mIdx).coerceAtMost(baseList.size)
                            else -> mIdx.coerceAtMost(baseList.size)
                        }
                        val mixedCand = Candidate(
                            text = mh.text,
                            consumedLen = mappedConsumed,
                            score = if (insertIdx == 0) 1_480_000 else 1_265_000 - mIdx * 10_000,
                            isEnglish = false
                        )
                        baseList.add(insertIdx.coerceAtMost(baseList.size), mixedCand)
                    }
                }
            }
        }

        // Inject Date / Time / Lunar macros (`rq`, `sj`, `xq`, `dt`, `ts`, `nl`) at their target rank
        if (macros.isNotEmpty()) {
            for (mc in macros) {
                if (seenWords.add(mc.text)) {
                    val targetIdx = mc.insertRank.coerceIn(0, baseList.size)
                    baseList.add(targetIdx, Candidate(mc.text, fullLen, 1_270_000 - targetIdx * 1000))
                }
            }
        }

        // Inject Chinese -> Dual Emoji + Kaomoji candidate decorators (`开心` -> `😊`, `(≧▽≦)` at slots #2..#3)
        if (enableDynamicMacros && baseList.isNotEmpty()) {
            val topCand = baseList[0]
            val decorations = DynamicCandidateMacros.decorateWithExpressions(topCand.text)
            var offset = 0
            for (expr in decorations.take(2)) {
                if (seenWords.add(expr)) {
                    val insertAt = min(2 + offset, baseList.size)
                    baseList.add(insertAt, Candidate(expr, topCand.consumedLen, topCand.score - 15_000 - offset * 4_000))
                    offset++
                }
            }
        }

        return baseList.take(limit)
    }

    /**
     * Pure English Completion + 26-Key QWERTY Typo Auto-Correction (`teh -> the`, `hellp -> hello`, `recieve -> receive`).
     */
    /**
     * Bounded Weighted Damerau-Levenshtein Distance (`maxEdits` <= 1 or 2):
     * Returns >= 0f weighted edit cost if within threshold, or -1f if too far.
     * Models:
     * - Adjacent transposition (`tpye -> type`, `recieve -> receive`): 0.72
     * - Physical 26-key neighbor fat-finger (`hellp -> hello`): 0.82
     * - Vowel / phonetic confusion (`definately -> definitely`, `seperate -> separate`): 0.85
     * - Missing letter (`enviroment -> environment`, `accomodate -> accommodate`): 0.92
     * - Extra stray letter (`untill -> until`, `typingg -> typing`): 0.90
     * - Arbitrary substitution: 1.05
     */
    private fun weightedDamerauDistance(src: String, dst: String, maxCost: Float): Float {
        val n = src.length
        val m = dst.length
        if (kotlin.math.abs(n - m) > 2) return -1f
        if (src == dst) return 0f

        val prev2 = FloatArray(m + 1)
        var prev1 = FloatArray(m + 1) { j -> j * 0.92f }
        var curr = FloatArray(m + 1)

        for (i in 1..n) {
            curr[0] = i * 0.90f
            var rowMin = curr[0]
            val sc = src[i - 1]
            for (j in 1..m) {
                val dc = dst[j - 1]
                val subCost = when {
                    sc == dc -> 0f
                    isQwertyNeighborChar(sc, dc) -> 0.82f
                    isPhoneticConfusable(sc, dc) -> 0.85f
                    else -> 1.05f
                }
                val delCost = if (i >= 2 && src[i - 1] == src[i - 2]) 0.76f else 0.90f
                val insCost = if (j >= 2 && dst[j - 1] == dst[j - 2]) 0.78f else 0.92f

                var best = min(
                    min(prev1[j] + delCost, curr[j - 1] + insCost),
                    prev1[j - 1] + subCost
                )
                if (i > 1 && j > 1 && sc == dst[j - 2] && src[i - 2] == dc) {
                    best = min(best, prev2[j - 2] + 0.72f)
                }
                curr[j] = best
                if (best < rowMin) rowMin = best
            }
            if (rowMin > maxCost + 0.15f) return -1f
            System.arraycopy(prev1, 0, prev2, 0, m + 1)
            val tmp = prev1
            prev1 = curr
            curr = tmp
        }
        val finalCost = prev1[m]
        return if (finalCost <= maxCost) finalCost else -1f
    }

    private fun adaptEnglishCase(dictWord: String, rawInput: String, isCapsLocked: Boolean): String {
        if (dictWord.startsWith("I'") || dictWord == "I") {
            return if (isCapsLocked || (rawInput.length >= 2 && rawInput.all { !it.isLetter() || it.isUpperCase() })) {
                dictWord.uppercase()
            } else dictWord
        }
        val isAllUpper = (rawInput.length >= 2 && rawInput.all { !it.isLetter() || it.isUpperCase() }) || isCapsLocked
        val isTitleCase = !isAllUpper && rawInput.firstOrNull()?.isUpperCase() == true
        return when {
            isAllUpper -> dictWord.uppercase()
            isTitleCase -> dictWord.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            else -> dictWord
        }
    }

    /**
     * Core English Spell-Correction Model: returns ranked correction candidates for a potentially misspelled English word.
     */
    fun queryEnglishSpellCorrections(
        rawWord: String,
        isCapsLocked: Boolean = false,
        maxResults: Int = 8
    ): List<Candidate> {
        val lower = rawWord.lowercase().filter { it in 'a'..'z' }
        if (lower.length < 2 || lower.length > 20) return emptyList()

        val buckets: Array<MutableList<EnSpellItem>>
        val enExact: HashMap<String, WordEntry>
        synchronized(lock) {
            buckets = enSpellBuckets
            enExact = enExactMap
        }

        val fullLen = rawWord.length
        val results = LinkedHashMap<String, Candidate>(16)

        // 1. Instant Curated Misspelling & Contraction Lookup (`tpye -> type`, `definately -> definitely`, `dont -> don't`)
        EN_COMMON_SPELL_FIXES[lower]?.forEachIndexed { idx, fix ->
            val cased = adaptEnglishCase(fix, rawWord, isCapsLocked)
            val sc = 1_190_000 - idx * 12_000
            results[cased] = Candidate(cased, fullLen, sc, isEnglish = true, isTypoCorrected = true)
        }

        if (lower.length < 3) {
            return results.values.sortedByDescending { it.score }.take(maxResults)
        }

        // 2. Fast Bitmask-Filtered Weighted Damerau-Levenshtein Model Search across length L-2 .. L+2
        val qLen = lower.length
        val qMask = computeAlphaMask(lower)
        val allowTwoEdits = qLen >= 5
        val maxCost = if (allowTwoEdits) 1.88f else 1.06f
        val maxMaskPop = if (allowTwoEdits) 4 else 2
        val minL = max(3, qLen - (if (allowTwoEdits) 2 else 1))
        val maxL = min(22, qLen + (if (allowTwoEdits) 2 else 1))

        for (len in minL..maxL) {
            val bList = buckets[len]
            for (item in bList) {
                if (item.lower == lower) continue
                if (Integer.bitCount(qMask xor item.charMask) > maxMaskPop) continue
                // Require plausible frequency floor for 2-edit candidates so obscure rare words never noisy-match
                if (kotlin.math.abs(len - qLen) >= 2 && item.weight < 8_000) continue
                if (item.weight < 1_200) continue

                val dist = weightedDamerauDistance(lower, item.lower, maxCost)
                if (dist < 0f) continue
                if (dist > 1.10f && item.weight < 12_000) continue

                val firstCharBonus = if (item.lower[0] == lower[0]) 18_000 else -14_000
                val lastCharBonus = if (item.lower.last() == lower.last()) 7_000 else 0
                val sameLenBonus = if (len == qLen) 18_000 else 0
                val freqBonus = min(item.weight, 95_000)
                val editPenalty = (dist * 82_000f).toInt()
                val score = 1_120_000 + freqBonus + firstCharBonus + lastCharBonus + sameLenBonus - editPenalty

                val cased = adaptEnglishCase(item.word, rawWord, isCapsLocked)
                val prev = results[cased]
                if (prev == null || score > prev.score) {
                    results[cased] = Candidate(cased, fullLen, score, isEnglish = true, isTypoCorrected = true)
                }
            }
        }

        // Ignore suggestions if `lower` is already a very common valid English word and suggestion has lower weight
        val exactHit = enExact[lower]
        val filtered = if (exactHit != null && exactHit.weight >= 35_000 && lower !in EN_COMMON_SPELL_FIXES) {
            results.values.filter { cand ->
                val cKey = cand.text.lowercase().filter { it in 'a'..'z' }
                val cWt = enExact[cKey]?.weight ?: 0
                // Still offer transposition/contraction siblings if significantly more common (e.g. `form` -> `from`)
                cWt > exactHit.weight + 1_500 || cand.text.contains('\'')
            }
        } else {
            results.values.toList()
        }

        return filtered.sortedByDescending { it.score }.take(maxResults)
    }

    /**
     * Used in default English Single-Letter Direct Mode (`英·单字`):
     * Since the literal characters are ALREADY directly inside the editor untouched,
     * puts the model's TOP CORRECTED WORD at #1 whenever a word is mistyped (or contraction-missing),
     * followed by clean prefix completions!
     */
    fun queryEnglishDirectAssist(
        typedToken: String,
        isCapsLocked: Boolean = false,
        postSpaceRetrospective: Boolean = false,
        limit: Int = 10
    ): List<Candidate> {
        val lower = typedToken.lowercase().filter { it in 'a'..'z' }
        if (lower.length < 2) return emptyList()

        val enBkt: HashMap<String, MutableList<WordEntry>>
        val enExact: HashMap<String, WordEntry>
        synchronized(lock) {
            enBkt = enPrefixBucket
            enExact = enExactMap
        }

        val isKnownValid = enExact.containsKey(lower) && lower !in EN_COMMON_SPELL_FIXES
        if (postSpaceRetrospective && isKnownValid) {
            // After pressing Space on a correctly spelled word, don't nag with spell corrections!
            return emptyList()
        }

        val out = LinkedHashMap<String, Candidate>(limit * 2)
        val fullLen = typedToken.length

        // 1. Spell-correction candidates (prioritized at #1 when word is unknown/misspelled!)
        val corrections = queryEnglishSpellCorrections(typedToken, isCapsLocked, maxResults = 6)
        for ((idx, c) in corrections.withIndex()) {
            val boost = if (!isKnownValid) 120_000 - idx * 4_000 else -25_000 - idx * 4_000
            out[c.text] = c.copy(score = c.score + boost)
        }

        if (postSpaceRetrospective) {
            return out.values.sortedByDescending { it.score }.take(limit)
        }

        // 2. Prefix completions while actively typing letters
        enBkt[lower.take(2)]?.let { bucket ->
            var added = 0
            for (e in bucket) {
                val norm = e.word.lowercase().filter { it.isLetterOrDigit() }
                if (norm.length > lower.length && norm.startsWith(lower)) {
                    val cased = adaptEnglishCase(e.word, typedToken, isCapsLocked)
                    val score = 1_040_000 + min(e.weight, 95_000) - (norm.length - lower.length) * 4_500 +
                        computeUserBoostScore(lower, lower, cased)
                    val prev = out[cased]
                    if (prev == null || score > prev.score) {
                        out[cased] = Candidate(cased, fullLen, score, isEnglish = true)
                    }
                    added++
                    if (added >= limit) break
                } else if (norm == lower && e.word != typedToken) {
                    // Casing normalization suggestion (e.g. `github` -> `GitHub`, `deepseek` -> `DeepSeek`, `android` -> `Android`)
                    val score = 1_160_000 + min(e.weight, 99_000)
                    out[e.word] = Candidate(e.word, fullLen, score, isEnglish = true)
                }
            }
        }

        for ((idx, expr) in EmojiAndKaomojiSuite.lookupInlineDecorations(lower).take(2).withIndex()) {
            if (!out.containsKey(expr)) {
                out[expr] = Candidate(expr, fullLen, 1_145_000 - idx * 5_000, isEnglish = false)
            }
        }
        return out.values.sortedByDescending { it.score }.take(limit)
    }

    /**
     * Pure English Composing Mode (`英·词语`): literal typed string protected at #1,
     * with full Damerau-Levenshtein + Phonetic + Contraction spell corrections right alongside!
     */
    fun queryEnglishOnly(
        rawInput: String,
        isCapsLocked: Boolean = false,
        enableTypoCorrection: Boolean = true,
        limit: Int = 28
    ): List<Candidate> {
        if (rawInput.isBlank()) return emptyList()
        val enBkt: HashMap<String, MutableList<WordEntry>>
        val enExact: HashMap<String, WordEntry>
        synchronized(lock) {
            enBkt = enPrefixBucket
            enExact = enExactMap
        }

        val fullLen = rawInput.length
        val lowerClean = rawInput.lowercase().filter { it.isLetterOrDigit() }
        val seen = LinkedHashMap<String, Candidate>(limit * 2)
        val exactKnown = enExact.containsKey(lowerClean) && lowerClean !in EN_COMMON_SPELL_FIXES

        // Literal typed string stays at #1 in composing mode so Space/Enter never forcibly overwrites identifiers
        seen[rawInput] = Candidate(
            text = rawInput,
            consumedLen = fullLen,
            score = 1_300_000 + computeUserBoostScore(lowerClean, lowerClean, rawInput),
            isEnglish = true
        )

        if (enableTypoCorrection && lowerClean.length >= 2) {
            val corrections = queryEnglishSpellCorrections(rawInput, isCapsLocked, maxResults = 8)
            for ((idx, c) in corrections.withIndex()) {
                val adjScore = if (!exactKnown) 1_260_000 - idx * 6_000 else 960_000 - idx * 6_000
                val prev = seen[c.text]
                if (prev == null || adjScore > prev.score) {
                    seen[c.text] = c.copy(score = adjScore)
                }
            }
        }

        if (lowerClean.length >= 2) {
            enBkt[lowerClean.take(2)]?.let { bucket ->
                var added = 0
                for (e in bucket) {
                    val norm = e.word.lowercase().filter { it.isLetterOrDigit() }
                    if (norm == lowerClean || norm.startsWith(lowerClean)) {
                        val cased = if (norm == lowerClean && e.word != rawInput && rawInput.all { it.isLowerCase() }) {
                            e.word
                        } else {
                            adaptEnglishCase(e.word, rawInput, isCapsLocked)
                        }
                        val exactBonus = if (norm == lowerClean) 1_150_000 else 1_020_000 - (norm.length - lowerClean.length) * 4_000
                        val uBoost = computeUserBoostScore(lowerClean, lowerClean, cased)
                        val score = exactBonus + min(e.weight, 100_000) + uBoost
                        val prev = seen[cased]
                        if (prev == null || score > prev.score) {
                            seen[cased] = Candidate(cased, fullLen, score, isEnglish = true)
                        }
                        added++
                        if (added >= limit) break
                    }
                }
            }
        }

        return seen.values.sortedByDescending { it.score }.take(limit)
    }

    private fun generateFuzzyVariants(s: String): List<String> {
        val out = ArrayList<String>(4)
        if (s.startsWith("zh")) out.add("z" + s.substring(2))
        else if (s.startsWith("z")) out.add("zh" + s.substring(1))
        if (s.startsWith("ch")) out.add("c" + s.substring(2))
        else if (s.startsWith("c")) out.add("ch" + s.substring(1))
        if (s.startsWith("sh")) out.add("s" + s.substring(2))
        else if (s.startsWith("s")) out.add("sh" + s.substring(1))

        if (s.endsWith("ing")) out.add(s.dropLast(3) + "in")
        else if (s.endsWith("in")) out.add(s + "g")
        if (s.endsWith("eng")) out.add(s.dropLast(3) + "en")
        else if (s.endsWith("en")) out.add(s + "g")
        return out
    }

    fun predictNextWords(lastWord: String, pureEnglishMode: Boolean = false, limit: Int = 12): List<String> {
        val clean = lastWord.trim()
        if (clean.isEmpty()) return emptyList()

        val result = ArrayList<String>(limit + 4)
        fun addUnique(w: String) {
            if (w.isNotBlank() && w != clean && !result.contains(w)) {
                if (pureEnglishMode && w.any { it.code >= 0x4E00 }) return
                if (!pureEnglishMode && w.all { it.code < 128 }) return
                result.add(w)
            }
        }

        userBigramStats[clean]?.entries
            ?.sortedByDescending { it.value.count * 100_000L + it.value.lastSeq }
            ?.forEach { addUnique(it.key) }

        if (pureEnglishMode) {
            DEFAULT_EN_BIGRAMS[clean.lowercase()]?.forEach { addUnique(it) }
            return result.take(limit)
        }

        DEFAULT_CN_BIGRAMS[clean]?.forEach { addUnique(it) }
        if (clean.length >= 2) {
            val tail2 = clean.takeLast(2)
            if (tail2 != clean) DEFAULT_CN_BIGRAMS[tail2]?.forEach { addUnique(it) }
        }

        val contMap: HashMap<String, MutableList<WordEntry>>
        synchronized(lock) { contMap = corpusContinuationMap }

        if (clean.length == 1) {
            contMap[clean]?.forEach { addUnique(it.word) }
        } else if (clean.length >= 2) {
            val p2 = clean.takeLast(2)
            contMap[p2]?.forEach { addUnique(it.word) }
            val p1 = clean.takeLast(1)
            if (result.size < limit) {
                DEFAULT_CN_BIGRAMS[p1]?.take(5)?.forEach { addUnique(it) }
                contMap[p1]?.take(6)?.forEach { addUnique(it.word) }
            }
        }

        return result.take(limit)
    }

    fun recordSelection(
        queryCompact: String?,
        querySegmented: String?,
        prevCommitted: String?,
        selectedWord: String
    ) {
        val w = selectedWord.trim()
        if (w.isEmpty() || w.length > 16) return
        val seq = ++learningSeqCounter

        val gStat = userWordStats.getOrPut(w) { UserWordStat(0, seq) }
        gStat.count += 1
        gStat.lastSeq = seq

        val qc = queryCompact?.lowercase()?.replace("'", "")?.trim().orEmpty()
        if (qc.isNotEmpty()) {
            val qStat = userQueryWordStats.getOrPut("$qc\t$w") { UserWordStat(0, seq) }
            qStat.count += 1
            qStat.lastSeq = seq
        }
        val qs = querySegmented?.lowercase()?.trim('\'').orEmpty()
        if (qs.isNotEmpty() && qs != qc) {
            val qsStat = userQueryWordStats.getOrPut("$qs\t$w") { UserWordStat(0, seq) }
            qsStat.count += 1
            qsStat.lastSeq = seq
        }

        val prev = prevCommitted?.trim().orEmpty()
        if (prev.isNotEmpty() && prev.length <= 10 && prev != w) {
            val nextMap = userBigramStats.getOrPut(prev) { ConcurrentHashMap() }
            val bStat = nextMap.getOrPut(w) { UserWordStat(0, seq) }
            bStat.count += 1
            bStat.lastSeq = seq
        }

        saveUserLearningAsync()
    }

    /**
     * Immediate-Backspace Negative Feedback (<4.0s after candidate selection):
     * Reverts accidental `recordSelection` boost so a single mis-tap never permanently pollutes #1 ranking!
     */
    fun penalizeRejectedSelection(
        queryCompact: String?,
        querySegmented: String?,
        prevCommitted: String?,
        rejectedWord: String
    ) {
        val w = rejectedWord.trim()
        if (w.isEmpty() || w.length > 16) return

        userWordStats[w]?.let { st ->
            st.count = (st.count - 2).coerceAtLeast(0)
            if (st.count == 0) userWordStats.remove(w)
        }
        val qc = queryCompact?.lowercase()?.replace("'", "")?.trim().orEmpty()
        if (qc.isNotEmpty()) {
            val k = "$qc\t$w"
            userQueryWordStats[k]?.let { st ->
                st.count = (st.count - 2).coerceAtLeast(0)
                if (st.count == 0) userQueryWordStats.remove(k)
            }
        }
        val qs = querySegmented?.lowercase()?.trim('\'').orEmpty()
        if (qs.isNotEmpty() && qs != qc) {
            val k = "$qs\t$w"
            userQueryWordStats[k]?.let { st ->
                st.count = (st.count - 2).coerceAtLeast(0)
                if (st.count == 0) userQueryWordStats.remove(k)
            }
        }
        val prev = prevCommitted?.trim().orEmpty()
        if (prev.isNotEmpty()) {
            userBigramStats[prev]?.get(w)?.let { bst ->
                bst.count = (bst.count - 2).coerceAtLeast(0)
                if (bst.count == 0) userBigramStats[prev]?.remove(w)
            }
        }
        saveUserLearningAsync()
    }

    fun learnCustomPhrase(segmentedPinyin: String, combinedWord: String) {
        val cleanPy = segmentedPinyin.lowercase().trim('\'')
        val cleanWord = combinedWord.trim()
        if (cleanPy.isEmpty() || cleanWord.length !in 2..6) return
        if (cleanWord.any { it.code < 0x4E00 }) return
        val syls = cleanPy.split('\'').filter { it.isNotEmpty() }
        if (syls.size < 2) return

        val key = "$cleanPy\t$cleanWord"
        val rec = userCustomPhrases.getOrPut(key) { CustomPhraseRecord(cleanPy, cleanWord, 0) }
        rec.count += 1
        val seq = ++learningSeqCounter
        val compact = cleanPy.replace("'", "")
        userQueryWordStats["$compact\t$cleanWord"] = UserWordStat(rec.count + 1, seq)
        userQueryWordStats["$cleanPy\t$cleanWord"] = UserWordStat(rec.count + 1, seq)

        if (rec.count >= 2) {
            synchronized(lock) {
                injectCustomPhraseLocked(cleanPy, cleanWord, 165_000 + min(80_000, rec.count * 20_000))
            }
        }
        saveUserLearningAsync()
    }

    private fun userLearningFileV2(): File = File(context.filesDir, USER_LEARNING_FILE_V2)

    private fun loadUserLearningInternal() {
        val f = userLearningFileV2()
        if (!f.exists()) return
        var maxSeq = 1L
        runCatching {
            f.forEachLine(Charsets.UTF_8) { line ->
                val parts = line.split('\t')
                when (parts.firstOrNull()) {
                    "W" -> if (parts.size >= 4) {
                        val cnt = parts[2].toIntOrNull() ?: 1
                        val seq = parts[3].toLongOrNull() ?: 1L
                        userWordStats[parts[1]] = UserWordStat(cnt, seq)
                        if (seq > maxSeq) maxSeq = seq
                    }
                    "Q" -> if (parts.size >= 5) {
                        val qKey = "${parts[1]}\t${parts[2]}"
                        val cnt = parts[3].toIntOrNull() ?: 1
                        val seq = parts[4].toLongOrNull() ?: 1L
                        userQueryWordStats[qKey] = UserWordStat(cnt, seq)
                        if (seq > maxSeq) maxSeq = seq
                    }
                    "P" -> if (parts.size >= 4) {
                        val py = parts[1]
                        val w = parts[2]
                        val cnt = parts[3].toIntOrNull() ?: 1
                        userCustomPhrases["$py\t$w"] = CustomPhraseRecord(py, w, cnt)
                    }
                    "B" -> if (parts.size >= 3) {
                        val prev = parts[1]
                        val map = ConcurrentHashMap<String, UserWordStat>()
                        for (tok in parts[2].split('|')) {
                            if (tok.isBlank()) continue
                            val sub = tok.split(':')
                            val nw = sub[0]
                            val cnt = sub.getOrNull(1)?.toIntOrNull() ?: 1
                            val seq = sub.getOrNull(2)?.toLongOrNull() ?: 1L
                            if (nw.isNotBlank()) {
                                map[nw] = UserWordStat(cnt, seq)
                                if (seq > maxSeq) maxSeq = seq
                            }
                        }
                        if (map.isNotEmpty()) userBigramStats[prev] = map
                    }
                }
            }
        }
        learningSeqCounter = maxSeq + 1L
    }

    private fun saveUserLearningAsync() {
        ioExecutor.execute {
            try {
                val sb = StringBuilder(16384)
                userWordStats.entries
                    .sortedByDescending { it.value.lastSeq }
                    .take(1500)
                    .forEach { (w, st) ->
                        sb.append("W\t").append(w).append('\t').append(st.count).append('\t').append(st.lastSeq).append('\n')
                    }
                userQueryWordStats.entries
                    .sortedByDescending { it.value.lastSeq }
                    .take(2500)
                    .forEach { (qk, st) ->
                        sb.append("Q\t").append(qk).append('\t').append(st.count).append('\t').append(st.lastSeq).append('\n')
                    }
                userCustomPhrases.values
                    .take(600)
                    .forEach { rec ->
                        sb.append("P\t").append(rec.segmentedPinyin).append('\t').append(rec.word).append('\t').append(rec.count).append('\n')
                    }
                userBigramStats.entries
                    .take(1000)
                    .forEach { (prev, nextMap) ->
                        val items = nextMap.entries
                            .sortedByDescending { it.value.count * 100_000L + it.value.lastSeq }
                            .take(10)
                            .joinToString("|") { "${it.key}:${it.value.count}:${it.value.lastSeq}" }
                        if (items.isNotEmpty()) {
                            sb.append("B\t").append(prev).append('\t').append(items).append('\n')
                        }
                    }
                val tmp = File(context.filesDir, "$USER_LEARNING_FILE_V2.tmp")
                tmp.writeText(sb.toString(), Charsets.UTF_8)
                tmp.renameTo(userLearningFileV2())
            } catch (_: Throwable) {
            }
        }
    }
}
