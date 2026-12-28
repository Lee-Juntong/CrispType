// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * Universal Android Onboarding, Permissive + Online rime-ice Lexicon Manager,
 * Lazy-Memory Lifecycle Controller, Dual ASR Tier Downloader, and 2026 Tier-3 SLM Preset Selector.
 */
class MainActivity : Activity() {

    private lateinit var prefs: ImePrefs
    private lateinit var voiceEngine: SherpaVoiceEngine
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var deviceProfileTv: TextView
    private lateinit var modelStatusTv: TextView
    private lateinit var imeStatusTv: TextView
    private lateinit var lexiconStatusTv: TextView
    private lateinit var ttlStatusTv: TextView
    private lateinit var modelNameInput: EditText
    private lateinit var sandboxInput: EditText
    private lateinit var disfluencyDemoTv: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = ImePrefs(this)
        voiceEngine = SherpaVoiceEngine(this)
        setContentView(buildDashboardUi())
    }

    override fun onResume() {
        super.onResume()
        refreshStatuses()
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    private fun cardBg(colorHex: String = "#1E293B"): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14f).toFloat()
            setColor(Color.parseColor(colorHex))
        }

    private fun brandPermissionTip(): String {
        val brand = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase()
        return when {
            "xiaomi" in brand || "redmi" in brand || "poco" in brand ->
                "检测到小米/澎湃 HyperOS：建议在应用详情开启「后台弹出界面」，省电策略可保持智能或无限制（语音模型闲置会自动释放内存）。"
            "vivo" in brand || "iqoo" in brand ->
                "检测到 vivo OriginOS：建议在应用详情→权限开启「后台弹出界面」，电池开启后台高耗电允许。"
            "oppo" in brand || "oneplus" in brand || "realme" in brand ->
                "检测到 ColorOS/一加：建议在应用详情开启「允许后台运行」与悬浮/后台弹窗权限。"
            "honor" in brand || "huawei" in brand ->
                "检测到荣耀 MagicOS / 华为：建议在应用启动管理中改为手动管理（允许自启动与后台运行）。"
            "samsung" in brand ->
                "检测到三星 OneUI：建议在应用详情→电池中设为「不受限制」，避免切屏杀键盘进程。"
            else ->
                "通用 Android 设备：全部基于标准原生 API 构建，自适应当前屏幕密度与 CPU 核心线程。"
        }
    }

    private fun buildDashboardUi(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0F172A"))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(20f), dp(16f), dp(36f))
        }

        root.addView(TextView(this).apply {
            text = "轻言 CrispType v1.2.0"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "19万 MIT/Apache 纯净内置词库 · 可选一键拉取雾凇完整词库 · 动态零负担语音"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(4f), 0, dp(12f))
        })

        val hwCard = makeCard("📱 当前设备硬件与多品牌自适应诊断")
        deviceProfileTv = TextView(this).apply {
            val cores = Runtime.getRuntime().availableProcessors()
            val ramGb = String.format("%.1f", prefs.totalDeviceRamGb)
            val threads = prefs.resolveOptimalThreads()
            text = "机型: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})\n" +
                "硬件: ${cores}核 CPU · ${ramGb} GB 内存 → 自动分配 $threads 推理线程\n" +
                brandPermissionTip()
            setTextColor(Color.parseColor("#BAE6FD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }
        hwCard.addView(deviceProfileTv)
        root.addView(hwCard)

        val stepCard = makeCard("① 启用与切换输入法")
        imeStatusTv = TextView(this).apply {
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, 0, dp(8f))
        }
        stepCard.addView(imeStatusTv)
        stepCard.addView(makeActionButton("第一步：在系统设置中勾选「轻言 CrispType」", "#2563EB") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        })
        stepCard.addView(makeActionButton("第二步：弹出输入法选择器切换为「轻言 CrispType」", "#0284C7") {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showInputMethodPicker()
        })
        root.addView(stepCard)

        val lexCard = makeCard("📚 双语词库管理 (内置 MIT/Apache 纯净词库 + 可选在线拉取雾凇)")
        lexiconStatusTv = TextView(this).apply {
            setTextColor(Color.parseColor("#A7F3D0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, 0, 0, dp(8f))
        }
        lexCard.addView(lexiconStatusTv)
        lexCard.addView(makeActionButton("🌐 一键在线拉取雾凇 (rime-ice) 22万+ 完整增强词库 (本机直连热更新)", "#059669") {
            lexiconStatusTv.text = "⏳ 正在准备本机直连拉取雾凇词库…"
            BilingualLexiconEngine.downloadOnlineRimeIceAsync(
                context = applicationContext,
                onProgress = { msg -> mainHandler.post { lexiconStatusTv.text = "⏳ $msg" } },
                onComplete = { ok, msg ->
                    mainHandler.post {
                        refreshStatuses()
                        if (!ok) lexiconStatusTv.text = "⚠️ $msg"
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    }
                }
            )
        })
        lexCard.addView(makeActionButton("🔄 恢复内置 19.0 万 MIT / Apache-2.0 纯净内置词库", "#334155") {
            val msg = BilingualLexiconEngine.resetToBuiltInLexicon(applicationContext)
            refreshStatuses()
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        })
        root.addView(lexCard)

        val voiceCard = makeCard("② 离线语音模型档位 & 智能动态省内存管理")
        modelStatusTv = TextView(this).apply {
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, 0, dp(6f))
        }
        voiceCard.addView(modelStatusTv)

        ttlStatusTv = TextView(this).apply {
            setTextColor(Color.parseColor("#A7F3D0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, dp(8f))
        }
        voiceCard.addView(ttlStatusTv)

        val ttlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        for ((mins, label) in listOf(1 to "闲置1分释放", 3 to "闲置3分释放(荐)", 10 to "闲置10分释放")) {
            ttlRow.addView(Button(this).apply {
                text = label
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                background = cardBg(if (prefs.idleUnloadMinutes == mins) "#059669" else "#334155")
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(4f)
                }
                setOnClickListener {
                    prefs.idleUnloadMinutes = mins
                    recreate()
                }
            })
        }
        voiceCard.addView(ttlRow)

        voiceCard.addView(makeActionButton("🎙️ 授予麦克风录音权限", "#0D9488") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1001)
            }
        })

        voiceCard.addView(makeActionButton("⬇️ 下载/切换【旗舰双语版 SenseVoiceSmall INT8】(~229MB, 荐8GB+机型)", "#2563EB") {
            prefs.asrModelTier = "sensevoice_229m"
            triggerDownload("sensevoice_229m")
        })

        voiceCard.addView(makeActionButton("⬇️ 下载/切换【轻量省运存版 Paraformer-Small INT8】(~79MB, 适配4-6GB老机型)", "#0284C7") {
            prefs.asrModelTier = "paraformer_79m"
            triggerDownload("paraformer_79m")
        })

        voiceCard.addView(makeActionButton("📂 从本地 Download/crisptype_models 离线导入", "#334155") {
            val (_, msg) = SherpaVoiceEngine.importFromDownloads(this)
            refreshStatuses()
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        })

        voiceCard.addView(makeActionButton("⚙️ 打开系统应用详情 (设置后台弹窗权限)", "#475569") {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
            }
            startActivity(intent)
        })
        root.addView(voiceCard)

        val optCard = makeCard("③ 双语输入、大屏适配 & 2026 新一代端侧小模型润色")
        optCard.addView(makeSwitchRow("中英文之间自动插入空格 (如: 小米 14 Pro)", prefs.autoSpaceCnEn) {
            prefs.autoSpaceCnEn = it
        })
        optCard.addView(makeSwitchRow("智能降权模糊音 (0.45× 权重防词库重码污染)", prefs.fuzzyPinyin) {
            prefs.fuzzyPinyin = it
        })
        optCard.addView(makeSwitchRow("自学习词频与上下文二元联想预测", prefs.userLearning) {
            prefs.userLearning = it
        })
        optCard.addView(makeSwitchRow("全面屏底部手势导航条自动避让 (全品牌通用)", prefs.hyperOsBottomInsetFix) {
            prefs.hyperOsBottomInsetFix = it
        })
        optCard.addView(makeSwitchRow("折叠屏展开态 / 平板 (sw600dp+) 键盘自动居中缩宽", prefs.foldableCenteredMode) {
            prefs.foldableCenteredMode = it
        })
        optCard.addView(makeSwitchRow("线性马达清脆按键振感", prefs.hapticFeedback) {
            prefs.hapticFeedback = it
        })
        optCard.addView(makeSwitchRow("语音 Tier-2 亚毫秒去语气词/口吃/口误 (呃/嗯/那个/就是说)", prefs.disfluencyCleanEnabled) {
            prefs.disfluencyCleanEnabled = it
        })
        optCard.addView(makeSwitchRow("可选 Tier-3 端侧/API 小模型深度润色 (默认关闭，开启后按需懒唤醒)", prefs.tier3SlmEnabled) {
            prefs.tier3SlmEnabled = it
        })
        optCard.addView(makeSwitchRow("Tier-3 智能短句免唤醒 (干净短句直接跳过大模型，省电省内存)", prefs.tier3SmartSkipShort) {
            prefs.tier3SmartSkipShort = it
        })

        optCard.addView(TextView(this).apply {
            text = "点击一键切换 2025–2026 新一代小模型预设 (自动注入 enable_thinking=false 零思考延迟)："
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(8f), 0, dp(4f))
        })

        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        for ((id, tag) in listOf(
            "qwen3.5-0.8b" to "Qwen3.5-0.8B (26首选)",
            "qwen3-0.6b" to "Qwen3-0.6B",
            "minicpm5-1b" to "MiniCPM5-1B"
        )) {
            presetRow.addView(Button(this).apply {
                text = tag
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                background = cardBg("#334155")
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(4f)
                }
                setOnClickListener {
                    prefs.tier3ModelName = id
                    modelNameInput.setText(id)
                    Toast.makeText(this@MainActivity, "已切换 Tier-3 模型为 $id", Toast.LENGTH_SHORT).show()
                }
            })
        }
        optCard.addView(presetRow)

        modelNameInput = EditText(this).apply {
            setText(prefs.tier3ModelName)
            hint = "模型名称 (默认 qwen3.5-0.8b)"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        optCard.addView(modelNameInput)

        val endpointInput = EditText(this).apply {
            setText(prefs.tier3EndpointUrl)
            hint = "Tier-3 接口 (本机 Termux/MNN 或局域网 Tailscale 地址)"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        optCard.addView(endpointInput)

        optCard.addView(makeActionButton("保存 Tier-3 模型与接口配置", "#334155") {
            prefs.tier3ModelName = modelNameInput.text.toString()
            prefs.tier3EndpointUrl = endpointInput.text.toString()
            Toast.makeText(this, "已保存 Tier-3 配置", Toast.LENGTH_SHORT).show()
        })

        optCard.addView(makeActionButton("📋 复制 llama-server 闲置3分钟自动休眠启动命令 (--sleep-idle-seconds 180)", "#475569") {
            val cmd = "llama-server -m Qwen3.5-0.8B-Q4_K_M.gguf --host 127.0.0.1 --port 8080 -t 4 -c 1024 --sleep-idle-seconds 180"
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("llama_lazy_cmd", cmd))
            Toast.makeText(this, "已复制带 --sleep-idle-seconds 180 自动休眠释放的启动命令", Toast.LENGTH_LONG).show()
        })
        root.addView(optCard)

        val testCard = makeCard("④ 实时双语打字 & 语音口癖净音沙盒")
        sandboxInput = EditText(this).apply {
            hint = "点击此处弹出轻言 CrispType 键盘测试：输入 xiaomi / zhongyingwenhunshu / rgzn / GitHub，或长按空格直接说话…"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            background = cardBg("#0F172A")
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        }
        testCard.addView(sandboxInput)

        disfluencyDemoTv = TextView(this).apply {
            setTextColor(Color.parseColor("#A7F3D0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(10f), 0, dp(4f))
        }
        testCard.addView(disfluencyDemoTv)

        testCard.addView(makeActionButton("🧪 一键实测 Tier-2 多义语气词消歧与口误自愈引擎", "#059669") {
            val samples = listOf(
                "呃，那个我今天在get up上看了一个开源的安卓输入法项目。呃，就是说嗯准备今天晚上deploy到我的小米14pro上面去试一下。",
                "嗯，我我我觉得吧呃那个你可以先把那个配置文件和API文档发给我。就是说呃这就是我们目前最需要的东西。",
                "我们约在周三啊，不对，周四下午3点开个code review会议吧，顺便把那个latency问题也fix掉。"
            )
            val t0 = System.nanoTime()
            val report = StringBuilder()
            for ((i, raw) in samples.withIndex()) {
                val cleaned = DisfluencyOptimizer.cleanTier2(raw, prefs.autoSpaceCnEn)
                report.append("【样张 ${i + 1}】\n原句: $raw\n净音: $cleaned\n\n")
            }
            val elapsedUs = (System.nanoTime() - t0) / 1000
            report.append("⚡ 3 组双语长句本地清洗总耗时: ${elapsedUs} μs")
            disfluencyDemoTv.text = report.toString()
        })
        root.addView(testCard)

        scroll.addView(root)
        return scroll
    }

    private fun triggerDownload(tier: String) {
        modelStatusTv.text = "⏳ 正在连接高速镜像下载离线语音模型…"
        SherpaVoiceEngine.downloadModelsAsync(
            context = applicationContext,
            tier = tier,
            onProgress = { msg -> mainHandler.post { modelStatusTv.text = "⏳ $msg" } },
            onComplete = { ok, msg ->
                mainHandler.post {
                    refreshStatuses()
                    modelStatusTv.text = if (ok) "✅ $msg" else "⚠️ $msg"
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }
        )
    }

    private fun refreshStatuses() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val enabled = imm?.enabledInputMethodList?.any { it.packageName == packageName } == true
        imeStatusTv.text = if (enabled) {
            "✅ 系统已启用轻言 CrispType（可点击按钮二直接切换）"
        } else {
            "⚠️ 尚未在系统设置中勾选轻言 CrispType，请先点击按钮一启用"
        }

        val micGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        } else true

        val curTier = prefs.asrModelTier
        val tierLabel = if (curTier == "paraformer_79m") "Paraformer-Small (79MB 轻量版)" else "SenseVoiceSmall INT8 (229MB 旗舰双语版)"
        val modelsOk = voiceEngine.areModelsReady(curTier)

        modelStatusTv.text = buildString {
            append(if (micGranted) "✅ 麦克风权限：已授权\n" else "⚠️ 麦克风权限：未授权\n")
            append("当前选用档位：$tierLabel\n")
            append(
                if (modelsOk) "✅ 模型文件已就绪 (按下语音键开口说话时同步后台预热，零冷启动等待)"
                else "⚠️ 当前档位模型未下载 (内置 19.0 万纯净双语词库可直接离线打字)"
            )
        }

        lexiconStatusTv.text = BilingualLexiconEngine.getOverlayStatus(this).second

        ttlStatusTv.text = "💡 动态内存策略：仅打字时语音引擎 0 MB 占用；语音用完闲置 ${prefs.idleUnloadMinutes} 分钟或系统内存吃紧 (onTrimMemory) 时自动释放 ~300 MB 原生堆内存。"
    }

    private fun makeCard(title: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#1E293B")
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14f) }
            addView(TextView(this@MainActivity).apply {
                text = title
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, 0, 0, dp(10f))
            })
        }

    private fun makeActionButton(label: String, bgHex: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = cardBg(bgHex)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6f) }
            setOnClickListener { onClick() }
        }

    private fun makeSwitchRow(label: String, initial: Boolean, onToggle: (Boolean) -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6f), 0, dp(6f))
            addView(TextView(this@MainActivity).apply {
                text = label
                setTextColor(Color.parseColor("#E2E8F0"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(Switch(this@MainActivity).apply {
                isChecked = initial
                setOnCheckedChangeListener { _, checked -> onToggle(checked) }
            })
        }
}
