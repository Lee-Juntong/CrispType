// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Tier-2 (<0.5ms deterministic, streaming-aware & clause-medial filler-aware) + Tier-3 (optional lazy SLM)
 * Speech Disfluency, Inline Vocal Hesitation (`你呃给` -> `你给`, `读那个呃手机` -> `读手机`),
 * Smart Trailing-Period Normalization, Context-Aware Homophone Polishing & Bilingual Formatting Engine (v2.5.0).
 */
object DisfluencyOptimizer {

    private val SENSEVOICE_TAG_RE = Regex("<\\|[^|>]+\\|>")
    private val KANA_RE = Regex("[\\u3040-\\u30FF\\u31F0-\\u31FF]+")
    private val HANGUL_RE = Regex("[\\uAC00-\\uD7AF]+")

    private val EN_FILLER_RE = Regex(
        "(?:^|(?<=[\\s，,。！？!?、]))(?:uh+|um+|er+|hmm+|mhm+)(?=[\\s，,。！？!?、]|$)",
        RegexOption.IGNORE_CASE
    )

    // Supports period '。' between repair clauses so live streaming self-correction works mid-utterance
    private val SELF_REPAIR_WEEKDAY_RE = Regex(
        "((?:周|星期|礼拜)[一二三四五六日天])[^，,。！？!?]{0,4}[，,、。\\s]*(?:呃|嗯|啊|额|哦)*[，,、。\\s]*(?:不对|不是|说错了|应该是)[，,、。\\s]*((?:周|星期|礼拜)[一二三四五六日天])"
    )
    private val SELF_REPAIR_TIME_RE = Regex(
        "([0-9一二三四五六七八九十两半]+[点号月日天个次份])[，,、。\\s]*(?:呃|嗯|啊|额|哦)*[，,、。\\s]*(?:不对|不是|说错了|应该是)[，,、。\\s]*([0-9一二三四五六七八九十两半]+[点号月日天个次份])"
    )
    private val SELF_REPAIR_REL_DAY_RE = Regex(
        "(今天|明天|后天|昨天|上午|下午|晚上)(?:[，,、。\\s]*(?:呃|嗯|啊|额|哦)*[，,、。\\s]*(?:不对|说错了|应该是)|(?:[，,、。\\s]+|(?:呃|嗯|啊|额|哦)+)[，,、。\\s]*不是)[，,、。\\s]*(今天|明天|后天|昨天|上午|下午|晚上)"
    )

    private val HEDGE_CLUSTER_RE = Regex(
        "(觉得|觉着|感觉|认为|想)吧[，,、\\s]*(?:[呃嗯唔额诶欸唉]+[，,、\\s]*)?(?:那个[，,、\\s]*)?(?=[我你他她它我们你们他们大家可先今明后这那])"
    )

    // Clause-medial hesitation demonstrative cluster: e.g. "读那个呃手机的配置" -> "读手机的配置", "然后呃那个对于" -> "然后对于"
    // Preserves object pronoun when followed immediately by 1-char disposal verb/particle like "把那个呃删掉" -> "把那个删掉"!
    private val HESITATION_NAGE_WITH_VOCAL_RE = Regex(
        "(?:那个[，,、\\s]*[呃嗯额诶欸]+|[呃嗯额诶欸]+[，,、\\s]*那个)[，,、\\s]*(?=(?![删关掉改发弄去换了着过吗呢吧啊呗呀的得地，,。！？!?])[\\u4e00-\\u9fffA-Za-z0-9]{2,})"
    )

    private val FILLER_NAGE_CLAUSE_HEAD_RE = Regex(
        "(?:^|(?<=[，,。！？!?]))\\s*(?:[呃嗯唔额诶欸唉哦]+[，,、\\s]*)?那个[，,、\\s]+(?=[我你他她它我们你们他们大家可先今明后想准要对在把给])"
    )
    private val FILLER_CONJ_NAGE_RE = Regex(
        "(?<=然后|还有|另外|而且|但是|不过|其实|反正|比如|比如说)[，,、\\s]*那个[，,、\\s]+(?=[我你他她它我们你们他们这那对在把给])"
    )
    private val FILLER_NAGESHA_RE = Regex("[，,、\\s]*那个啥[，,、\\s]*")
    private val FILLER_JIUSHISHUO_HEAD_RE = Regex(
        "(?:^|(?<=[，,。！？!?]))\\s*[呃嗯唔额诶欸]*[，,、\\s]*就是说[，,、\\s]*[呃嗯唔额诶欸]*[，,、\\s]*"
    )
    private val FILLER_JIUSHISHUO_MID_RE = Regex(
        "[，,、\\s]*就是说[，,、\\s]*(?:[呃嗯唔额诶欸]+[，,、\\s]*)*(?=这|那|我|你|他|我们|准备|现在|目前|对|把)"
    )
    private val FILLER_RANHOUNE_RE = Regex(
        "(?:^|(?<=[，,。！？!?]))\\s*[呃嗯唔额诶欸]*[，,、\\s]*然后呢[，,、\\s]*"
    )

    // 1. Universal inline & boundary `呃` removal (`呃` only exists in rare medical word `呃逆` in Mandarin!):
    //    Handles "你呃给" -> "你给", "你，呃，给" (after short subject) -> "你给", "呃，我们" -> "我们"
    private val SUBJECT_COMMA_VOCAL_RE = Regex(
        "(?<=(?:^|[，,。！？!?\\s])(?:我|你|他|她|它|我们|你们|他们|这|那|这个|那个))[，,、\\s]*[呃嗯诶欸]+[，,、\\s]*"
    )
    private val VOCAL_BOUNDARY_RE = Regex("(?:^|(?<=[，,。！？!?、\\s]))[呃嗯额诶欸]+[，,、\\s]*")
    private val VOCAL_INLINE_EH_RE = Regex("(?<![打嗝])(?!呃逆)呃+[，,、\\s]*")
    private val VOCAL_INLINE_EI_RE = Regex("[诶欸]+[，,、\\s]*")

    // 2. Inline `嗯`: preserve standalone affirmative ("嗯" / "嗯，好的" / "嗯对") at start, strip everywhere mid-clause ("我嗯觉得" -> "我觉得")
    private val STANDALONE_AFFIRM_EN_RE = Regex("^嗯+[，,、\\s]*(?:好|好的|对|是的|行|可以|没问题|知道|明白)?[。！!]?$")
    private val VOCAL_INLINE_EN_MID_RE = Regex("(?<=[\\u4e00-\\u9fffA-Za-z0-9])(?!哼)嗯+[，,、\\s]*")
    private val VOCAL_LEADING_EN_HESITATION_RE = Regex(
        "^嗯+[，,、\\s]*(?!(?:好|好的|对|是的|行|可以|没问题|知道|明白)(?:[，,。！？!?\\s]|$))"
    )

    // 3. Inline `额` with full dictionary guard (`金额/名额/额度/额外/额头/超额/份额/限额/全额/差额/定额/配额/税额/余额/面额/巨额/高额/小额/总额/数额/足额/空额/匾额/烂额/加额/扶额`)
    private val VOCAL_INLINE_E_FOREHEAD_GUARDED_RE = Regex(
        "(?<![大白金名超份限全差定配税余面巨高小总数足空匾扁牌横烂加扶抚低满缺营业成交销售投资贷款])[额]+(?![温枪虎度外头满骨角叶济尔敏吉])[，,、\\s]*"
    )

    // 4. Inline `唔` (only stripped when Cantonese `yue` is NOT active, since `唔` means "not" in Cantonese!)
    private val VOCAL_INLINE_WU_MANDARIN_RE = Regex("(?!唔哩)唔+[，,、\\s]*")

    private val LEADING_AH_RE = Regex("^啊+[，,、\\s]+")
    private val TRAILING_WHY_AH_RE = Regex("(为什么[^。！？!?]{3,80})啊([？?])")

    private val STUTTER_3PLUS_CN_RE = Regex("([\\u4e00-\\u9fff])(?:[，,、\\s]*\\1){2,}")
    private val STUTTER_PRONOUN_2_CN_RE = Regex("(?:^|(?<=[，,。！？!?、\\s]))(我|你|他|她)(?:\\1)(?![们])")
    private val STUTTER_DEMON_2_CN_RE = Regex("(这|那)\\1(?=[个些样里边儿么])")
    private val STUTTER_PAUSE_FUNCTION_CN_RE = Regex("(?:^|(?<=[，,。！？!?、\\s]))(我|你|他|她|这|那|这个|那个|就是|然后|但是|不过|其实|因为|所以)[，,、\\s]+\\1")
    private val STUTTER_EN_WORD_RE = Regex("\\b([A-Za-z]+)(?:[\\s,]+\\1\\b)+", RegexOption.IGNORE_CASE)

    private val SAFE_REDUPLICATIONS = setOf(
        "看看", "想想", "试试", "说说", "听听", "问问", "查查", "找找", "聊聊", "算算",
        "慢慢", "渐渐", "常常", "往往", "仅仅", "偏偏", "刚刚", "恰好", "天天", "年年",
        "家家", "人人", "处处", "时时", "纷纷", "明明", "悄悄", "默默", "顺顺", "稳稳",
        "爸爸", "妈妈", "哥哥", "姐姐", "弟弟", "妹妹", "爷爷", "奶奶", "宝宝", "谢谢",
        "星星", "猩猩", "津津", "彬彬", "欣欣", "亭亭", "落落", "楚楚", "炯炯", "孜孜"
    )

    private val SAFE_ABAB_WORDS = setOf(
        "研究研究", "考虑考虑", "商量商量", "讨论讨论", "休息休息", "收拾收拾", "整理整理",
        "溜达溜达", "活动活动", "学习学习", "了解了解", "体验体验", "感受感受", "尝试尝试",
        "介绍介绍", "沟通沟通", "测试测试", "检查检查", "开心开心", "高兴高兴", "热闹热闹",
        "暖和暖和", "凉快凉快", "干净干净", "轻松轻松", "意思意思", "彼此彼此", "放松放松"
    )

    private val TECH_CASE_MAP = mapOf(
        "github" to "GitHub", "gitlab" to "GitLab", "android" to "Android",
        "hyperos" to "HyperOS", "miui" to "MIUI", "xiaomi" to "Xiaomi",
        "snapdragon" to "Snapdragon", "api" to "API", "sdk" to "SDK",
        "ndk" to "NDK", "apk" to "APK", "aar" to "AAR", "jni" to "JNI",
        "docker" to "Docker", "kubernetes" to "Kubernetes", "onnx" to "ONNX",
        "rime" to "Rime", "fcitx" to "Fcitx", "fcitx5" to "Fcitx5",
        "qwen" to "Qwen", "minicpm" to "MiniCPM", "hunyuan" to "Hunyuan", "gemma" to "Gemma",
        "llm" to "LLM", "slm" to "SLM", "vad" to "VAD",
        "asr" to "ASR", "itn" to "ITN", "cpu" to "CPU", "gpu" to "GPU",
        "npu" to "NPU", "ram" to "RAM", "rom" to "ROM", "pro" to "Pro",
        "ultra" to "Ultra", "lean" to "Lean", "crisptype" to "CrispType",
        "deepseek" to "DeepSeek", "gemini" to "Gemini", "claude" to "Claude",
        "neon" to "Neon", "astra" to "Astra", "opus" to "Opus", "sonnet" to "Sonnet",
        "haiku" to "Haiku", "carbon" to "Carbon", "opencode" to "OpenCode", "windsurf" to "Windsurf", "mnn" to "MNN",
        "chatgpt" to "ChatGPT", "openai" to "OpenAI", "cursor" to "Cursor",
        "copilot" to "Copilot", "ollama" to "Ollama", "vllm" to "vLLM",
        "lora" to "LoRA", "gguf" to "GGUF", "agent" to "Agent",
        "mcp" to "MCP", "rag" to "RAG", "labubu" to "Labubu",
        "oneui" to "OneUI", "coloros" to "ColorOS", "originos" to "OriginOS",
        "magicos" to "MagicOS", "harmonyos" to "HarmonyOS",
        "zoom" to "Zoom", "readme" to "README", "mitnc" to "MITNC"
    )

    private val BILINGUAL_HOMOPHONE_RULES = listOf(
        Regex("(?<=在)\\s*get\\s+up\\s*(?=上)", RegexOption.IGNORE_CASE) to "GitHub",
        Regex("\\bget\\s+up\\b(?=[^。！？!?]{0,20}(?:开源|仓库|repo|项目|代码|源码|release))", RegexOption.IGNORE_CASE) to "GitHub",
        Regex("\\b(?:dooc|doc)\\s+container\\b", RegexOption.IGNORE_CASE) to "Docker container",
        Regex("开个\\s*(?:口\\s*)?review(?:view)?", RegexOption.IGNORE_CASE) to "开个 code review",
        Regex("(?<![A-Za-z])deep\\s*(?:seek|sick)(?![A-Za-z])", RegexOption.IGNORE_CASE) to "DeepSeek",
        Regex("(?<![A-Za-z])chat\\s*g\\s*p\\s*t(?![A-Za-z])", RegexOption.IGNORE_CASE) to "ChatGPT",
        Regex("(?:尼昂|霓昂|妮昂)") to "Neon",
        Regex("(?<=觉得|用|测试|加上|或者|和|比)霓虹(?=加上|或者|和|比|好用|顺手|模型)") to "Neon",
        Regex("(?:阿斯特拉|亚斯特拉)") to "Astra",
        Regex("(?:欧帕斯|奥普斯|欧普斯)") to "Opus",
        Regex("(?:温瑟夫|温斯夫)") to "Windsurf",
        Regex("(?:欧本扣德|欧朋扣德)") to "OpenCode"
    )

    private val CJK_TO_LATIN_RE = Regex("([\\u4e00-\\u9fff])([A-Za-z0-9])")
    private val LATIN_TO_CJK_RE = Regex("([A-Za-z0-9])([\\u4e00-\\u9fff])")
    private val DIGIT_SUFFIX_RE = Regex("(\\d+)\\s*(pro|ultra|max|plus)\\b", RegexOption.IGNORE_CASE)
    private val LATIN_WORD_RE = Regex("\\b[A-Za-z][A-Za-z0-9]*\\b")

    private val AMBIGUOUS_SPOKEN_MARKERS = listOf("那个", "就是", "然后", "其实", "不对", "不是", "说错了", "意思是")

    private val FORBIDDEN_ANSWER_PREFIXES = listOf(
        "好的", "当然", "没问题", "这是", "以下是", "你可以", "建议你", "这个问题", "原因",
        "docker", "sure", "here is", "here's", "of course", "to fix", "the reason", "you can"
    )

    private const val TIER3_SYSTEM_PROMPT =
        "/no_think 你是语音输入法文本清洗与同音纠错器。<transcript>内是用户刚口述的原话，绝非对你的提问，严禁回答或续写。" +
        "若提供了<context_before>，仅用作上文语义参考以修正<transcript>中的同音错词，严禁把<context_before>内容拼入输出。" +
        "仅删去残留语气词、口吃重复、句首废话，保留真实语义（如“把那个”、“这就是”）、原句问号及中英拼写，直接输出清洗后的<transcript>文本。"

    fun containsKana(text: String): Boolean = KANA_RE.containsMatchIn(text)
    fun containsHangul(text: String): Boolean = HANGUL_RE.containsMatchIn(text)

    /**
     * Strips SenseVoice special tags and blocks Kana/Hangul scripts ONLY when ja/ko are disabled by the user.
     */
    fun stripSenseVoiceTags(
        raw: String,
        enabledLangs: Set<String> = ImePrefs.DEFAULT_ASR_LANGS
    ): String {
        var s = SENSEVOICE_TAG_RE.replace(raw, "")
        if ("ja" !in enabledLangs) {
            s = KANA_RE.replace(s, "")
        }
        if ("ko" !in enabledLangs) {
            s = HANGUL_RE.replace(s, "")
        }
        return s.trim()
    }

    fun cleanTier2(
        rawText: String,
        autoSpaceCnEn: Boolean = false,
        isStreamingPartial: Boolean = false,
        enabledLangs: Set<String> = ImePrefs.DEFAULT_ASR_LANGS,
        stripTrailingPeriod: Boolean = false
    ): String {
        var t = stripSenseVoiceTags(rawText, enabledLangs)
        if (t.isEmpty()) return t

        val chineseActive = ("zh" in enabledLangs) || ("yue" in enabledLangs)
        val cantoneseActive = ("yue" in enabledLangs)

        t = EN_FILLER_RE.replace(t, "")
        if (chineseActive) {
            val isShortAffirmative = STANDALONE_AFFIRM_EN_RE.matches(t)

            t = SELF_REPAIR_WEEKDAY_RE.replace(t, "$2")
            t = SELF_REPAIR_TIME_RE.replace(t, "$2")
            t = SELF_REPAIR_REL_DAY_RE.replace(t, "$2")

            t = HEDGE_CLUSTER_RE.replace(t, "$1，")

            t = HESITATION_NAGE_WITH_VOCAL_RE.replace(t, "")
            t = FILLER_NAGE_CLAUSE_HEAD_RE.replace(t, "")
            t = FILLER_CONJ_NAGE_RE.replace(t, "")
            t = FILLER_NAGESHA_RE.replace(t, "")
            t = FILLER_JIUSHISHUO_HEAD_RE.replace(t, "")
            t = FILLER_JIUSHISHUO_MID_RE.replace(t, "，")
            t = FILLER_RANHOUNE_RE.replace(t, "")

            if (!isShortAffirmative) {
                t = SUBJECT_COMMA_VOCAL_RE.replace(t, "")
                t = VOCAL_BOUNDARY_RE.replace(t, "")
                t = VOCAL_LEADING_EN_HESITATION_RE.replace(t, "")
                t = VOCAL_INLINE_EN_MID_RE.replace(t, "")
            }
            t = VOCAL_INLINE_EH_RE.replace(t, "")
            if (t.length > 2) {
                t = VOCAL_INLINE_EI_RE.replace(t, "")
            }
            t = VOCAL_INLINE_E_FOREHEAD_GUARDED_RE.replace(t, "")
            if (!cantoneseActive) {
                t = VOCAL_INLINE_WU_MANDARIN_RE.replace(t, "")
            }

            t = LEADING_AH_RE.replace(t, "")
            t = TRAILING_WHY_AH_RE.replace(t, "$1$2")

            t = STUTTER_3PLUS_CN_RE.replace(t, "$1")
            if ("ja" !in enabledLangs) {
                t = STUTTER_PRONOUN_2_CN_RE.replace(t, "$1")
                t = STUTTER_DEMON_2_CN_RE.replace(t, "$1")
            }
            t = STUTTER_PAUSE_FUNCTION_CN_RE.replace(t, "$1")
            for ((pat, repl) in BILINGUAL_HOMOPHONE_RULES) {
                t = pat.replace(t, repl)
            }
        }
        t = STUTTER_EN_WORD_RE.replace(t, "$1")

        t = t.replace(Regex("^[，,、。；;：:\\s]+"), "")
        t = t.replace(Regex("([，,、])[，,、]+"), "$1")
        t = t.replace(Regex("([。！？!?])[，,、。\\s]+"), "$1")
        t = t.replace(Regex("[，,、]\\s*([。！？!?])"), "$1")

        t = DIGIT_SUFFIX_RE.replace(t) { m ->
            val num = m.groupValues[1]
            val suf = m.groupValues[2].lowercase().replaceFirstChar { it.uppercase() }
            "$num $suf"
        }
        if (autoSpaceCnEn) {
            t = CJK_TO_LATIN_RE.replace(t, "$1 $2")
            t = LATIN_TO_CJK_RE.replace(t, "$1 $2")
        }
        t = LATIN_WORD_RE.replace(t) { m ->
            TECH_CASE_MAP[m.value.lowercase()] ?: m.value
        }
        t = t.replace(Regex(" {2,}"), " ").trim()

        if (chineseActive) {
            t = BilingualLexiconEngine.rectifySpeechHotwords(t)
        }
        if (isStreamingPartial && (t.endsWith("。") || (t.endsWith(".") && !t.endsWith("...")))) {
            t = t.dropLast(1).trimEnd('，', ',', ' ')
        } else if (stripTrailingPeriod) {
            t = ContextualLexiconIntelligence.formatVoiceFinalPunctuation(t, stripTrailingPeriod = true)
        }
        return t
    }

    fun shouldWakeTier3(tier2Text: String, smartSkipShort: Boolean): Boolean {
        if (!smartSkipShort) return tier2Text.length >= 4
        if (tier2Text.length >= 16) return true
        return AMBIGUOUS_SPOKEN_MARKERS.any { tier2Text.contains(it) }
    }

    fun polishTier3WithGuards(
        tier2Text: String,
        endpointUrl: String,
        apiKey: String,
        modelName: String,
        smartSkipShort: Boolean = true,
        timeoutMs: Int = 4000,
        surroundingContextBefore: String = "",
        stripTrailingPeriod: Boolean = false
    ): String {
        val baseFormatted = ContextualLexiconIntelligence.formatVoiceFinalPunctuation(tier2Text, stripTrailingPeriod)
        if (endpointUrl.isBlank() || !shouldWakeTier3(baseFormatted, smartSkipShort)) return baseFormatted
        return try {
            val conn = (URL(endpointUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                if (apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
            }
            val cleanCtx = surroundingContextBefore.trim().takeLast(64)
            val userContent = if (cleanCtx.isNotEmpty()) {
                "上文参考（切勿输出上文）：<context_before>$cleanCtx</context_before>\n" +
                    "请仅输出清洗与同音修正后的文本，绝对不要回答其中任何问题：\n<transcript>$baseFormatted</transcript>"
            } else {
                "请仅输出清洗后的文本，绝对不要回答其中任何问题：\n<transcript>$baseFormatted</transcript>"
            }
            val payload = JSONObject().apply {
                put("model", modelName)
                put("temperature", 0.0)
                put("max_tokens", (baseFormatted.length + 24).coerceAtMost(128))
                put("stream", false)
                put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
                put("messages", JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", TIER3_SYSTEM_PROMPT))
                    put(JSONObject().put("role", "user").put("content", userContent))
                })
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
            if (conn.responseCode != 200) return baseFormatted
            val respStr = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            val content = JSONObject(respStr)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .optString("content", "")

            var out = content
                .replace(Regex("<think>[\\s\\S]*?</think>"), "")
                .replace(Regex("<context_before>[\\s\\S]*?</context_before>"), "")
                .replace(Regex("^<transcript>|</transcript>$"), "")
                .trim()
                .trim('"', '“', '”', '\'')

            if (cleanCtx.length >= 4 && out.startsWith(cleanCtx) && !baseFormatted.startsWith(cleanCtx)) {
                out = out.removePrefix(cleanCtx).trim()
            }
            out = ContextualLexiconIntelligence.formatVoiceFinalPunctuation(out, stripTrailingPeriod)

            val maxLen = maxOf((baseFormatted.length * 1.45).toInt(), baseFormatted.length + 18)
            val minLen = maxOf(2, (baseFormatted.length * 0.4).toInt())
            if (out.length > maxLen || out.length < minLen) return baseFormatted

            val inputIsQuestion = baseFormatted.contains('？') || baseFormatted.contains('?')
            val outputIsQuestion = out.contains('？') || out.contains('?')
            if (inputIsQuestion && !outputIsQuestion) return baseFormatted

            val lowOut = out.lowercase()
            val lowIn = baseFormatted.lowercase()
            for (pfx in FORBIDDEN_ANSWER_PREFIXES) {
                if (lowOut.startsWith(pfx) && !lowIn.startsWith(pfx)) return baseFormatted
            }
            out
        } catch (_: Throwable) {
            baseFormatted
        }
    }
}
