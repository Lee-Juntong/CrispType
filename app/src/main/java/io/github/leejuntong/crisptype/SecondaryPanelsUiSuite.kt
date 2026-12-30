// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.ExtractedTextRequest
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * CrispType (轻言) v2.2.0 — Cohesive Bento & Floating Studio Secondary Panels Suite:
 * 1. 3x2 Zero-Duplicate Bento Quick Controls (`buildQuickToolboxPanelView`)
 * 2. Symmetric 3-Column Orthogonal Cross Cursor Pad (`buildCursorEditPanelView`)
 * 3. Elevated Card Quick Phrases (`buildQuickPhrasePanelView`)
 * 4. Tactile 4-Column Candidate Grid (`buildExpandedCandidateGridPanelView`)
 * 5. 3-Zone Ergonomic Split Numpad + Quick Symbol Rail (`buildNumberSymPanelView`)
 * 6. Borderless Floating Emoji & Sticker-Capsule Kaomoji Studio (`buildEmojiSymPanelView`)
 * 7. Badge-Pinned Card Clipboard & Elevated Live Voice Studio (`buildClipboardPanelView`, `buildVoiceDictationPanelView`)
 */

internal fun CrispTypeInputMethodService.buildQuickToolboxPanelView(): View {
    val outer = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        setPadding(dp(8f), dp(4f), dp(8f), dp(5f))
    }

    val header = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4f), 0, dp(2f), dp(4f))
    }
    header.addView(TextView(this).apply {
        text = "快捷控制"
        setTextColor(txtPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(13.5f))
        typeface = boldMediumTypeface
    })
    header.addView(TextView(this).apply {
        val schemaTitle = ShuangpinSchema.fromId(prefs.shuangpinSchemaId).displayName
        text = "  ·  $schemaTitle"
        setTextColor(txtSecondary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(12f))
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    header.addView(makeHeaderPillButton("ABC 键盘", accent = false) {
        panelMode = CrispTypeInputMethodService.PanelMode.ALPHA_26
        renderActivePanel()
    })
    outer.addView(header)

    data class BentoItem(
        val icon: ToolbarIconView.Icon,
        val title: String,
        val subtitle: String,
        val active: Boolean = false,
        val badge: String = "",
        val action: () -> Unit
    )

    val tradActive = prefs.traditionalChinese
    val numRowActive = prefs.showNumberRow
    val oneHandSub = when (prefs.oneHandedMode) {
        1 -> "当前：靠左单手"
        2 -> "当前：靠右单手"
        else -> "双手标准宽度"
    }

    val row1Items = listOf(
        BentoItem(
            icon = ToolbarIconView.Icon.QUICK_PHRASE,
            title = "常用短语",
            subtitle = "快捷短语 · 时间宏"
        ) {
            panelMode = CrispTypeInputMethodService.PanelMode.QUICK_PHRASE
            renderActivePanel()
        },
        BentoItem(
            icon = ToolbarIconView.Icon.TRAD_HAN,
            title = "简繁切换",
            subtitle = if (tradActive) "当前：繁体输出" else "当前：简体输出",
            active = tradActive,
            badge = if (tradActive) "繁" else "简"
        ) {
            prefs.traditionalChinese = !prefs.traditionalChinese
            renderActivePanel()
        },
        BentoItem(
            icon = ToolbarIconView.Icon.NUM_ROW_123,
            title = "数字专行",
            subtitle = if (numRowActive) "已开启五排数字" else "标准四排紧凑",
            active = numRowActive
        ) {
            prefs.showNumberRow = !prefs.showNumberRow
            panelMode = CrispTypeInputMethodService.PanelMode.ALPHA_26
            rebuildAllViews()
        }
    )

    val row2Items = listOf(
        BentoItem(
            icon = ToolbarIconView.Icon.ONE_HANDED,
            title = "单手模式",
            subtitle = oneHandSub,
            active = prefs.oneHandedMode != 0
        ) {
            cycleOneHandedModeFromButton()
        },
        BentoItem(
            icon = ToolbarIconView.Icon.VOICE_MIC,
            title = "语音听写",
            subtitle = "端侧离线 · 免提连续"
        ) {
            panelMode = CrispTypeInputMethodService.PanelMode.VOICE
            renderActivePanel()
            startVoiceDictation()
        },
        BentoItem(
            icon = ToolbarIconView.Icon.SETTINGS_SLIDERS,
            title = "键盘设置",
            subtitle = "双拼 · 词库 · 震感"
        ) {
            runCatching {
                val intent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                startActivity(intent)
            }
        }
    )

    fun buildBentoRow(items: List<BentoItem>): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        for (item in items) {
            val baseFill = if (item.active) bgAccentSoft else bgKeyAlpha
            val borderCol = if (item.active) bgAccent else panelBorderColor()
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                background = pressableSurfaceBg(baseFill, radiusDp = 14f, strokeColor = borderCol)
                setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    setMargins(dp(3.5f), dp(3.5f), dp(3.5f), dp(3.5f))
                }
                setOnClickListener {
                    vibrateTick()
                    item.action()
                }
            }
            card.addView(ToolbarIconView(
                context = this,
                icon = item.icon,
                isActive = item.active,
                isDarkTheme = isDarkTheme,
                badgeText = item.badge
            ).apply {
                isClickable = false
                isDuplicateParentStateEnabled = true
                layoutParams = LinearLayout.LayoutParams(dp(32f), dp(30f))
            })
            card.addView(TextView(this).apply {
                text = item.title
                gravity = Gravity.CENTER
                maxLines = 1
                typeface = boldMediumTypeface
                setTextColor(if (item.active) bgAccent else txtPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(13f))
                setPadding(0, dp(3f), 0, 0)
            })
            card.addView(TextView(this).apply {
                text = item.subtitle
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(if (item.active) bgAccent else txtSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(10.5f))
                setPadding(0, dp(1f), 0, 0)
            })
            row.addView(card)
        }
        return row
    }

    val gridWrap = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        weightSum = 2f
    }
    gridWrap.addView(buildBentoRow(row1Items))
    gridWrap.addView(buildBentoRow(row2Items))
    outer.addView(gridWrap)
    return outer
}

internal fun CrispTypeInputMethodService.buildCursorEditPanelView(): View {
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        isMotionEventSplittingEnabled = true
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        setPadding(dp(5f), dp(3f), dp(5f), dp(3f))
    }

    fun makeCol(weight: Float): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        isMotionEventSplittingEnabled = true
        weightSum = 4f
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight)
    }

    fun wrapRowCell(child: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        addView(child)
    }

    fun makeRepeatArrowBtn(label: String, keyCode: Int, weight: Float): TextView {
        val btn = makeKeyButton(label, weight = weight, isFunc = false, customSp = 21f) {}
        val repeat = object : Runnable {
            override fun run() {
                vibrateTick()
                sendCursorDpadKey(keyCode, select = isCursorSelectActive)
                mainHandler.postDelayed(this, 58L)
            }
        }
        btn.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    vibrateTick()
                    sendCursorDpadKey(keyCode, select = isCursorSelectActive)
                    mainHandler.postDelayed(repeat, 300L)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    mainHandler.removeCallbacks(repeat)
                    true
                }
                else -> false
            }
        }
        return btn
    }

    // Left Navigation Column: 全选 / 行首 / 行尾 / ABC
    val leftCol = makeCol(1.05f)
    leftCol.addView(wrapRowCell(makeKeyButton("全选", weight = 1f, isFunc = true, customSp = 14f) {
        currentInputConnection?.performContextMenuAction(android.R.id.selectAll)
    }))
    leftCol.addView(wrapRowCell(makeKeyButton("行首", weight = 1f, isFunc = true, customSp = 14f) {
        sendCursorDpadKey(KeyEvent.KEYCODE_MOVE_HOME, select = isCursorSelectActive)
    }))
    leftCol.addView(wrapRowCell(makeKeyButton("行尾", weight = 1f, isFunc = true, customSp = 14f) {
        sendCursorDpadKey(KeyEvent.KEYCODE_MOVE_END, select = isCursorSelectActive)
    }))
    leftCol.addView(wrapRowCell(makeKeyButton("ABC", weight = 1f, isFunc = true, customSp = 14.5f) {
        isCursorSelectActive = false
        panelMode = CrispTypeInputMethodService.PanelMode.ALPHA_26
        renderActivePanel()
    }))

    // Center True Symmetric Orthogonal Cross D-Pad
    val centerCol = makeCol(2.90f)
    val cRow1 = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
    }
    cRow1.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f) })
    cRow1.addView(makeRepeatArrowBtn("↑", KeyEvent.KEYCODE_DPAD_UP, weight = 1.05f))
    cRow1.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f) })
    centerCol.addView(cRow1)

    val cRow2 = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
    }
    cRow2.addView(makeRepeatArrowBtn("←", KeyEvent.KEYCODE_DPAD_LEFT, weight = 1f))
    cRow2.addView(makeKeyButton(
        label = if (isCursorSelectActive) "选择中" else "选择",
        weight = 1.05f,
        isFunc = !isCursorSelectActive,
        highlight = isCursorSelectActive,
        customSp = 14f
    ) {
        isCursorSelectActive = !isCursorSelectActive
        renderActivePanel()
    })
    cRow2.addView(makeRepeatArrowBtn("→", KeyEvent.KEYCODE_DPAD_RIGHT, weight = 1f))
    centerCol.addView(cRow2)

    val cRow3 = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
    }
    cRow3.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f) })
    cRow3.addView(makeRepeatArrowBtn("↓", KeyEvent.KEYCODE_DPAD_DOWN, weight = 1.05f))
    cRow3.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f) })
    centerCol.addView(cRow3)

    val cRow4 = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
    }
    cRow4.addView(makeKeyButton("空格", weight = 1.8f, isFunc = false, customSp = 14f) {
        currentInputConnection?.commitText(" ", 1)
    })
    cRow4.addView(makeKeyButton("回车", weight = 1.25f, isFunc = true, customSp = 14f) {
        onEnterPressed()
    })
    centerCol.addView(cRow4)

    // Right Edit Actions Column: 复制 / 剪切 / 粘贴 / ⌫
    val rightCol = makeCol(1.05f)
    rightCol.addView(wrapRowCell(makeKeyButton("复制", weight = 1f, isFunc = true, customSp = 14f) {
        currentInputConnection?.performContextMenuAction(android.R.id.copy)
        isCursorSelectActive = false
        renderActivePanel()
    }))
    rightCol.addView(wrapRowCell(makeKeyButton("剪切", weight = 1f, isFunc = true, customSp = 14f) {
        currentInputConnection?.performContextMenuAction(android.R.id.cut)
        isCursorSelectActive = false
        renderActivePanel()
    }))
    rightCol.addView(wrapRowCell(makeKeyButton("粘贴", weight = 1f, isFunc = true, customSp = 14f) {
        val pasted = currentInputConnection?.performContextMenuAction(android.R.id.paste) ?: false
        if (!pasted) {
            val topClip = clipboardMgr.getItems().firstOrNull()?.text
            if (!topClip.isNullOrEmpty()) commitDirectText(topClip, bypassAutoSpace = true)
        }
    }))
    rightCol.addView(wrapRowCell(attachRepeatingBackspace(makeKeyButton("⌫", weight = 1f, isFunc = true, customSp = 18.5f) {
        onBackspacePressed()
    })))

    root.addView(leftCol)
    root.addView(centerCol)
    root.addView(rightCol)
    return root
}

internal fun CrispTypeInputMethodService.buildQuickPhrasePanelView(): View {
    val outer = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
    }

    val header = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2f), 0, dp(2f), dp(4f))
    }
    header.addView(TextView(this).apply {
        text = "常用短语"
        typeface = boldMediumTypeface
        setTextColor(txtPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(13.5f))
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    header.addView(makeHeaderPillButton("+ 收藏当前", accent = true) {
        val selected = currentInputConnection?.getSelectedText(0)?.toString()?.trim()
        val latestClip = clipboardMgr.getItems().firstOrNull()?.text?.trim()
        val currentLine = currentInputConnection?.getExtractedText(ExtractedTextRequest(), 0)?.text?.toString()?.trim()
        val candidatePhrase = when {
            !selected.isNullOrEmpty() -> selected
            !currentLine.isNullOrEmpty() && currentLine.length <= 60 -> currentLine
            !latestClip.isNullOrEmpty() -> latestClip
            else -> ""
        }
        if (candidatePhrase.isNotEmpty()) {
            phraseMgr.addPhrase(candidatePhrase)
            Toast.makeText(this, "已加入常用短语", Toast.LENGTH_SHORT).show()
            renderActivePanel()
        } else {
            Toast.makeText(this, "可先在输入框选中或复制文字再点收藏", Toast.LENGTH_SHORT).show()
        }
    }.apply {
        (layoutParams as? LinearLayout.LayoutParams)?.marginEnd = dp(6f)
    })
    header.addView(makeHeaderPillButton("ABC 键盘", accent = false) {
        panelMode = CrispTypeInputMethodService.PanelMode.ALPHA_26
        renderActivePanel()
    })
    outer.addView(header)

    val dtRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, 0, 0, dp(4f))
    }
    for ((chipLabel, insertVal) in phraseMgr.dynamicDateTimeSnippets()) {
        dtRow.addView(TextView(this).apply {
            text = chipLabel
            gravity = Gravity.CENTER
            setTextColor(bgAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(12.5f))
            typeface = boldMediumTypeface
            background = pressableSurfaceBg(bgAccentSoft, radiusDp = 10f, strokeColor = Color.TRANSPARENT)
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(2f), 0, dp(2f), 0)
            }
            setOnClickListener {
                vibrateTick()
                commitDirectText(insertVal, bypassAutoSpace = true)
            }
        })
    }
    outer.addView(dtRow)

    val scroll = ScrollView(this).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
    }
    val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val phrases = phraseMgr.getPhrases()
    if (phrases.isEmpty()) {
        list.addView(TextView(this).apply {
            text = "暂无常用短语 · 点击右上角「+ 收藏当前」即可快速保存"
            gravity = Gravity.CENTER
            setTextColor(txtSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(13f))
            background = roundedBg(bgKeyAlpha, 12.5f, strokeColor = panelBorderColor())
            setPadding(dp(14f), dp(22f), dp(14f), dp(22f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6f) }
        })
    } else {
        for (phrase in phrases) {
            val itemRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                background = pressableSurfaceBg(bgKeyAlpha, radiusDp = 12.5f, strokeColor = panelBorderColor())
                setPadding(dp(12f), dp(8.5f), dp(8f), dp(8.5f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4.5f) }
                setOnClickListener {
                    vibrateTick()
                    commitDirectText(maybeTraditional(phrase), bypassAutoSpace = true)
                }
            }
            itemRow.addView(TextView(this).apply {
                text = phrase
                setTextColor(txtPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(14.5f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            itemRow.addView(TextView(this).apply {
                text = "删除"
                setTextColor(txtSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(11.5f))
                background = pressableSurfaceBg(bgKeyFunc, radiusDp = 8f, strokeColor = Color.TRANSPARENT)
                setPadding(dp(8f), dp(3.5f), dp(8f), dp(3.5f))
                setOnClickListener {
                    vibrateTick()
                    phraseMgr.removePhrase(phrase)
                    renderActivePanel()
                }
            })
            list.addView(itemRow)
        }
    }
    scroll.addView(list)
    outer.addView(scroll)
    return outer
}

internal fun CrispTypeInputMethodService.buildExpandedCandidateGridPanelView(): View {
    val outer = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        setPadding(dp(5f), dp(2f), dp(5f), dp(3f))
    }
    val scroll = ScrollView(this).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
    }
    val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    for (rowItems in currentCandidates.chunked(4)) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46f))
            setPadding(0, dp(1.5f), 0, dp(1.5f))
        }
        for (cand in rowItems) {
            val disp = maybeTraditional(cand.text)
            val adaptiveSp = when {
                disp.length <= 2 -> 18.5f
                disp.length <= 4 -> 15.5f
                disp.length <= 6 -> 13.5f
                else -> 12.0f
            }
            row.addView(makeKeyButton(disp, weight = 1f, isFunc = false, customSp = adaptiveSp) {
                selectCandidate(cand)
            }.apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setOnLongClickListener { anchor ->
                    val qKey = composingBuffer.toString()
                    if (qKey.isNotEmpty()) {
                        vibrateTick(strong = true, sourceView = anchor)
                        candOverrides.showCandidateActionPopup(
                            anchorView = anchor,
                            isDarkTheme = isDarkTheme,
                            queryKey = qKey,
                            word = cand.text,
                            onPinToggled = { refreshCandidates(updateEditorComposing = false) },
                            onDeleted = { refreshCandidates(updateEditorComposing = false) },
                            onUndoRequested = {
                                candOverrides.undoLastSuppress()
                                refreshCandidates(updateEditorComposing = false)
                            }
                        )
                        true
                    } else false
                }
            })
        }
        repeat(4 - rowItems.size) {
            row.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            })
        }
        grid.addView(row)
    }
    scroll.addView(grid)
    outer.addView(scroll)

    val bottomRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42f))
    }
    bottomRow.addView(makeKeyButton("收起候选 ▲", weight = 2.1f, isFunc = true, customSp = 14f) {
        panelMode = CrispTypeInputMethodService.PanelMode.ALPHA_26
        expandCandBtn?.invalidate()
        renderActivePanel()
    })
    bottomRow.addView(attachRepeatingBackspace(makeKeyButton("⌫ 退格", weight = 1f, isFunc = true, customSp = 14f) {
        onBackspacePressed()
    }))
    outer.addView(bottomRow)
    return outer
}

internal fun CrispTypeInputMethodService.buildNumberSymPanelView(): View {
    val inputCls = (currentInputEditorInfo?.inputType ?: 0) and InputType.TYPE_MASK_CLASS
    val isPhoneField = (inputCls == InputType.TYPE_CLASS_PHONE)

    val root = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        isMotionEventSplittingEnabled = true
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        setPadding(dp(4f), dp(2f), dp(4f), dp(2f))
    }

    // Zone 1 (Left): Vertically Scrollable Quick-Symbol Rail + Pinned Bottom-Left `ABC`
    val leftZone = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.06f)
    }
    val railScroll = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 3f)
    }
    val railList = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
    }
    val quickSymbols = if (isPhoneField) {
        listOf("+", "-", "*", "#", "(", ")", ";", ",")
    } else if (isBilingualChineseActive()) {
        listOf("+", "-", "*", "/", "=", "%", "@", "#", "：", "（", "）", "￥", "$", "_")
    } else {
        listOf("+", "-", "*", "/", "=", "%", "@", "#", ":", "(", ")", "$", "&", "_")
    }
    for (sym in quickSymbols) {
        railList.addView(TextView(this).apply {
            text = sym
            gravity = Gravity.CENTER
            typeface = boldMediumTypeface
            setTextColor(txtPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(17.5f))
            background = pressableSurfaceBg(bgKeyFunc, radiusDp = 10f, strokeColor = panelBorderColor())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(41f)).apply {
                setMargins(dp(2.5f), dp(1.5f), dp(2.5f), dp(1.5f))
            }
            setOnClickListener {
                vibrateTick()
                onNumberOrMathDigitTapped(sym)
            }
        })
    }
    railScroll.addView(railList)
    leftZone.addView(railScroll)

    val abcWrap = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
    }
    abcWrap.addView(makeKeyButton("ABC", weight = 1f, isFunc = true, customSp = 15f) {
        panelMode = CrispTypeInputMethodService.PanelMode.ALPHA_26
        renderActivePanel()
    })
    leftZone.addView(abcWrap)

    // Zone 2 (Center): Crisp 3x4 Large Tactile Numpad
    val centerZone = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        isMotionEventSplittingEnabled = true
        weightSum = 4f
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 3.24f)
    }
    val numRows = arrayOf(
        arrayOf("1", "2", "3"),
        arrayOf("4", "5", "6"),
        arrayOf("7", "8", "9"),
        if (isPhoneField) arrayOf("*", "0", "#") else arrayOf(",", "0", ".")
    )
    for (r in numRows) {
        val rowView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isMotionEventSplittingEnabled = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        for (digit in r) {
            val isAux = (digit == "," || digit == "." || digit == "*" || digit == "#")
            rowView.addView(makeKeyButton(
                label = digit,
                weight = 1f,
                isFunc = false,
                customSp = if (isAux) 20f else 22.5f
            ) {
                onNumberOrMathDigitTapped(digit)
            })
        }
        centerZone.addView(rowView)
    }

    // Zone 3 (Right): Action Column (`⌫` / `空格` / `#+=` / `↵`)
    val rightZone = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        weightSum = 4f
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.12f)
    }
    fun wrapAction(v: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        addView(v)
    }
    rightZone.addView(wrapAction(attachRepeatingBackspace(makeKeyButton("⌫", weight = 1f, isFunc = true, customSp = 19f) {
        onBackspacePressed()
    })))
    rightZone.addView(wrapAction(makeKeyButton("空格", weight = 1f, isFunc = true, customSp = 13.5f) {
        currentInputConnection?.commitText(" ", 1)
    }))
    rightZone.addView(wrapAction(makeKeyButton("#+=", weight = 1f, isFunc = true, customSp = 14f) {
        symDrawerMode = EmojiAndKaomojiSuite.DrawerMode.SYMBOLS
        activeSymbolCategoryIdx = if (isBilingualChineseActive()) 0 else 1
        panelMode = CrispTypeInputMethodService.PanelMode.EMOJI_SYM
        renderActivePanel()
    }))
    val (enterLabel, enterBlue) = resolveEnterActionAppearance()
    val enterDisp = if (enterLabel.isNotEmpty()) enterLabel else "↵"
    rightZone.addView(wrapAction(makeKeyButton(
        label = enterDisp,
        weight = 1f,
        isFunc = !enterBlue,
        highlight = enterBlue,
        customSp = if (enterLabel.isNotEmpty()) 14.5f else 20f
    ) {
        onEnterPressed()
    }))

    root.addView(leftZone)
    root.addView(centerZone)
    root.addView(rightZone)
    return root
}

internal fun CrispTypeInputMethodService.buildEmojiSymPanelView(): View {
    val outer = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        setPadding(dp(5f), dp(2f), dp(5f), dp(2f))
    }

    val modeCategories: List<EmojiAndKaomojiSuite.ItemCategory> = when (symDrawerMode) {
        EmojiAndKaomojiSuite.DrawerMode.EMOJI -> {
            val recent = EmojiAndKaomojiSuite.ItemCategory(
                id = "recent_emoji",
                title = "最近",
                defaultColumns = 7,
                items = EmojiAndKaomojiSuite.getRecentEmojis(this)
            )
            listOf(recent) + EmojiAndKaomojiSuite.EMOJI_CATEGORIES
        }
        EmojiAndKaomojiSuite.DrawerMode.KAOMOJI -> {
            val recent = EmojiAndKaomojiSuite.ItemCategory(
                id = "recent_kaomoji",
                title = "最近",
                defaultColumns = 3,
                items = EmojiAndKaomojiSuite.getRecentKaomojis(this)
            )
            listOf(recent) + EmojiAndKaomojiSuite.KAOMOJI_CATEGORIES
        }
        EmojiAndKaomojiSuite.DrawerMode.SYMBOLS -> {
            symbolCategoriesForDrawer()
        }
    }

    val currentCatIdx = when (symDrawerMode) {
        EmojiAndKaomojiSuite.DrawerMode.EMOJI -> activeEmojiCategoryIdx.coerceIn(0, modeCategories.lastIndex)
        EmojiAndKaomojiSuite.DrawerMode.KAOMOJI -> activeKaomojiCategoryIdx.coerceIn(0, modeCategories.lastIndex)
        EmojiAndKaomojiSuite.DrawerMode.SYMBOLS -> activeSymbolCategoryIdx.coerceIn(0, modeCategories.lastIndex)
    }

    // Single Sleek 31dp Top Category Pill Bar (eliminates stacked double header, +35% taller grid viewport!)
    val tabScroll = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(31f))
    }
    val tabRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2f), 0, dp(2f), 0)
    }
    for ((idx, cat) in modeCategories.withIndex()) {
        val active = idx == currentCatIdx
        tabRow.addView(TextView(this).apply {
            text = cat.title
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(12.8f))
            typeface = if (active) boldMediumTypeface else Typeface.DEFAULT
            setTextColor(if (active) bgAccent else txtSecondary)
            background = if (active) {
                roundedBg(bgAccentSoft, 100f)
            } else {
                pressableSurfaceBg(Color.TRANSPARENT, radiusDp = 100f, strokeColor = Color.TRANSPARENT)
            }
            setPadding(dp(11.5f), dp(3.5f), dp(11.5f), dp(3.5f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(3f) }
            setOnClickListener {
                vibrateTick()
                when (symDrawerMode) {
                    EmojiAndKaomojiSuite.DrawerMode.EMOJI -> activeEmojiCategoryIdx = idx
                    EmojiAndKaomojiSuite.DrawerMode.KAOMOJI -> activeKaomojiCategoryIdx = idx
                    EmojiAndKaomojiSuite.DrawerMode.SYMBOLS -> activeSymbolCategoryIdx = idx
                }
                renderActivePanel()
            }
        })
    }
    tabScroll.addView(tabRow)
    outer.addView(tabScroll)

    // Main Expressive Grid Viewport
    val activeCat = modeCategories[currentCatIdx]
    val gridScroll = ScrollView(this).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
    }
    val gridWrap = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(2f), 0, dp(2f))
    }

    val rowChunks: List<Pair<Int, List<String>>> = if (symDrawerMode == EmojiAndKaomojiSuite.DrawerMode.KAOMOJI) {
        EmojiAndKaomojiSuite.chunkKaomojiRows(activeCat.items, activeCat.defaultColumns).map { chunk ->
            val targetCols = if (chunk.any { it.length >= 12 }) 2 else activeCat.defaultColumns
            targetCols to chunk
        }
    } else {
        activeCat.items.chunked(activeCat.defaultColumns).map { activeCat.defaultColumns to it }
    }

    val rowHeightDp = when (symDrawerMode) {
        EmojiAndKaomojiSuite.DrawerMode.EMOJI -> 45f
        EmojiAndKaomojiSuite.DrawerMode.KAOMOJI -> 42f
        EmojiAndKaomojiSuite.DrawerMode.SYMBOLS -> 43f
    }

    for ((cols, chunk) in rowChunks) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(rowHeightDp))
            setPadding(0, dp(1.5f), 0, dp(1.5f))
        }
        for (sym in chunk) {
            when (symDrawerMode) {
                EmojiAndKaomojiSuite.DrawerMode.EMOJI -> {
                    // Borderless floating 23.2sp Emoji glyph with soft press halo (zero heavy keycap boxes!)
                    row.addView(TextView(this).apply {
                        text = sym
                        gravity = Gravity.CENTER
                        setTextColor(txtPrimary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(23.2f))
                        background = pressableSurfaceBg(Color.TRANSPARENT, radiusDp = 11f, strokeColor = Color.TRANSPARENT)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                            setMargins(dp(1f), 0, dp(1f), 0)
                        }
                        setOnClickListener {
                            vibrateTick()
                            commitDirectText(sym, bypassAutoSpace = true)
                            EmojiAndKaomojiSuite.recordEmojiUsed(this@buildEmojiSymPanelView, sym, isSessionIncognito)
                        }
                    })
                }
                EmojiAndKaomojiSuite.DrawerMode.KAOMOJI -> {
                    val kaoSp = when {
                        sym.length <= 7 -> 14.5f
                        sym.length <= 11 -> 13.0f
                        sym.length <= 16 -> 11.8f
                        else -> 10.8f
                    }
                    row.addView(TextView(this).apply {
                        text = sym
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(txtPrimary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(kaoSp))
                        background = pressableSurfaceBg(bgKeyAlpha, radiusDp = 12f, strokeColor = panelBorderColor())
                        setPadding(dp(4f), 0, dp(4f), 0)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                            setMargins(dp(2.5f), dp(1f), dp(2.5f), dp(1f))
                        }
                        setOnClickListener {
                            vibrateTick()
                            commitDirectText(sym, bypassAutoSpace = true)
                            EmojiAndKaomojiSuite.recordKaomojiUsed(this@buildEmojiSymPanelView, sym, isSessionIncognito)
                        }
                    })
                }
                EmojiAndKaomojiSuite.DrawerMode.SYMBOLS -> {
                    row.addView(makeKeyButton(sym, weight = 1f, isFunc = false) {
                        commitDirectText(sym, bypassAutoSpace = true)
                        if (isPairedAutoCenterSymbol(sym)) {
                            moveCursorBy(-1, select = false)
                        }
                    })
                }
            }
        }
        repeat((cols - chunk.size).coerceAtLeast(0)) {
            row.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            })
        }
        gridWrap.addView(row)
    }
    gridScroll.addView(gridWrap)
    outer.addView(gridScroll)

    // Unified 40dp Bottom Studio Dock: [ABC] | [😊 表情 · 颜文字 · # 符号] | [123] | [⌫]
    val bottomDock = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40f)).apply {
            topMargin = dp(1.5f)
        }
    }
    bottomDock.addView(makeKeyButton("ABC", weight = 0.92f, isFunc = true, customSp = 14f) {
        panelMode = CrispTypeInputMethodService.PanelMode.ALPHA_26
        renderActivePanel()
    })

    val segCapsule = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = roundedBg(bgKeyFunc, 11f, strokeColor = panelBorderColor())
        setPadding(dp(2f), dp(2f), dp(2f), dp(2f))
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 2.95f).apply {
            setMargins(dp(3f), dp(1.5f), dp(3f), dp(1.5f))
        }
    }
    for (m in EmojiAndKaomojiSuite.DrawerMode.values()) {
        val active = (m == symDrawerMode)
        segCapsule.addView(TextView(this).apply {
            text = m.pillTitle
            gravity = Gravity.CENTER
            maxLines = 1
            typeface = if (active) boldMediumTypeface else Typeface.DEFAULT
            setTextColor(if (active) bgAccent else txtSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(12.2f))
            background = if (active) {
                roundedBg(bgKeyAlpha, 9f)
            } else {
                Color.TRANSPARENT.let { roundedBg(it, 9f) }
            }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            setOnClickListener {
                if (symDrawerMode != m) {
                    vibrateTick()
                    symDrawerMode = m
                    EmojiAndKaomojiSuite.saveLastExpressiveMode(this@buildEmojiSymPanelView, m)
                    renderActivePanel()
                }
            }
        })
    }
    bottomDock.addView(segCapsule)

    bottomDock.addView(makeKeyButton("123", weight = 0.85f, isFunc = true, customSp = 14f) {
        panelMode = CrispTypeInputMethodService.PanelMode.NUMBER_SYM
        renderActivePanel()
    })
    bottomDock.addView(attachRepeatingBackspace(makeKeyButton("⌫", weight = 0.88f, isFunc = true, customSp = 18f) {
        onBackspacePressed()
    }))
    outer.addView(bottomDock)
    return outer
}

internal fun CrispTypeInputMethodService.buildClipboardPanelView(): View {
    val outer = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
    }

    val clips = clipboardMgr.getItems()
    val header = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2f), 0, dp(2f), dp(4f))
    }
    header.addView(TextView(this).apply {
        text = "剪贴板"
        typeface = boldMediumTypeface
        setTextColor(txtPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(13.5f))
    })
    header.addView(TextView(this).apply {
        text = if (clips.isEmpty()) "  ·  端侧自动暂存" else "  ·  点击粘贴 · 长按置顶"
        setTextColor(txtSecondary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(11.8f))
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    if (clips.any { !it.pinned }) {
        header.addView(makeHeaderPillButton("清空未置顶", accent = true) {
            clipboardMgr.clearUnpinned()
            renderActivePanel()
        }.apply {
            (layoutParams as? LinearLayout.LayoutParams)?.marginEnd = dp(6f)
        })
    }
    header.addView(makeHeaderPillButton("ABC 键盘", accent = false) {
        panelMode = CrispTypeInputMethodService.PanelMode.ALPHA_26
        renderActivePanel()
    })
    outer.addView(header)

    val scroll = ScrollView(this).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
    }
    val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    if (clips.isEmpty()) {
        val emptyCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = roundedBg(bgKeyAlpha, 14f, strokeColor = panelBorderColor())
            setPadding(dp(16f), dp(24f), dp(16f), dp(24f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8f) }
        }
        emptyCard.addView(TextView(this).apply {
            text = "暂无剪贴板记录"
            typeface = boldMediumTypeface
            setTextColor(txtPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(14f))
        })
        emptyCard.addView(TextView(this).apply {
            text = "复制文字或验证码后将自动收纳于此（密码与敏感字段自动跳过）"
            gravity = Gravity.CENTER
            setTextColor(txtSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(11.8f))
            setPadding(0, dp(5f), 0, 0)
        })
        list.addView(emptyCard)
    } else {
        for (item in clips) {
            val borderCol = if (item.pinned) bgAccent else panelBorderColor()
            val itemRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                background = pressableSurfaceBg(bgKeyAlpha, radiusDp = 12.5f, strokeColor = borderCol)
                setPadding(dp(11f), dp(8.5f), dp(8f), dp(8.5f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4.5f) }
                setOnClickListener {
                    vibrateTick()
                    commitDirectText(item.text, bypassAutoSpace = true)
                }
                setOnLongClickListener {
                    vibrateTick(strong = true)
                    clipboardMgr.togglePin(item.text)
                    renderActivePanel()
                    true
                }
            }
            if (item.pinned) {
                itemRow.addView(TextView(this).apply {
                    text = "置顶"
                    typeface = boldMediumTypeface
                    setTextColor(bgAccent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(10.5f))
                    background = roundedBg(bgAccentSoft, 6f)
                    setPadding(dp(5.5f), dp(2f), dp(5.5f), dp(2f))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(7f) }
                })
            }
            itemRow.addView(TextView(this).apply {
                text = item.text.replace('\n', ' ').take(96)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(txtPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(14.2f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            itemRow.addView(TextView(this).apply {
                text = "+短语"
                typeface = boldMediumTypeface
                setTextColor(bgAccent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(11.2f))
                background = pressableSurfaceBg(bgAccentSoft, radiusDp = 8f, strokeColor = Color.TRANSPARENT)
                setPadding(dp(7.5f), dp(4f), dp(7.5f), dp(4f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(6f) }
                setOnClickListener {
                    vibrateTick()
                    phraseMgr.addPhrase(item.text)
                    Toast.makeText(this@buildClipboardPanelView, "已转存至常用短语", Toast.LENGTH_SHORT).show()
                }
            })
            list.addView(itemRow)
        }
    }
    scroll.addView(list)
    outer.addView(scroll)
    return outer
}

internal fun CrispTypeInputMethodService.buildVoiceDictationPanelView(): View {
    val outer = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        setPadding(dp(10f), dp(5f), dp(10f), dp(6f))
    }

    val curOpt = ImePrefs.ASR_MODEL_OPTIONS.firstOrNull { it.id == prefs.asrModelTier }
    val ready = voiceEngine.canStartDictation(prefs)

    val studioCard = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = roundedBg(bgKeyAlpha, 18f, strokeColor = if (ready) bgAccent else panelBorderColor())
        setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            bottomMargin = dp(6f)
        }
    }

    studioCard.addView(TextView(this).apply {
        val engineName = curOpt?.shortTitle ?: "离线语音引擎"
        text = if (ready) "端侧流式语音 · $engineName" else "语音模型未就绪 · $engineName"
        typeface = boldMediumTypeface
        setTextColor(if (ready) bgAccent else Color.parseColor("#DC2626"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(11.5f))
        background = roundedBg(if (ready) bgAccentSoft else bgKeyFunc, 100f)
        setPadding(dp(10f), dp(3.5f), dp(10f), dp(3.5f))
    })

    voiceStatusText = TextView(this).apply {
        text = if (ready) {
            "正在聆听，请直接说话…"
        } else {
            "尚未下载「${curOpt?.shortTitle ?: "离线语音模型"}」"
        }
        gravity = Gravity.CENTER
        typeface = boldMediumTypeface
        setTextColor(txtPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(15.5f))
        setPadding(dp(6f), dp(9f), dp(6f), dp(4f))
    }
    studioCard.addView(voiceStatusText)

    voicePreviewText = TextView(this).apply {
        text = if (ready) {
            "实时识别结果将直接流式同步至输入框，长按空格键亦可随时免切换听写"
        } else {
            "前往轻言设置一键下载离线 SenseVoice 模型即可零流量语音输入"
        }
        gravity = Gravity.CENTER
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(txtSecondary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(12.5f))
    }
    studioCard.addView(voicePreviewText)
    outer.addView(studioCard)

    val btnRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44f))
    }
    if (ready) {
        btnRow.addView(makeKeyButton("完成定稿", weight = 1.75f, isFunc = false, highlight = true, customSp = 15f) {
            if (voiceEngine.isCurrentlyRecording()) stopVoiceAndCommit(autoReturnToKeyboard = false)
            else startVoiceDictation()
        })
    } else {
        btnRow.addView(makeKeyButton("前往设置下载模型", weight = 1.75f, isFunc = false, highlight = true, customSp = 14f) {
            runCatching {
                val intent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                startActivity(intent)
            }
        })
    }
    btnRow.addView(makeKeyButton("ABC 键盘", weight = 1f, isFunc = true, customSp = 14.5f) {
        if (voiceEngine.isCurrentlyRecording()) stopVoiceAndCommit(autoReturnToKeyboard = true)
        else {
            panelMode = CrispTypeInputMethodService.PanelMode.ALPHA_26
            renderActivePanel()
        }
    })
    outer.addView(btnRow)
    return outer
}
