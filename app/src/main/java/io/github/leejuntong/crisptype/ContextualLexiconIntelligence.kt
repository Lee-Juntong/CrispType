// SPDX-License-Identifier: MITNC-1.1
// Copyright (c) 2026 Lee Juntong. All rights reserved. Non-commercial use only under MITNC-1.1.

package io.github.leejuntong.crisptype

import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * On-device surrounding-context semantic prediction, domain homophone disambiguation,
 * colloquial composition scoring, voice trailing-punctuation normalization, and 2026 local SLM presets.
 *
 * Runs 100% locally in-memory (<0.25 ms synchronous path) and strictly skips password
 * and incognito/no-personalized-learning input fields.
 */
object ContextualLexiconIntelligence {

    enum class SemanticDomain {
        GENERAL,
        TECH_AI,
        MATH_ACADEMIC,
        WORK_DOC,
        FINANCE_LEGAL,
        DAILY_CHAT,
        LIFE_SHOPPING
    }

    data class LocalSlmPreset(
        val modelId: String,
        val shortLabel: String,
        val displayTitle: String,
        val ggufHint: String,
        val ramBudget: String,
        val bestFor: String
    )

    val SLM_PRESETS_2026: List<LocalSlmPreset> = listOf(
        LocalSlmPreset(
            modelId = "minicpm5-1b",
            shortLabel = "MiniCPM5-1B",
            displayTitle = "MiniCPM5-1B (推荐 · 端侧均衡首选)",
            ggufHint = "MiniCPM5-1B-Instruct-Q4_K_M.gguf",
            ramBudget = "~720 MB",
            bestFor = "中文日常口语纠错、同音词上下文消歧与低延迟语音润色"
        ),
        LocalSlmPreset(
            modelId = "qwen3.5-2b",
            shortLabel = "Qwen3.5-2B",
            displayTitle = "Qwen3.5-2B (高准度 · 12GB+ 旗舰机型)",
            ggufHint = "Qwen3.5-2B-Instruct-Q4_K_M.gguf",
            ramBudget = "~1.35 GB",
            bestFor = "长句上下文语义理解、中英混输与专业术语消歧"
        ),
        LocalSlmPreset(
            modelId = "qwen3.5-0.8b",
            shortLabel = "Qwen3.5-0.8B",
            displayTitle = "Qwen3.5-0.8B (轻量极速 · 8GB 内存友好)",
            ggufHint = "Qwen3.5-0.8B-Instruct-Q4_K_M.gguf",
            ramBudget = "~560 MB",
            bestFor = "超低内存占用下的基础口癖清理与快速短句修正"
        ),
        LocalSlmPreset(
            modelId = "hunyuan-1.8b",
            shortLabel = "Hunyuan-1.8B",
            displayTitle = "Hunyuan-1.8B (中文书面/办公自然度)",
            ggufHint = "Hunyuan-1.8B-Instruct-Q4_K_M.gguf",
            ramBudget = "~1.20 GB",
            bestFor = "中文现代口语转书面表达、消息与文档语句顺滑整理"
        ),
        LocalSlmPreset(
            modelId = "gemma-4-e2b",
            shortLabel = "Gemma-4-E2B",
            displayTitle = "Gemma-4-E2B (多语种与代码/学术混输)",
            ggufHint = "gemma-4-E2B-it-Q4_K_M.gguf",
            ramBudget = "~1.45 GB",
            bestFor = "中英双语、编程代码注释与数学学术写作场景"
        ),
        LocalSlmPreset(
            modelId = "mnn-pocket-0.3b",
            shortLabel = "MNN-0.3B",
            displayTitle = "MNN-Pocket-0.3B (超轻常驻 · 173MB INT4)",
            ggufHint = "MNN-Pocket-0.3B-Instruct-Q4_K_M.gguf",
            ramBudget = "~228 MB",
            bestFor = "中端与旗舰机型常驻后台瞬时同音消歧、零感知口癖清洗"
        )
    )

    fun defaultLoopbackChatEndpoint(): String =
        "http://" + "127.0.0.1:8080/v1/chat/completions"

    fun buildLlamaServerHintCommand(modelId: String): String {
        val preset = SLM_PRESETS_2026.firstOrNull { it.modelId.equals(modelId, ignoreCase = true) }
            ?: SLM_PRESETS_2026.first()
        val hostAddr = "127.0.0.1"
        return "llama-server -m ${preset.ggufHint} --alias ${preset.modelId} --host $hostAddr --port 8080 --ctx-size 1024 -ngl 99 --reasoning-budget 0 -t 4"
    }

    data class EditorContextSnapshot(
        val beforeText: String,
        val afterText: String,
        val leftCjkTail: String,
        val rightCjkHead: String,
        val atSentenceBoundaryLeft: Boolean,
        val isSensitiveOrIncognito: Boolean,
        val inContextTermCounts: Map<String, Int>,
        val domainScores: Map<SemanticDomain, Int>,
        val dominantDomain: SemanticDomain
    ) {
        val hasUsableContext: Boolean
            get() = !isSensitiveOrIncognito &&
                (beforeText.isNotEmpty() || afterText.isNotEmpty() || inContextTermCounts.isNotEmpty())

        companion object {
            val EMPTY = EditorContextSnapshot(
                beforeText = "",
                afterText = "",
                leftCjkTail = "",
                rightCjkHead = "",
                atSentenceBoundaryLeft = true,
                isSensitiveOrIncognito = false,
                inContextTermCounts = emptyMap(),
                domainScores = emptyMap(),
                dominantDomain = SemanticDomain.GENERAL
            )

            val EMPTY_INCOGNITO = EditorContextSnapshot(
                beforeText = "",
                afterText = "",
                leftCjkTail = "",
                rightCjkHead = "",
                atSentenceBoundaryLeft = true,
                isSensitiveOrIncognito = true,
                inContextTermCounts = emptyMap(),
                domainScores = emptyMap(),
                dominantDomain = SemanticDomain.GENERAL
            )
        }
    }

    private data class SessionTermStamp(
        val term: String,
        val packageName: String,
        val timestampMs: Long
    )

    @Volatile
    var lexiconWordValidator: ((String) -> Boolean)? = null

    private val sessionRingLock = Any()
    private val recentSessionTerms = ArrayDeque<SessionTermStamp>(96)
    private const val SESSION_TTL_MS = 6L * 60L * 1000L
    private const val MAX_SESSION_TERMS = 80

    private val asyncSlmExecutor = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(2),
        { r -> Thread(r, "CrispType-SlmContextRerank").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardOldestPolicy()
    )
    private val slmRerankCache = ConcurrentHashMap<String, String>()

    private fun isValidCacheTerm(term: String): Boolean {
        if (term.length !in 2..5 || term in STOP_GRAMS) return false
        if (term in KNOWN_DOMAIN_WORDS || term in HIGH_VALUE_COMPOUNDS) return true
        val validator = lexiconWordValidator
        return validator?.invoke(term) ?: false
    }

    fun clearSessionMemory() {
        synchronized(sessionRingLock) {
            recentSessionTerms.clear()
        }
        slmRerankCache.clear()
    }

    fun recordCommittedContext(
        committedText: String,
        isIncognito: Boolean,
        packageName: String = ""
    ) {
        if (isIncognito || committedText.isBlank()) return
        val now = System.currentTimeMillis()
        val extracted = extractSalientCjkTerms(committedText, maxTerms = 12)
        if (extracted.isEmpty()) return
        synchronized(sessionRingLock) {
            pruneExpiredSessionTermsLocked(now)
            for (term in extracted) {
                recentSessionTerms.removeAll { it.term == term && it.packageName == packageName }
                recentSessionTerms.addLast(SessionTermStamp(term, packageName, now))
                while (recentSessionTerms.size > MAX_SESSION_TERMS) {
                    recentSessionTerms.removeFirst()
                }
            }
        }
    }

    private fun pruneExpiredSessionTermsLocked(now: Long) {
        while (recentSessionTerms.isNotEmpty() && now - recentSessionTerms.first().timestampMs > SESSION_TTL_MS) {
            recentSessionTerms.removeFirst()
        }
    }

    private fun snapshotSessionTerms(packageName: String = ""): Set<String> {
        val now = System.currentTimeMillis()
        synchronized(sessionRingLock) {
            pruneExpiredSessionTermsLocked(now)
            if (recentSessionTerms.isEmpty()) return emptySet()
            val out = HashSet<String>(recentSessionTerms.size)
            for (item in recentSessionTerms) {
                if (item.packageName == packageName) {
                    out.add(item.term)
                }
            }
            return out
        }
    }

    fun isSensitiveEditor(info: EditorInfo?, incognitoPref: Boolean): Boolean {
        if (incognitoPref) return true
        if (info == null) return false
        if ((info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) return true
        val inputType = info.inputType
        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        if (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE) {
            return true
        }
        if (cls == InputType.TYPE_CLASS_TEXT) {
            if (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_URI ||
                variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
            ) {
                return true
            }
        }
        val hintLower = "${info.hintText ?: ""} ${info.privateImeOptions ?: ""}".lowercase()
        if (hintLower.contains("password") || hintLower.contains("passcode") ||
            hintLower.contains("otp") || hintLower.contains("pin") ||
            hintLower.contains("密码") || hintLower.contains("验证码")
        ) {
            return true
        }
        return false
    }

    fun captureEditorContext(
        ic: InputConnection?,
        editorInfo: EditorInfo?,
        incognitoPref: Boolean,
        contextualEnabled: Boolean,
        activePreeditDisplay: String = "",
        activePreeditLen: Int = 0,
        packageName: String = ""
    ): EditorContextSnapshot {
        if (!contextualEnabled) return EditorContextSnapshot.EMPTY
        if (isSensitiveEditor(editorInfo, incognitoPref)) return EditorContextSnapshot.EMPTY_INCOGNITO
        val pkg = packageName.ifEmpty { editorInfo?.packageName.orEmpty() }
        if (ic == null) return buildSnapshotFromStrings("", "", pkg)

        val fetchBeforeLen = 128 + activePreeditLen.coerceIn(0, 64)
        val rawBefore = try {
            ic.getTextBeforeCursor(fetchBeforeLen, 0)?.toString().orEmpty()
        } catch (_: Throwable) {
            ""
        }
        val rawAfter = try {
            ic.getTextAfterCursor(36, 0)?.toString().orEmpty()
        } catch (_: Throwable) {
            ""
        }

        val cleanBefore = stripTrailingPreedit(rawBefore, activePreeditDisplay, activePreeditLen)
            .takeLast(120)
        val cleanAfter = rawAfter.take(36)
        return buildSnapshotFromStrings(cleanBefore, cleanAfter, pkg)
    }

    private fun stripTrailingPreedit(
        rawBefore: String,
        activePreeditDisplay: String,
        activePreeditLen: Int
    ): String {
        if (rawBefore.isEmpty()) return ""
        if (activePreeditDisplay.isNotEmpty()) {
            if (rawBefore.endsWith(activePreeditDisplay)) {
                return rawBefore.dropLast(activePreeditDisplay.length)
            }
            if (activePreeditDisplay.length >= 2) {
                val prevPreedit = activePreeditDisplay.dropLast(1)
                if (rawBefore.endsWith(prevPreedit)) {
                    return rawBefore.dropLast(prevPreedit.length)
                }
            }
        } else if (activePreeditLen > 0 && rawBefore.length >= activePreeditLen) {
            val tail = rawBefore.takeLast(activePreeditLen)
            val preIdx = rawBefore.length - activePreeditLen - 1
            val cleanCjkOrStartBefore = preIdx < 0 || !(rawBefore[preIdx] in 'a'..'z' || rawBefore[preIdx] in 'A'..'Z')
            if (cleanCjkOrStartBefore && tail.all { it in 'a'..'z' || it in 'A'..'Z' || it == '\'' }) {
                return rawBefore.dropLast(activePreeditLen)
            }
        }
        return rawBefore
    }

    fun buildSnapshotFromStrings(
        beforeText: String,
        afterText: String,
        packageName: String = ""
    ): EditorContextSnapshot {
        val leftTail = extractImmediateLeftCjkTail(beforeText, maxChars = 8)
        val rightHead = extractImmediateRightCjkHead(afterText, maxChars = 6)
        val lastNonSpace = beforeText.lastOrNull { !it.isWhitespace() }
        val atBoundary = lastNonSpace == null || lastNonSpace in SENTENCE_BOUNDARY_CHARS

        val termCounts = HashMap<String, Int>(48)
        collectWindowTermCounts(beforeText, termCounts, weight = 2)
        collectWindowTermCounts(afterText, termCounts, weight = 1)
        for (sessTerm in snapshotSessionTerms(packageName)) {
            termCounts[sessTerm] = (termCounts[sessTerm] ?: 0) + 1
        }

        val combinedWindow = if (afterText.isEmpty()) beforeText else "$beforeText $afterText"
        val dScores = computeDomainScores(combinedWindow)
        var bestDomain = SemanticDomain.GENERAL
        var bestScore = 1 // Require >= 2 anchor hits to activate domain bias
        for ((dom, sc) in dScores) {
            if (sc > bestScore) {
                bestScore = sc
                bestDomain = dom
            }
        }

        return EditorContextSnapshot(
            beforeText = beforeText,
            afterText = afterText,
            leftCjkTail = leftTail,
            rightCjkHead = rightHead,
            atSentenceBoundaryLeft = atBoundary,
            isSensitiveOrIncognito = false,
            inContextTermCounts = termCounts,
            domainScores = dScores,
            dominantDomain = bestDomain
        )
    }

    private fun isCjk(ch: Char): Boolean {
        val code = ch.code
        return (code in 0x4E00..0x9FFF) || (code in 0x3400..0x4DBF)
    }

    private fun extractImmediateLeftCjkTail(beforeText: String, maxChars: Int): String {
        if (beforeText.isEmpty()) return ""
        var idx = beforeText.length - 1
        // Skip at most 1 trailing space if user paused, but stop at punctuation
        if (idx >= 0 && beforeText[idx] == ' ') idx--
        val endExclusive = idx + 1
        while (idx >= 0 && isCjk(beforeText[idx]) && (endExclusive - idx) <= maxChars) {
            idx--
        }
        val start = idx + 1
        return if (start < endExclusive) beforeText.substring(start, endExclusive) else ""
    }

    private fun extractImmediateRightCjkHead(afterText: String, maxChars: Int): String {
        if (afterText.isEmpty()) return ""
        var start = 0
        if (start < afterText.length && afterText[start] == ' ') start++
        var idx = start
        while (idx < afterText.length && isCjk(afterText[idx]) && (idx - start) < maxChars) {
            idx++
        }
        return if (idx > start) afterText.substring(start, idx) else ""
    }

    private fun extractSalientCjkTerms(text: String, maxTerms: Int): List<String> {
        val out = ArrayList<String>(maxTerms)
        var i = 0
        while (i < text.length && out.size < maxTerms) {
            if (!isCjk(text[i])) {
                i++
                continue
            }
            var j = i
            while (j < text.length && isCjk(text[j])) j++
            val run = text.substring(i, j)
            if (run.length in 2..4 && isValidCacheTerm(run)) {
                out.add(run)
            } else if (run.length >= 3) {
                val maxSpan = min(4, run.length)
                for (len in maxSpan downTo 2) {
                    for (k in 0..(run.length - len)) {
                        val sub = run.substring(k, k + len)
                        if (isValidCacheTerm(sub) && sub !in out) {
                            out.add(sub)
                            if (out.size >= maxTerms) break
                        }
                    }
                    if (out.size >= maxTerms) break
                }
            }
            i = j
        }
        return out
    }

    private fun collectWindowTermCounts(text: String, dest: MutableMap<String, Int>, weight: Int) {
        if (text.isEmpty()) return
        var i = 0
        while (i < text.length) {
            if (!isCjk(text[i])) {
                i++
                continue
            }
            var j = i
            while (j < text.length && isCjk(text[j])) j++
            val run = text.substring(i, j)
            if (run.length >= 2) {
                val maxSpan = min(4, run.length)
                for (len in 2..maxSpan) {
                    for (k in 0..(run.length - len)) {
                        val sub = run.substring(k, k + len)
                        if (isValidCacheTerm(sub)) {
                            dest[sub] = (dest[sub] ?: 0) + weight
                        }
                    }
                }
            }
            i = j
        }
    }

    fun containsWholeAsciiWord(haystackLower: String, wordLower: String): Boolean {
        var idx = haystackLower.indexOf(wordLower)
        while (idx >= 0) {
            val leftOk = idx == 0 || !(haystackLower[idx - 1] in 'a'..'z' || haystackLower[idx - 1] in '0'..'9')
            val end = idx + wordLower.length
            val rightOk = end >= haystackLower.length || !(haystackLower[end] in 'a'..'z' || haystackLower[end] in '0'..'9')
            if (leftOk && rightOk) return true
            idx = haystackLower.indexOf(wordLower, idx + 1)
        }
        return false
    }

    private fun computeDomainScores(window: String): Map<SemanticDomain, Int> {
        if (window.isEmpty()) return emptyMap()
        val lower = window.lowercase()
        val scores = HashMap<SemanticDomain, Int>(8)
        for ((domain, anchors) in DOMAIN_ANCHORS) {
            var hits = 0
            for (anchor in anchors) {
                val isAsciiAnchor = anchor.all { it.code < 128 }
                val matched = if (isAsciiAnchor) containsWholeAsciiWord(lower, anchor) else lower.contains(anchor)
                if (matched) {
                    hits += if (anchor.length >= 3 || !isAsciiAnchor) 2 else 1
                }
            }
            if (hits > 0) scores[domain] = hits
        }
        return scores
    }

    /**
     * Computes synchronous (<0.2 ms) context bonus/penalty for a candidate word given
     * the surrounding editor text, active domain, collocations, and static mmap bigrams.
     */
    fun scoreCandidateInContext(
        word: String,
        snapshot: EditorContextSnapshot,
        fallbackPrevWord: String? = null,
        staticBigramLookup: ((String, String) -> Int)? = null,
        includeLeftStaticBigram: Boolean = false
    ): Int {
        if (word.isEmpty()) return 0
        var delta = 0

        // 1. Literary/archaic penalty in modern conversational contexts
        if (word in ARCHAIC_OR_RARE_CONVERSATIONAL_WORDS) {
            val inQuotesOrClassical = snapshot.beforeText.contains('《') ||
                snapshot.beforeText.contains("古诗") ||
                snapshot.beforeText.contains("文言")
            if (!inQuotesOrClassical) {
                delta -= 95_000
            }
        }

        val effectiveLeft = when {
            snapshot.leftCjkTail.isNotEmpty() -> snapshot.leftCjkTail
            !fallbackPrevWord.isNullOrBlank() -> fallbackPrevWord
            else -> ""
        }

        // 2. Left-boundary collocation & mmap bigram glue
        if (effectiveLeft.isNotEmpty()) {
            var bestLeftGlue = 0
            val lenL = effectiveLeft.length
            val tail1 = effectiveLeft.substring(lenL - 1)
            val tail2 = if (lenL >= 2) effectiveLeft.substring(lenL - 2) else ""
            val tail3 = if (lenL >= 3) effectiveLeft.substring(lenL - 3) else ""

            if (tail2.isNotEmpty()) {
                val c2 = LEFT_COLLOCATION_FOLLOWERS[tail2]?.get(word) ?: 0
                if (c2 > bestLeftGlue) bestLeftGlue = c2
                if (includeLeftStaticBigram && staticBigramLookup != null) {
                    val m2 = staticBigramLookup(tail2, word)
                    if (m2 > bestLeftGlue) bestLeftGlue = m2
                }
            }
            if (tail3.isNotEmpty()) {
                val c3 = LEFT_COLLOCATION_FOLLOWERS[tail3]?.get(word) ?: 0
                if (c3 > bestLeftGlue) bestLeftGlue = c3
            }
            val c1 = LEFT_COLLOCATION_FOLLOWERS[tail1]?.get(word) ?: 0
            if (c1 > bestLeftGlue) bestLeftGlue = c1
            if (includeLeftStaticBigram && staticBigramLookup != null) {
                val m1 = staticBigramLookup(tail1, word)
                if (m1 > bestLeftGlue) bestLeftGlue = m1
            }

            // Cross-boundary 2-char compound formation (e.g., left ends with "端", cand is "侧" -> "端侧")
            if (word.length <= 2) {
                val join1 = tail1 + word
                val joinBonus1 = HIGH_VALUE_COMPOUNDS[join1] ?: 0
                if (joinBonus1 > bestLeftGlue) bestLeftGlue = joinBonus1
                if (tail2.isNotEmpty() && word.length == 1) {
                    val join2 = tail2 + word
                    val joinBonus2 = HIGH_VALUE_COMPOUNDS[join2] ?: 0
                    if (joinBonus2 > bestLeftGlue) bestLeftGlue = joinBonus2
                }
            }
            delta += bestLeftGlue
        } else if (snapshot.atSentenceBoundaryLeft) {
            if (word in CONVERSATIONAL_SENTENCE_STARTERS) {
                delta += 14_000
            }
        }

        // 3. Right-boundary glue when editing mid-sentence (cursor has CJK to the right)
        val rightHead = snapshot.rightCjkHead
        if (rightHead.isNotEmpty()) {
            var bestRightGlue = 0
            val head1 = rightHead.substring(0, 1)
            val head2 = if (rightHead.length >= 2) rightHead.substring(0, 2) else ""
            val cRight1 = LEFT_COLLOCATION_FOLLOWERS[word]?.get(head1) ?: 0
            if (cRight1 > bestRightGlue) bestRightGlue = cRight1
            if (head2.isNotEmpty()) {
                val cRight2 = LEFT_COLLOCATION_FOLLOWERS[word]?.get(head2) ?: 0
                if (cRight2 > bestRightGlue) bestRightGlue = cRight2
            }
            if (word.length <= 2) {
                val rJoin1 = word + head1
                val rBonus1 = HIGH_VALUE_COMPOUNDS[rJoin1] ?: 0
                if (rBonus1 > bestRightGlue) bestRightGlue = rBonus1
                if (head2.isNotEmpty() && word.length == 1) {
                    val rJoin2 = word + head2
                    val rBonus2 = HIGH_VALUE_COMPOUNDS[rJoin2] ?: 0
                    if (rBonus2 > bestRightGlue) bestRightGlue = rBonus2
                }
            }
            if (staticBigramLookup != null) {
                val mr1 = staticBigramLookup(word, head1)
                if (mr1 > bestRightGlue) bestRightGlue = mr1
                if (head2.isNotEmpty()) {
                    val mr2 = staticBigramLookup(word, head2)
                    if (mr2 > bestRightGlue) bestRightGlue = mr2
                }
            }
            delta += (bestRightGlue * 4) / 5
        }

        // 4. In-context cache language model (recurrence boost for 2..4-char words in current draft/session)
        if (!snapshot.isSensitiveOrIncognito && word.length in 2..5 && word !in STOP_GRAMS) {
            val occ = snapshot.inContextTermCounts[word] ?: 0
            if (occ > 0) {
                val cacheBoost = when {
                    occ >= 4 -> 66_000
                    occ >= 2 -> 52_000
                    else -> 34_000
                }
                delta += cacheBoost
            }
        }

        // 5. Semantic topic/domain disambiguation across surrounding 150-char context
        if (!snapshot.isSensitiveOrIncognito && snapshot.domainScores.isNotEmpty()) {
            val wordDomains = WORD_DOMAIN_AFFINITY[word]
            if (wordDomains != null) {
                var bestDomBonus = 0
                for ((dom, baseAffinity) in wordDomains) {
                    val activeScore = snapshot.domainScores[dom] ?: 0
                    if (activeScore >= 2) {
                        val scaled = baseAffinity + min(activeScore, 6) * 3_200
                        if (scaled > bestDomBonus) bestDomBonus = scaled
                    }
                }
                delta += bestDomBonus
            }
        }

        return delta
    }

    /**
     * Awards naturalness bonus to productive spoken Mandarin compositions (e.g., "吃了", "买了",
     * "去了", "看看", "很好", "不去", "哪里") so multi-word Viterbi assembly outscores low-weight
     * obscure dictionary homophones (like "敕勒", "侧室", "熠熠").
     */
    fun scoreSpokenCompositionNaturalness(composed: String): Int {
        if (composed.length < 2 || composed.length > 6) return 0
        HIGH_VALUE_COMPOUNDS[composed]?.let { return min(it, 48_000) }

        if (composed.length == 2) {
            val c0 = composed[0]
            val c1 = composed[1]
            // Productive Verb/Adj + Particle ("吃了", "买了", "去了", "好了", "看了", "说了", "走吧", "是吗")
            if (c1 in PRODUCTIVE_SPOKEN_PARTICLES && c0 in COMMON_SPOKEN_HEAD_VERBS_ADJS) {
                return 42_000
            }
            // Productive Negation/Degree + Verb/Adj ("不去", "没看", "很好", "很快", "太多", "挺好", "真好")
            if (c0 in PRODUCTIVE_SPOKEN_PREFIXES && c1 in COMMON_SPOKEN_HEAD_VERBS_ADJS) {
                return 40_000
            }
            // Pronoun / Demonstrative + Suffix ("我们", "你们", "他们", "这里", "那里", "哪里", "这个", "那个")
            if (c0 in SPOKEN_PRONOUN_DEMONSTRATIVES && c1 in SPOKEN_DEMONSTRATIVE_SUFFIXES) {
                return 44_000
            }
            // Everyday Verb Reduplication ("看看", "试试", "想想", "说说", "聊聊", "等等", "问问")
            if (c0 == c1 && c0 in REDUPLICABLE_SPOKEN_VERBS) {
                return 41_000
            }
        } else if (composed.length == 3) {
            val c0 = composed[0]
            val c1 = composed[1]
            val c2 = composed[2]
            // "吃了吗", "好了吧", "去了呢", "买了吗"
            if (c0 in COMMON_SPOKEN_HEAD_VERBS_ADJS && c1 == '了' && (c2 == '吗' || c2 == '吧' || c2 == '呢' || c2 == '啊')) {
                return 43_000
            }
            // "不去了", "没吃饭", "太好了", "挺好的", "真的吗"
            if (c0 in PRODUCTIVE_SPOKEN_PREFIXES && c1 in COMMON_SPOKEN_HEAD_VERBS_ADJS && c2 in PRODUCTIVE_SPOKEN_PARTICLES) {
                return 41_000
            }
        }
        return 0
    }

    /**
     * Predicts contextually natural next Chinese words directly from surrounding editor text
     * even when lastCommittedWord is null (e.g., after tapping into an existing sentence).
     */
    fun predictContextualNextWords(
        snapshot: EditorContextSnapshot,
        fallbackPrevWord: String?,
        limit: Int = 8
    ): List<String> {
        val tail = when {
            snapshot.leftCjkTail.isNotEmpty() -> snapshot.leftCjkTail
            !fallbackPrevWord.isNullOrBlank() -> fallbackPrevWord
            else -> ""
        }
        if (tail.isEmpty()) return emptyList()
        val scored = LinkedHashMap<String, Int>(16)

        val len = tail.length
        val keys = ArrayList<String>(3)
        if (len >= 3) keys.add(tail.substring(len - 3))
        if (len >= 2) keys.add(tail.substring(len - 2))
        keys.add(tail.substring(len - 1))

        for (k in keys) {
            val map = LEFT_COLLOCATION_FOLLOWERS[k] ?: continue
            for ((cand, sc) in map) {
                val cur = scored[cand] ?: 0
                val domBonus = if (snapshot.dominantDomain != SemanticDomain.GENERAL) {
                    WORD_DOMAIN_AFFINITY[cand]?.get(snapshot.dominantDomain) ?: 0
                } else 0
                val total = sc + domBonus / 2
                if (total > cur) scored[cand] = total
            }
        }

        if (scored.isEmpty()) return emptyList()
        return scored.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key }
    }

    /**
     * Strips unnatural trailing declarative period ('。' or single '.' after CJK) on finalized
     * voice input when enabled, while preserving mid-sentence commas/periods and trailing '?' / '!'.
     */
    fun formatVoiceFinalPunctuation(text: String, stripTrailingPeriod: Boolean): String {
        if (text.isEmpty() || !stripTrailingPeriod) return text
        var trimmed = text.trimEnd()
        if (trimmed.isEmpty()) return text

        if (DisfluencyOptimizer.containsKana(trimmed)) return trimmed
        if (trimmed.endsWith("。")) {
            trimmed = trimmed.dropLast(1).trimEnd()
            return trimmed
        }
        // Single ASCII period right after a CJK character (not "..." ellipsis)
        if (trimmed.length >= 2 &&
            trimmed.endsWith(".") &&
            !trimmed.endsWith("..") &&
            isCjk(trimmed[trimmed.length - 2])
        ) {
            return trimmed.dropLast(1).trimEnd()
        }
        return trimmed
    }

    /**
     * Optional non-blocking async local SLM candidate reranker. Never blocks keystrokes:
     * queries local OpenAI-compatible SLM server in background and invokes [onPreferredWord]
     * only if the input preedit is still active when the response arrives (<280 ms).
     */
    fun rerankTopCandidatesAsync(
        endpointUrl: String,
        modelName: String,
        rawPinyin: String,
        candidates: List<String>,
        snapshot: EditorContextSnapshot,
        onPreferredWord: (String) -> Unit
    ) {
        if (snapshot.isSensitiveOrIncognito || candidates.size < 2 || rawPinyin.length < 3) return
        val topSlice = candidates.take(5)
        val beforeCtx = snapshot.beforeText.takeLast(48)
        val afterCtx = snapshot.afterText.take(20)
        if (beforeCtx.isBlank() && afterCtx.isBlank()) return

        val cacheKey = "$beforeCtx|$rawPinyin|${topSlice.joinToString(",")}|$afterCtx"
        slmRerankCache[cacheKey]?.let { cached ->
            if (cached in topSlice && cached != topSlice.first()) {
                onPreferredWord(cached)
            }
            return
        }

        val resolvedEndpoint = endpointUrl.trim().ifEmpty { defaultLoopbackChatEndpoint() }
        val resolvedModel = modelName.trim().ifEmpty { "minicpm5-1b" }

        asyncSlmExecutor.execute {
            try {
                val optionsLine = topSlice.mapIndexed { i, w -> "${i + 1}.$w" }.joinToString(" ")
                val prompt = "前文：$beforeCtx\n拼音：$rawPinyin\n后文：$afterCtx\n候选：$optionsLine\n只输出最符合语境的候选词原文，不要任何解释："
                val payload = JSONObject().apply {
                    put("model", resolvedModel)
                    put("temperature", 0.0)
                    put("max_tokens", 10)
                    put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
                    put(
                        "messages",
                        JSONArray()
                            .put(
                                JSONObject()
                                    .put("role", "system")
                                    .put("content", "/no_think 你是中文输入法选词消歧器。只从给定候选中原样输出最通顺的一个词。")
                            )
                            .put(
                                JSONObject()
                                    .put("role", "user")
                                    .put("content", prompt)
                            )
                    )
                }.toString()

                val conn = (URL(resolvedEndpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 140
                    readTimeout = 260
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                conn.outputStream.use { os -> os.write(payload.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) return@execute
                val resp = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                val content = JSONObject(resp)
                    .optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content", "")
                    .orEmpty()
                    .replace(Regex("<think>[\\s\\S]*?</think>"), "")
                    .trim()

                val matched = topSlice.firstOrNull { content == it || content.contains(it) }
                if (matched != null) {
                    slmRerankCache[cacheKey] = matched
                    if (matched != topSlice.first()) {
                        onPreferredWord(matched)
                    }
                }
            } catch (_: Throwable) {
                // Local SLM server not running or timed out — silent no-op
            }
        }
    }

    private val SENTENCE_BOUNDARY_CHARS = charArrayOf(
        '。', '，', '！', '？', '；', '：', '\n', '\r', '.', '!', '?', ';', '（', '('
    )

    private val STOP_GRAMS = setOf(
        "的是", "了的", "在的", "和的", "是的", "我的", "你的", "他的", "她的"
    )

    private val ARCHAIC_OR_RARE_CONVERSATIONAL_WORDS = setOf(
        "敕勒", "侧室", "熠熠", "旖旎", "踟蹰", "龃龉", "沆瀣", "耄耋", "饕餮",
        "桎梏", "囹圄", "娉婷", "窈窕", "缱绻", "氤氲", "醍醐", "魑魅", "魍魉",
        "踯躅", "揶揄", "觊觎", "斡旋", "诰命", "庶出", "嫡庶", "薨逝", "陛下",
        "臣妾", "微臣", "老朽", "犬子", "拙荆", "寒舍", "赐教", "拜谒", "稽首"
    )

    private val CONVERSATIONAL_SENTENCE_STARTERS = setOf(
        "我", "你", "他", "她", "我们", "那", "这", "但", "但是", "不过", "其实",
        "而且", "如果", "现在", "比如", "所以", "然后", "因为", "感觉", "应该",
        "可能", "就是", "还是", "要不", "顺便", "另外", "刚才", "今天", "明天"
    )

    private val PRODUCTIVE_SPOKEN_PARTICLES = setOf(
        '了', '的', '吧', '吗', '呢', '啊', '过', '着', '完', '好', '到', '走', '掉', '来', '去'
    )

    private val PRODUCTIVE_SPOKEN_PREFIXES = setOf(
        '不', '没', '很', '太', '真', '挺', '超', '最', '更', '好', '别', '先', '再', '多', '少'
    )

    private val COMMON_SPOKEN_HEAD_VERBS_ADJS = setOf(
        '吃', '买', '去', '来', '看', '说', '写', '做', '用', '发', '走', '到', '回', '想', '要',
        '有', '是', '在', '会', '能', '行', '好', '快', '慢', '多', '少', '大', '小', '高', '低',
        '早', '晚', '累', '忙', '对', '错', '懂', '忘', '睡', '醒', '拿', '找', '改', '试', '算',
        '完', '够', '贵', '难', '顺', '准', '稳', '卡', '热', '冷', '饿', '饱', '困'
    )

    private val SPOKEN_PRONOUN_DEMONSTRATIVES = setOf('我', '你', '他', '她', '它', '这', '那', '哪')
    private val SPOKEN_DEMONSTRATIVE_SUFFIXES = setOf('们', '的', '里', '边', '儿', '个', '些', '样', '会')
    private val REDUPLICABLE_SPOKEN_VERBS = setOf(
        '看', '试', '想', '说', '聊', '听', '等', '问', '查', '改', '算', '找', '走', '坐', '歇', '拍'
    )

    private val HIGH_VALUE_COMPOUNDS: Map<String, Int> = mapOf(
        "上下文" to 52_000,
        "端侧" to 50_000,
        "流式" to 49_000,
        "词库" to 50_000,
        "小模型" to 50_000,
        "生僻词" to 52_000,
        "生僻" to 46_000,
        "候选词" to 50_000,
        "候选" to 46_000,
        "输入法" to 52_000,
        "单手" to 46_000,
        "光标" to 47_000,
        "版本号" to 49_000,
        "选词" to 48_000,
        "首词" to 47_000,
        "简拼" to 47_000,
        "全拼" to 47_000,
        "顺手" to 46_000,
        "常见字" to 48_000,
        "常见" to 45_000,
        "好看" to 48_000,
        "很快" to 47_000,
        "吃了" to 47_000,
        "买了" to 46_000,
        "去了" to 46_000,
        "好了" to 47_000,
        "算了" to 46_000,
        "没事" to 47_000,
        "干嘛" to 46_000,
        "去哪" to 46_000,
        "在哪" to 47_000,
        "哪里" to 47_000,
        "看看" to 46_000,
        "试试" to 46_000,
        "编译" to 45_000,
        "线程" to 45_000,
        "语料" to 45_000,
        "引理" to 46_000,
        "上界" to 46_000,
        "下界" to 46_000,
        "收敛" to 45_000,
        "同构" to 45_000,
        "归纳" to 45_000
    )

    private val DOMAIN_ANCHORS: Map<SemanticDomain, List<String>> = mapOf(
        SemanticDomain.TECH_AI to listOf(
            "模型", "端侧", "词库", "输入法", "代码", "编译", "线程", "函数", "接口", "流式",
            "延迟", "内存", "算法", "量化", "推理", "版本", "构建", "推送", "键盘", "光标",
            "候选", "拼音", "语音", "识别", "上下文", "gguf", "apk", "github", "kotlin",
            "python", "llm", "slm", "qwen", "onnx", "token", "bug", "api", "cpu", "gpu"
        ),
        SemanticDomain.MATH_ACADEMIC to listOf(
            "定理", "引理", "证明", "上界", "下界", "收敛", "复杂度", "同构", "归纳", "子图",
            "样本", "压缩", "猜想", "反例", "论文", "公式", "矩阵", "概率", "分布", "最优",
            "lean", "theorem", "lemma", "bound", "graph", "proof"
        ),
        SemanticDomain.WORK_DOC to listOf(
            "会议", "方案", "排期", "同步", "复盘", "项目", "需求", "评审", "文档", "汇报",
            "进度", "同事", "团队", "客户", "邮件", "待办", "截止", "周报"
        ),
        SemanticDomain.FINANCE_LEGAL to listOf(
            "预算", "报销", "合同", "条款", "发票", "税率", "汇率", "账户", "收益", "成本",
            "报价", "付款", "协议", "合规", "审计"
        ),
        SemanticDomain.DAILY_CHAT to listOf(
            "哈哈", "吃饭", "睡觉", "今天", "明天", "周末", "晚上", "中午", "早上", "没事",
            "干嘛", "去哪", "在哪", "好玩", "好看", "好吃", "感觉", "奇怪", "顺手", "休息",
            "回家", "出门", "朋友", "聊天"
        ),
        SemanticDomain.LIFE_SHOPPING to listOf(
            "外卖", "快递", "下单", "便宜", "划算", "打折", "超市", "订单", "退货", "包邮",
            "价格", "买个", "买了", "逛街"
        )
    )

    private val WORD_DOMAIN_AFFINITY: Map<String, Map<SemanticDomain, Int>> = mapOf(
        "编译" to mapOf(SemanticDomain.TECH_AI to 38_000),
        "便宜" to mapOf(SemanticDomain.LIFE_SHOPPING to 36_000, SemanticDomain.DAILY_CHAT to 24_000),
        "线程" to mapOf(SemanticDomain.TECH_AI to 38_000),
        "现成" to mapOf(SemanticDomain.DAILY_CHAT to 28_000, SemanticDomain.LIFE_SHOPPING to 26_000),
        "流式" to mapOf(SemanticDomain.TECH_AI to 42_000),
        "流失" to mapOf(SemanticDomain.WORK_DOC to 28_000, SemanticDomain.FINANCE_LEGAL to 28_000),
        "语料" to mapOf(SemanticDomain.TECH_AI to 40_000, SemanticDomain.MATH_ACADEMIC to 26_000),
        "预料" to mapOf(SemanticDomain.DAILY_CHAT to 24_000, SemanticDomain.WORK_DOC to 22_000),
        "端侧" to mapOf(SemanticDomain.TECH_AI to 44_000),
        "词库" to mapOf(SemanticDomain.TECH_AI to 44_000),
        "候选" to mapOf(SemanticDomain.TECH_AI to 36_000),
        "首词" to mapOf(SemanticDomain.TECH_AI to 38_000),
        "光标" to mapOf(SemanticDomain.TECH_AI to 38_000),
        "键位" to mapOf(SemanticDomain.TECH_AI to 36_000),
        "简拼" to mapOf(SemanticDomain.TECH_AI to 38_000),
        "全拼" to mapOf(SemanticDomain.TECH_AI to 38_000),
        "模型" to mapOf(SemanticDomain.TECH_AI to 34_000, SemanticDomain.MATH_ACADEMIC to 28_000),
        "小模型" to mapOf(SemanticDomain.TECH_AI to 42_000),
        "量化" to mapOf(SemanticDomain.TECH_AI to 36_000, SemanticDomain.FINANCE_LEGAL to 30_000),
        "推理" to mapOf(SemanticDomain.TECH_AI to 36_000, SemanticDomain.MATH_ACADEMIC to 30_000),
        "上下文" to mapOf(SemanticDomain.TECH_AI to 42_000),
        "生僻" to mapOf(SemanticDomain.TECH_AI to 34_000, SemanticDomain.DAILY_CHAT to 28_000),
        "生僻词" to mapOf(SemanticDomain.TECH_AI to 42_000, SemanticDomain.DAILY_CHAT to 32_000),
        "脚本" to mapOf(SemanticDomain.TECH_AI to 34_000),
        "推送" to mapOf(SemanticDomain.TECH_AI to 34_000),
        "构建" to mapOf(SemanticDomain.TECH_AI to 34_000),
        "签名" to mapOf(SemanticDomain.TECH_AI to 30_000, SemanticDomain.FINANCE_LEGAL to 28_000),
        "引理" to mapOf(SemanticDomain.MATH_ACADEMIC to 44_000),
        "引力" to mapOf(SemanticDomain.DAILY_CHAT to 20_000),
        "定理" to mapOf(SemanticDomain.MATH_ACADEMIC to 40_000),
        "上界" to mapOf(SemanticDomain.MATH_ACADEMIC to 44_000, SemanticDomain.TECH_AI to 26_000),
        "下界" to mapOf(SemanticDomain.MATH_ACADEMIC to 44_000, SemanticDomain.TECH_AI to 26_000),
        "上街" to mapOf(SemanticDomain.LIFE_SHOPPING to 34_000, SemanticDomain.DAILY_CHAT to 26_000),
        "收敛" to mapOf(SemanticDomain.MATH_ACADEMIC to 40_000, SemanticDomain.TECH_AI to 30_000),
        "手链" to mapOf(SemanticDomain.LIFE_SHOPPING to 36_000),
        "同构" to mapOf(SemanticDomain.MATH_ACADEMIC to 42_000),
        "归纳" to mapOf(SemanticDomain.MATH_ACADEMIC to 38_000),
        "样本" to mapOf(SemanticDomain.MATH_ACADEMIC to 34_000, SemanticDomain.TECH_AI to 30_000),
        "压缩" to mapOf(SemanticDomain.MATH_ACADEMIC to 32_000, SemanticDomain.TECH_AI to 32_000),
        "排期" to mapOf(SemanticDomain.WORK_DOC to 36_000),
        "复盘" to mapOf(SemanticDomain.WORK_DOC to 36_000),
        "评审" to mapOf(SemanticDomain.WORK_DOC to 34_000),
        "报销" to mapOf(SemanticDomain.FINANCE_LEGAL to 36_000),
        "条款" to mapOf(SemanticDomain.FINANCE_LEGAL to 36_000),
        "好看" to mapOf(SemanticDomain.DAILY_CHAT to 30_000, SemanticDomain.LIFE_SHOPPING to 28_000),
        "顺手" to mapOf(SemanticDomain.DAILY_CHAT to 30_000, SemanticDomain.TECH_AI to 26_000),
        "吃饭" to mapOf(SemanticDomain.DAILY_CHAT to 32_000),
        "没事" to mapOf(SemanticDomain.DAILY_CHAT to 32_000),
        "划算" to mapOf(SemanticDomain.LIFE_SHOPPING to 36_000)
    )

    private val KNOWN_DOMAIN_WORDS: Set<String> = WORD_DOMAIN_AFFINITY.keys

    private val LEFT_COLLOCATION_FOLLOWERS: Map<String, Map<String, Int>> = mapOf(
        "我" to mapOf("觉得" to 38_000, "现在" to 34_000, "已经" to 34_000, "看看" to 32_000, "想" to 32_000, "在" to 30_000, "也" to 30_000),
        "你" to mapOf("看看" to 36_000, "觉得" to 36_000, "现在" to 32_000, "在" to 32_000, "好" to 34_000, "说" to 30_000),
        "在" to mapOf("哪里" to 40_000, "哪儿" to 38_000, "哪" to 38_000, "一起" to 36_000, "干嘛" to 36_000, "家" to 34_000, "这" to 32_000, "端侧" to 36_000),
        "去" to mapOf("哪里" to 40_000, "哪儿" to 38_000, "哪" to 38_000, "吃饭" to 36_000, "看" to 32_000, "买" to 32_000),
        "不" to mapOf("好" to 36_000, "是" to 38_000, "会" to 36_000, "要" to 35_000, "知道" to 38_000, "太" to 34_000, "一定" to 34_000, "对" to 34_000),
        "没" to mapOf("有" to 42_000, "事" to 40_000, "问题" to 38_000, "关系" to 38_000, "看到" to 34_000, "出现" to 34_000),
        "没有" to mapOf("问题" to 42_000, "关系" to 42_000, "出现" to 36_000, "恢复" to 36_000, "显示" to 36_000, "办法" to 35_000),
        "很" to mapOf("好" to 38_000, "快" to 38_000, "多" to 36_000, "奇怪" to 36_000, "顺手" to 38_000, "明显" to 35_000, "正常" to 34_000),
        "比较" to mapOf("好" to 38_000, "常见" to 40_000, "正确" to 40_000, "顺手" to 40_000, "快" to 36_000, "慢" to 36_000, "少" to 34_000),
        "觉得" to mapOf("很" to 36_000, "挺" to 36_000, "这个" to 35_000, "可以" to 35_000, "奇怪" to 34_000, "不太" to 34_000),
        "输入" to mapOf("法" to 48_000, "框" to 42_000, "内容" to 36_000),
        "中文" to mapOf("输入法" to 48_000, "词库" to 44_000, "模式" to 38_000, "语音" to 36_000),
        "端" to mapOf("侧" to 50_000, "口" to 34_000),
        "端侧" to mapOf("小模型" to 48_000, "模型" to 46_000, "推理" to 42_000, "运行" to 38_000),
        "小" to mapOf("模型" to 46_000, "伙伴" to 36_000, "时候" to 36_000),
        "上下" to mapOf("文" to 52_000),
        "上下文" to mapOf("预测" to 42_000, "理解" to 40_000, "信息" to 38_000),
        "生僻" to mapOf("词" to 50_000, "字" to 48_000),
        "生僻的" to mapOf("词" to 48_000, "字" to 46_000),
        "常见" to mapOf("字" to 46_000, "词" to 46_000, "的" to 36_000),
        "单手" to mapOf("模式" to 48_000, "操作" to 40_000),
        "移动" to mapOf("光标" to 48_000),
        "流式" to mapOf("输出" to 48_000, "识别" to 44_000, "上屏" to 44_000),
        "候选" to mapOf("词" to 48_000, "栏" to 46_000),
        "版本" to mapOf("号" to 48_000, "更新" to 42_000),
        "什么" to mapOf("时候" to 42_000, "意思" to 40_000, "情况" to 40_000, "问题" to 38_000),
        "怎么" to mapOf("样" to 42_000, "办" to 40_000, "回事" to 40_000),
        "这个" to mapOf("问题" to 38_000, "词库" to 38_000, "模型" to 36_000, "时候" to 36_000, "功能" to 36_000),
        "可以" to mapOf("根据" to 36_000, "直接" to 36_000, "试试" to 36_000, "看看" to 35_000),
        "已经" to mapOf("点击" to 34_000, "更新" to 36_000, "完成" to 36_000, "修复" to 36_000),
        "自动" to mapOf("恢复" to 38_000, "补全" to 36_000, "纠错" to 36_000)
    )
}
