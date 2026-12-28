// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.BufferedWriter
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
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

/**
 * High-speed Bilingual CN-EN Lexicon & Pinyin Sentence Composition Engine for CrispType (轻言).
 *
 * - Default Built-in Lexicon (100% GPL-free permissive MIT + Apache-2.0 + Unlicense):
 *   190,017 high-frequency Chinese (165,000) & English/Tech (25,017) entries.
 * - Optional User-Triggered Online Extended Lexicon:
 *   End-users can download & compile the full iDvel/rime-ice dictionary directly onto device-private
 *   storage (`filesDir/lexicons/`) at runtime with instant live hot-reload.
 */
class BilingualLexiconEngine(private val context: Context) {

    data class WordEntry(val word: String, val weight: Int)

    data class Candidate(
        val text: String,
        val consumedLen: Int,
        val score: Int,
        val isEnglish: Boolean = false,
        val comment: String = ""
    )

    @Volatile
    var isLoaded: Boolean = false
        private set

    private val lock = Any()
    private var exactPinyinMap = HashMap<String, MutableList<WordEntry>>(131072)
    private var jianpinMap = HashMap<String, MutableList<WordEntry>>(32768)
    private var t9Map = HashMap<String, MutableList<WordEntry>>(32768)
    private var enExactOrPrefix = ArrayList<Pair<String, WordEntry>>(26000)
    private var enPrefixBucket = HashMap<String, MutableList<WordEntry>>(4096)

    private val userBoost = ConcurrentHashMap<String, Int>()
    private val userBigram = ConcurrentHashMap<String, MutableList<String>>()
    private val ioExecutor = Executors.newSingleThreadExecutor()

    init {
        activeInstance = WeakReference(this)
    }

    companion object {
        @Volatile
        private var activeInstance: WeakReference<BilingualLexiconEngine>? = null

        private const val OVERLAY_DIR = "lexicons"
        private const val OVERLAY_CN = "rime_ice_cn.tsv"
        private const val OVERLAY_EN = "rime_ice_en.tsv"
        private const val OVERLAY_META = "rime_ice_meta.txt"

        private val RIME_ICE_URLS = listOf(
            "https://ghfast.top/https://github.com/iDvel/rime-ice/releases/download/nightly/full.zip",
            "https://github.com/iDvel/rime-ice/releases/download/nightly/full.zip"
        )

        fun getOverlayStatus(context: Context): Pair<Boolean, String> {
            val dir = File(context.filesDir, OVERLAY_DIR)
            val cn = File(dir, OVERLAY_CN)
            val meta = File(dir, OVERLAY_META)
            return if (cn.exists() && cn.length() > 100_000L) {
                val desc = if (meta.exists()) meta.readText(Charsets.UTF_8).trim() else "已启用本地雾凇增强词库"
                true to desc
            } else {
                false to "当前词源：内置 19.0 万纯 MIT / Apache-2.0 宽松合规双语词库（开箱离线可用）"
            }
        }

        fun resetToBuiltInLexicon(context: Context): String {
            val dir = File(context.filesDir, OVERLAY_DIR)
            File(dir, OVERLAY_CN).delete()
            File(dir, OVERLAY_EN).delete()
            File(dir, OVERLAY_META).delete()
            activeInstance?.get()?.reloadAsync()
            return "已恢复为内置 19.0 万纯 MIT / Apache-2.0 宽松双语词库并完成热重载"
        }

        fun downloadOnlineRimeIceAsync(
            context: Context,
            onProgress: (String) -> Unit,
            onComplete: (Boolean, String) -> Unit
        ) {
            Thread({
                val dir = File(context.filesDir, OVERLAY_DIR)
                dir.mkdirs()
                val tmpZip = File(dir, "rime_ice_tmp.zip")
                try {
                    var downloaded = false
                    var lastErr = ""
                    for (u in RIME_ICE_URLS) {
                        try {
                            onProgress("正在连接词库源拉取 rime-ice full.zip…")
                            downloadFileWithRedirects(u, tmpZip) { mb ->
                                onProgress("正在下载雾凇完整词库包 (${String.format("%.1f", mb)} MB)…")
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
                        onComplete(false, "在线拉取雾凇词库失败 ($lastErr)，请检查网络后重试")
                        return@Thread
                    }

                    onProgress("正在本机解析并编译 22 万+ 高频中英词条…")
                    val cnMap = HashMap<Pair<String, String>, Int>(262144)
                    val enMap = HashMap<String, Pair<String, Int>>(32768)

                    val cnSpecs = mapOf(
                        "cn_dicts/8105.dict.yaml" to Triple(0, 500, 15000),
                        "cn_dicts/base.dict.yaml" to Triple(3, 120, 155000),
                        "cn_dicts/ext.dict.yaml" to Triple(40, 80, 30000),
                        "cn_dicts/tencent.dict.yaml" to Triple(900, 100, 35000),
                        "cn_dicts/others.dict.yaml" to Triple(0, 200, 3000)
                    )

                    ZipInputStream(BufferedInputStream(FileInputStream(tmpZip), 65536)).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            val name = entry.name
                            val cleanName = cnSpecs.keys.firstOrNull { name == it || name.endsWith("/$it") }
                            if (!entry.isDirectory && cleanName != null) {
                                val (minW, defW, cap) = cnSpecs.getValue(cleanName)
                                val reader = BufferedReader(InputStreamReader(zis, Charsets.UTF_8), 32768)
                                var inBody = false
                                var added = 0
                                while (true) {
                                    val line = reader.readLine() ?: break
                                    val s = line.trim()
                                    if (s == "...") {
                                        inBody = true
                                        continue
                                    }
                                    if (!inBody || s.isEmpty() || s.startsWith("#")) continue
                                    val t1 = s.indexOf('\t')
                                    if (t1 <= 0) continue
                                    val t2 = s.indexOf('\t', t1 + 1)
                                    val w = s.substring(0, t1).trim()
                                    val pyRaw = (if (t2 > t1) s.substring(t1 + 1, t2) else s.substring(t1 + 1)).trim()
                                    var wt = defW
                                    if (t2 > t1) {
                                        val wStr = s.substring(t2 + 1).trim().trimEnd('%')
                                        wt = wStr.toDoubleOrNull()?.toInt() ?: defW
                                    }
                                    if (w.length in 1..8 && wt >= minW) {
                                        val pyParts = pyRaw.lowercase().split(' ').filter { part ->
                                            part.isNotEmpty() && part.all { it in 'a'..'z' }
                                        }
                                        if (pyParts.isNotEmpty()) {
                                            val k = w to pyParts.joinToString("'")
                                            val prev = cnMap[k] ?: -1
                                            if (wt > prev) cnMap[k] = wt
                                            added++
                                            if (added >= cap) break
                                        }
                                    }
                                }
                            } else if (!entry.isDirectory && (name.endsWith("en_dicts/en.dict.yaml") || name.endsWith("en_dicts/en_ext.dict.yaml"))) {
                                val baseW = if (name.endsWith("en_ext.dict.yaml")) 1800 else 1000
                                val reader = BufferedReader(InputStreamReader(zis, Charsets.UTF_8), 32768)
                                var inBody = false
                                var idx = 0
                                while (true) {
                                    val line = reader.readLine() ?: break
                                    val s = line.trim()
                                    if (s == "...") {
                                        inBody = true
                                        continue
                                    }
                                    if (!inBody || s.isEmpty() || s.startsWith("#")) continue
                                    val cols = s.split('\t')
                                    val word = cols[0].trim()
                                    if (word.length !in 2..28) continue
                                    val key = word.lowercase().filter { it.isLetterOrDigit() }
                                    if (key.length < 2) continue
                                    var wt = maxOf(100, baseW + (25000 - minOf(idx, 24000)) / 25)
                                    if (cols.size >= 3) {
                                        wt = cols[2].trim().toDoubleOrNull()?.toInt() ?: wt
                                    }
                                    val prev = enMap[key]
                                    if (prev == null || wt > prev.second) {
                                        enMap[key] = word to wt
                                    }
                                    idx++
                                }
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                    }

                    val sortedCn = cnMap.entries
                        .sortedWith(compareByDescending<Map.Entry<Pair<String, String>, Int>> { it.value }.thenBy { it.key.first.length })
                        .take(200_000)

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

                    if (enMap.isNotEmpty()) {
                        val tmpEn = File(dir, "$OVERLAY_EN.tmp")
                        BufferedWriter(OutputStreamWriter(FileOutputStream(tmpEn), Charsets.UTF_8), 32768).use { bw ->
                            for ((k, pair) in enMap.entries.sortedByDescending { it.value.second }.take(28_000)) {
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

                    val summary = "当前词源：已启用本机在线导入的雾凇增强词库（${sortedCn.size} 中文 + ${enMap.size.coerceAtMost(28000)} 英文词条）"
                    File(dir, OVERLAY_META).writeText(summary, Charsets.UTF_8)
                    tmpZip.delete()

                    activeInstance?.get()?.reloadAsync()
                    onComplete(true, "雾凇增强词库导入并热重载完成（共 ${sortedCn.size + enMap.size.coerceAtMost(28000)} 词条）！")
                } catch (e: Throwable) {
                    tmpZip.delete()
                    onComplete(false, "雾凇词库解析失败: ${e.message}")
                }
            }, "CrispType-LexiconImporter").start()
        }

        private fun downloadFileWithRedirects(urlStr: String, dest: File, onMb: (Double) -> Unit) {
            var currentUrl = urlStr
            var redirects = 0
            while (redirects < 6) {
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 45000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "CrispType-Android/1.2.0")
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
            "zhong", "zheng", "zhang", "zhao", "zhan", "zhai", "zhua", "zhuo", "zhui", "zhun", "zhou", "zhei", "zhen",
            "chong", "cheng", "chang", "chao", "chan", "chai", "chua", "chuo", "chui", "chun", "chou", "chen",
            "shong", "sheng", "shang", "shao", "shan", "shai", "shua", "shuo", "shui", "shun", "shou", "shei", "shen",
            "liang", "niang", "jiang", "qiang", "xiang", "guang", "kuang", "huang", "xiong", "qiong", "jiong",
            "zong", "zeng", "zang", "zao", "zan", "zai", "zuo", "zui", "zun", "zou", "zei", "zen",
            "cong", "ceng", "cang", "cao", "can", "cai", "cuo", "cui", "cun", "cou", "cen",
            "song", "seng", "sang", "sao", "san", "sai", "suo", "sui", "sun", "sou", "sen",
            "dong", "deng", "dang", "dao", "dan", "dai", "duo", "dui", "dun", "dou", "dei", "den", "dia", "die", "diu", "diao", "duan",
            "tong", "teng", "tang", "tao", "tan", "tai", "tuo", "tui", "tun", "tou", "tei", "tie", "tiao", "tuan",
            "nong", "neng", "nang", "nao", "nan", "nai", "nuo", "nuan", "nou", "nei", "nen", "nie", "niu", "niao", "nian", "nin", "ning", "nve", "nue",
            "long", "leng", "lang", "lao", "lan", "lai", "luo", "luan", "lou", "lei", "lie", "liu", "liao", "lian", "lin", "ling", "lve", "lue", "lun",
            "gong", "geng", "gang", "gao", "gan", "gai", "gua", "guo", "gui", "gun", "gou", "gei", "gen", "guan",
            "kong", "keng", "kang", "kao", "kan", "kai", "kua", "kuo", "kui", "kun", "kou", "kei", "ken", "kuan",
            "hong", "heng", "hang", "hao", "han", "hai", "hua", "huo", "hui", "hun", "hou", "hei", "hen", "huan",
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

        private val DEFAULT_BIGRAMS = mapOf(
            "轻言" to listOf("输入法", "CrispType", "语音", "双语"),
            "小米" to listOf("14 Pro", "澎湃OS", "手机", "输入法"),
            "我" to listOf("今天", "觉得", "想问一下", "现在", "已经"),
            "我们" to listOf("约在", "目前", "可以", "今天", "一起"),
            "中英" to listOf("双语", "混输", "切换", "词库"),
            "语音" to listOf("转文字", "识别", "输入", "润色"),
            "开源" to listOf("项目", "输入法", "方案", "仓库", "代码")
        )

        private fun charToT9(c: Char): Char = when (c) {
            in 'a'..'c' -> '2'
            in 'd'..'f' -> '3'
            in 'g'..'i' -> '4'
            in 'j'..'l' -> '5'
            in 'm'..'o' -> '6'
            in 'p'..'s' -> '7'
            in 't'..'v' -> '8'
            in 'w'..'z' -> '9'
            else -> '0'
        }
    }

    fun loadAsync(onReady: (() -> Unit)? = null) {
        if (isLoaded) {
            onReady?.invoke()
            return
        }
        ioExecutor.execute {
            try {
                loadLexiconsInternal()
                loadUserLearningInternal()
                isLoaded = true
                onReady?.invoke()
            } catch (_: Throwable) {
                isLoaded = true
            }
        }
    }

    fun reloadAsync(onReady: (() -> Unit)? = null) {
        ioExecutor.execute {
            try {
                loadLexiconsInternal()
                isLoaded = true
                onReady?.invoke()
            } catch (_: Throwable) {
            }
        }
    }

    private fun openCnStream(): InputStream {
        val overlay = File(File(context.filesDir, OVERLAY_DIR), OVERLAY_CN)
        return if (overlay.exists() && overlay.length() > 100_000L) {
            FileInputStream(overlay)
        } else {
            context.assets.open("cn_lexicon.tsv")
        }
    }

    private fun openEnStream(): InputStream {
        val overlay = File(File(context.filesDir, OVERLAY_DIR), OVERLAY_EN)
        return if (overlay.exists() && overlay.length() > 20_000L) {
            FileInputStream(overlay)
        } else {
            context.assets.open("en_lexicon.tsv")
        }
    }

    private fun loadLexiconsInternal() {
        val newExact = HashMap<String, MutableList<WordEntry>>(131072)
        val newJianpin = HashMap<String, MutableList<WordEntry>>(32768)
        val newT9 = HashMap<String, MutableList<WordEntry>>(32768)
        val newEnList = ArrayList<Pair<String, WordEntry>>(26000)
        val newEnBucket = HashMap<String, MutableList<WordEntry>>(4096)

        openCnStream().use { ins ->
            BufferedReader(InputStreamReader(ins, Charsets.UTF_8), 65536).useLines { lines ->
                for (line in lines) {
                    val t1 = line.indexOf('\t')
                    if (t1 <= 0) continue
                    val t2 = line.indexOf('\t', t1 + 1)
                    if (t2 <= t1) continue
                    val pySegmented = line.substring(0, t1)
                    val word = line.substring(t1 + 1, t2)
                    val weight = line.substring(t2 + 1).toIntOrNull() ?: 100

                    val compact = pySegmented.replace("'", "")
                    val entry = WordEntry(word, weight)
                    newExact.getOrPut(compact) { ArrayList(2) }.add(entry)

                    if (word.length in 2..6) {
                        val sb = StringBuilder(6)
                        var startSyl = true
                        for (ch in pySegmented) {
                            if (ch == '\'') {
                                startSyl = true
                            } else if (startSyl) {
                                sb.append(ch)
                                startSyl = false
                            }
                        }
                        if (sb.length >= 2) {
                            val jpKey = sb.toString()
                            val jpList = newJianpin.getOrPut(jpKey) { ArrayList(4) }
                            if (jpList.size < 10) jpList.add(entry)
                        }
                    }

                    if (compact.length in 1..12 && (weight >= 180 || word.length == 1)) {
                        val t9Sb = StringBuilder(compact.length)
                        for (ch in compact) t9Sb.append(charToT9(ch))
                        val t9Key = t9Sb.toString()
                        val t9List = newT9.getOrPut(t9Key) { ArrayList(4) }
                        if (t9List.size < 14) t9List.add(entry)
                    }
                }
            }
        }

        openEnStream().use { ins ->
            BufferedReader(InputStreamReader(ins, Charsets.UTF_8), 32768).useLines { lines ->
                for (line in lines) {
                    val t1 = line.indexOf('\t')
                    if (t1 <= 0) continue
                    val t2 = line.indexOf('\t', t1 + 1)
                    if (t2 <= t1) continue
                    val key = line.substring(0, t1)
                    val word = line.substring(t1 + 1, t2)
                    val weight = line.substring(t2 + 1).toIntOrNull() ?: 500
                    val entry = WordEntry(word, weight)
                    newEnList.add(key to entry)
                    val pfx = key.take(2)
                    newEnBucket.getOrPut(pfx) { ArrayList(16) }.add(entry)
                }
            }
        }

        synchronized(lock) {
            exactPinyinMap = newExact
            jianpinMap = newJianpin
            t9Map = newT9
            enExactOrPrefix = newEnList
            enPrefixBucket = newEnBucket
        }
    }

    fun segmentSyllables(rawLower: String): List<String> {
        val clean = rawLower.replace("'", "")
        val res = ArrayList<String>(12)
        var i = 0
        while (i < clean.length) {
            var matched: String? = null
            for (syl in VALID_SYLLABLES) {
                if (clean.startsWith(syl, i)) {
                    val nextIdx = i + syl.length
                    if (nextIdx == clean.length) {
                        matched = syl
                        break
                    }
                    var nextValid = false
                    for (s2 in VALID_SYLLABLES) {
                        if (clean.startsWith(s2, nextIdx)) {
                            nextValid = true
                            break
                        }
                    }
                    if (nextValid) {
                        matched = syl
                        break
                    }
                }
            }
            if (matched != null) {
                res.add(matched)
                i += matched.length
            } else {
                res.add(clean.substring(i, i + 1))
                i += 1
            }
        }
        return res
    }

    fun queryBilingual(rawInput: String, enableFuzzy: Boolean, limit: Int = 24): List<Candidate> {
        if (rawInput.isBlank()) return emptyList()
        val exactMap: HashMap<String, MutableList<WordEntry>>
        val jpMap: HashMap<String, MutableList<WordEntry>>
        val enBkt: HashMap<String, MutableList<WordEntry>>
        synchronized(lock) {
            exactMap = exactPinyinMap
            jpMap = jianpinMap
            enBkt = enPrefixBucket
        }

        val lower = rawInput.lowercase().replace("'", "")
        val seen = LinkedHashMap<String, Candidate>(limit * 2)

        fun putCandidate(c: Candidate) {
            val boost = (userBoost[c.text] ?: 0) * 8000
            val boosted = c.copy(score = c.score + boost)
            val prev = seen[boosted.text]
            if (prev == null || boosted.score > prev.score) {
                seen[boosted.text] = boosted
            }
        }

        val hasUpper = rawInput.any { it.isUpperCase() }
        if (hasUpper) {
            putCandidate(Candidate(rawInput, rawInput.length, 950_000, isEnglish = true))
        }

        exactMap[lower]?.let { list ->
            for ((idx, e) in list.take(12).withIndex()) {
                putCandidate(Candidate(e.word, rawInput.length, 700_000 + e.weight - idx * 10))
            }
        }

        val syls = segmentSyllables(lower)
        if (syls.size >= 2) {
            val composed = composeMixedSentence(lower, exactMap, enBkt)
            if (composed != null && composed.length >= 2 && !exactMap.containsKey(lower)) {
                putCandidate(Candidate(composed, rawInput.length, 680_000))
            }
        }

        jpMap[lower]?.let { list ->
            for ((idx, e) in list.take(8).withIndex()) {
                putCandidate(Candidate(e.word, rawInput.length, 520_000 + e.weight - idx * 20, comment = "简拼"))
            }
        }

        if (lower.length >= 2) {
            val bucket = enBkt[lower.take(2)]
            if (bucket != null) {
                var enAdded = 0
                for (e in bucket) {
                    val norm = e.word.lowercase().filter { it.isLetterOrDigit() }
                    if (norm == lower) {
                        val base = if (hasUpper) 900_000 else 640_000
                        putCandidate(Candidate(e.word, rawInput.length, base + e.weight, isEnglish = true))
                        enAdded++
                    } else if (norm.startsWith(lower) && enAdded < 6) {
                        val base = if (hasUpper) 820_000 else 440_000
                        putCandidate(Candidate(e.word, rawInput.length, base + e.weight / 2, isEnglish = true))
                        enAdded++
                    }
                }
            }
        }

        if (enableFuzzy && lower.length in 2..14) {
            for (variant in generateFuzzyVariants(lower)) {
                exactMap[variant]?.take(4)?.forEach { e ->
                    putCandidate(Candidate(e.word, rawInput.length, 320_000 + (e.weight * 45) / 100, comment = "模糊"))
                }
            }
        }

        var prefixLen = minOf(lower.length - 1, 12)
        while (prefixLen >= 1) {
            val sub = lower.substring(0, prefixLen)
            val matches = exactMap[sub]
            if (matches != null) {
                val takeCount = if (prefixLen >= 4) 4 else 6
                for ((idx, e) in matches.take(takeCount).withIndex()) {
                    putCandidate(
                        Candidate(
                            text = e.word,
                            consumedLen = prefixLen,
                            score = 150_000 + prefixLen * 15_000 + minOf(e.weight, 12_000) - idx * 50
                        )
                    )
                }
            }
            prefixLen--
        }

        if (!seen.containsKey(rawInput)) {
            seen[rawInput] = Candidate(rawInput, rawInput.length, 50_000, isEnglish = true)
        }

        return seen.values.sortedByDescending { it.score }.take(limit)
    }

    fun queryT9(digits: String, limit: Int = 20): List<Candidate> {
        if (digits.isBlank()) return emptyList()
        val localT9: HashMap<String, MutableList<WordEntry>>
        synchronized(lock) { localT9 = t9Map }
        val seen = LinkedHashMap<String, Candidate>(limit * 2)
        localT9[digits]?.forEachIndexed { idx, e ->
            seen[e.word] = Candidate(e.word, digits.length, 700_000 + e.weight - idx * 20)
        }
        var plen = minOf(digits.length - 1, 10)
        while (plen >= 1 && seen.size < limit) {
            val sub = digits.substring(0, plen)
            localT9[sub]?.take(5)?.forEachIndexed { idx, e ->
                if (!seen.containsKey(e.word)) {
                    seen[e.word] = Candidate(e.word, plen, 200_000 + plen * 12_000 + minOf(e.weight, 9000) - idx * 40)
                }
            }
            plen--
        }
        return seen.values.sortedByDescending { it.score }.take(limit)
    }

    private fun composeMixedSentence(
        lower: String,
        exactMap: HashMap<String, MutableList<WordEntry>>,
        enBkt: HashMap<String, MutableList<WordEntry>>
    ): String? {
        val sb = StringBuilder()
        var pos = 0
        var steps = 0
        while (pos < lower.length && steps < 20) {
            steps++
            var matchedWord: String? = null
            var matchedLen = 0

            val maxTry = minOf(lower.length - pos, 16)
            for (len in maxTry downTo 2) {
                val slice = lower.substring(pos, pos + len)
                val cnHit = exactMap[slice]?.firstOrNull()
                if (cnHit != null && (len >= 4 || cnHit.weight >= 150)) {
                    matchedWord = cnHit.word
                    matchedLen = len
                    break
                }
                if (len >= 3) {
                    val bucket = enBkt[slice.take(2)]
                    val enHit = bucket?.firstOrNull {
                        it.weight >= 90000 && it.word.lowercase() == slice
                    }
                    if (enHit != null) {
                        matchedWord = enHit.word
                        matchedLen = len
                        break
                    }
                }
            }
            if (matchedWord != null) {
                sb.append(matchedWord)
                pos += matchedLen
            } else {
                val syl = VALID_SYLLABLES.firstOrNull { lower.startsWith(it, pos) }
                if (syl != null) {
                    val ch = exactMap[syl]?.firstOrNull()?.word
                    if (ch != null) {
                        sb.append(ch)
                        pos += syl.length
                        continue
                    }
                }
                return null
            }
        }
        return if (sb.isNotEmpty()) sb.toString() else null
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

    fun predictNextWords(lastWord: String): List<String> {
        val result = ArrayList<String>(8)
        userBigram[lastWord]?.let { result.addAll(it.take(5)) }
        DEFAULT_BIGRAMS[lastWord]?.forEach { if (!result.contains(it)) result.add(it) }
        return result.take(8)
    }

    fun recordSelection(prevCommitted: String?, selectedWord: String) {
        if (selectedWord.isBlank() || selectedWord.length > 16) return
        userBoost[selectedWord] = (userBoost[selectedWord] ?: 0) + 1
        if (!prevCommitted.isNullOrBlank() && prevCommitted.length <= 8) {
            val list = userBigram.getOrPut(prevCommitted) { ArrayList(6) }
            synchronized(list) {
                list.remove(selectedWord)
                list.add(0, selectedWord)
                while (list.size > 6) list.removeAt(list.lastIndex)
            }
        }
        saveUserLearningAsync()
    }

    private fun userLearningFile(): File = File(context.filesDir, "user_learning.tsv")

    private fun loadUserLearningInternal() {
        val f = userLearningFile()
        if (!f.exists()) return
        f.forEachLine(Charsets.UTF_8) { line ->
            val parts = line.split('\t')
            if (parts.size == 3 && parts[0] == "U") {
                userBoost[parts[1]] = parts[2].toIntOrNull() ?: 1
            } else if (parts.size == 3 && parts[0] == "B") {
                userBigram[parts[1]] = parts[2].split('|').filter { it.isNotBlank() }.toMutableList()
            }
        }
    }

    private fun saveUserLearningAsync() {
        ioExecutor.execute {
            try {
                val sb = StringBuilder()
                for ((w, cnt) in userBoost.entries.take(1000)) {
                    sb.append("U\t").append(w).append('\t').append(cnt).append('\n')
                }
                for ((k, list) in userBigram.entries.take(500)) {
                    synchronized(list) {
                        sb.append("B\t").append(k).append('\t').append(list.joinToString("|")).append('\n')
                    }
                }
                userLearningFile().writeText(sb.toString(), Charsets.UTF_8)
            } catch (_: Throwable) {
            }
        }
    }
}
