#!/usr/bin/env bash
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
set -euo pipefail

LATEST_ALIAS_APK="CrispType-android-arm64-latest.apk"
cp -f "$FINAL_APK" "$LATEST_ALIAS_APK"

APK_BYTES=$(wc -c < "$FINAL_APK" | tr -d ' ')
APK_SIZE_MB=$(python3 -c "print(f'{int(${APK_BYTES}) / (1024 * 1024):.1f} MB')")
export APK_SIZE_MB
if [ -n "${GITHUB_ENV:-}" ]; then
  echo "APK_SIZE_MB=${APK_SIZE_MB}" >> "$GITHUB_ENV"
fi

cat <<'RELNOTES_END' > /tmp/release_notes_tpl.md
## 轻言 CrispType `v__VERSION_NAME__` — 全安卓（Android 8.0–16）中英双语与离线大模型语音输入法

> **无损覆盖升级承诺 / Seamless In-Place Upgrade**：本安装包由 GitHub Actions 使用轻言持久化发布密钥自动签名（证书 SHA-256 指纹 `__CERT_SHA256__`），适用于所有 **Android 8.0 – Android 16 (`arm64-v8a`)** 手机，从此前任意正式版直接覆盖安装即可无损升级，**已下载的离线语音大模型、个人自学习词频、热词与本地统计完整保留**。

### 核心能力矩阵 (`v__VERSION_NAME__`)

- **端侧上下文语义感知预测 · 现代日常口语首词重标定 · 中文语音免句号 · 富文本表情一键退格 · 词库常驻自愈与 2026 端侧小模型升级（`v2.5.0+`）**：
  - **中文候选词库常驻自愈架构（彻底根治中文模式无候选且无法自恢复）**：启用 `android:largeHeap` 扩展进程堆空间，重构全局单例 `BilingualLexiconEngine` 与毫秒级核心词表瞬时预热（`<10ms`），加载阶段峰值内存直降 45%，移除异常空映射锁死隐患并加入 `onStartInputView` 自动探活自愈与原始字符兜底候选。
  - **聊天应用内置富文本表情（`ImageSpan`）与 `@提及` 标签一键退格**：对常规字符、宿主富文本表情标签与选区派发原生 `KEYCODE_DEL` 按键事件，单次点击退格即可整颗删除聊天应用自带表情（如 `[庆祝]`）与 `@群成员` 标签，同时完整保留多码点组合 Unicode Emoji（ZWJ / 国旗 / 肤色修饰）原子整簇退格。
  - **中文语音末尾智能免句号（贴合日常即时通讯打字习惯）**：语音识别定稿默认自动去除单句/短句末尾生硬的陈述句号（`。`），完整保留句中逗号/分句标点与句末问号（`？`）、感叹号（`！`），可在设置页「语音末尾免句号」随时开关。
  - **现代口语词频深度重标定与生僻首词抑制**：引入「逐音节字频熟悉度一致性校验」与「高频口语动态构词加权」（如「吃了 / 买了 / 去了 / 好看 / 很快 / 没事 / 干嘛 / 看看 / 试试」），全面压制古文与低频书面同音词抢占首位，首词命中率对齐主流现代中文输入体验。
  - **100% 端侧上下文语义感知选词（`beforeCursor` + `afterCursor`）**：在非密码/非无痕输入框内纯本地读取光标前后上下文，驱动双向跨词搭配粘合、当前会话词频缓存自适应（前文出现过的专有名词/术语再次输入自动置顶）与六大领域（AI 编程、数学学术、办公文档、财经法律、日常聊天、生活购物）同音词实时消歧。
  - **29.1 万全 A–Z 双语词库 + 8.37 万真实对话二元语法 + 2026 端侧小模型矩阵**：100% 宽松开源协议词库，支持 56 字符长句单缓冲中英混输、合法全拼邻键误触词频比救援、第 2 候选渐进前缀保留、双拇指滚敲防重击与悬浮按键放大镜、误选退格负反馈降权，以及 `MNN-Pocket-0.3B` / `MiniCPM5-1B` / `Qwen3.5-2B` / `Hunyuan-1.8B` / `Gemma-4-E2B` 端侧小模型预设。
- **键盘横滑速率双模手势 · 全场景实时流式语音 · 二进制版本号构建强校验（`v2.4.0+`）**：
  - 慢速左右平推（`< 750 dp/s`）顺滑移动光标，快速左右横扫（`>= 760 dp/s`）切换左/右单手模式；全 7 档离线语音与云端语音支持实时流式预览。
- **主流中文 26 键人体工学布局 · 定制矢量大逗号 · 一键双栏锁定符号库（`v2.3.0+`）**：
  - 底栏一键「**符**」（双栏分类 + 底部锁定连续输入）与独立「**123**」九宫格数字盘；支持全拼与五大双拼方案、单缓冲区中英混输、Android 11+ 密码库内联填充与堆外 `MappedByteBuffer` 零拷贝词库。

### 安装包校验信息 / Checksums

| 字段 | 值 |
| :--- | :--- |
| 版本化安装包 | `__FINAL_APK__` (`__APK_SIZE_MB__`) |
| 永久最新版直链别名 | `CrispType-android-arm64-latest.apk` (`releases/latest/download/CrispType-android-arm64-latest.apk`) |
| 适用架构 / 系统 | `arm64-v8a` · 全系 Android 8.0 – Android 16 手机 (`minSdk 26`, `targetSdk 34`) |
| 包名 / 版本号 | `io.github.leejuntong.crisptype` · `versionName = __VERSION_NAME__` (`versionCode = __VERSION_CODE__`) |
| APK SHA-256 | `__APK_SHA256__` |
| 签名证书 SHA-256 | `__CERT_SHA256__` |
RELNOTES_END

python3 - << 'PYEOF'
import os, pathlib
s = pathlib.Path("/tmp/release_notes_tpl.md").read_text(encoding="utf-8")
for k in ("VERSION_NAME", "VERSION_CODE", "FINAL_APK", "APK_SIZE_MB", "APK_SHA256", "CERT_SHA256"):
    s = s.replace(f"__{k}__", os.environ[k])
pathlib.Path("/tmp/release_notes.md").write_text(s, encoding="utf-8")
PYEOF

TITLE="轻言 CrispType v${VERSION_NAME} — 端侧上下文语义选词 · 口语首词重标定 · 语音末尾免句号 · 词库常驻自愈"

if gh release view "$RELEASE_TAG" >/dev/null 2>&1; then
  gh release upload "$RELEASE_TAG" "$FINAL_APK" "$LATEST_ALIAS_APK" --clobber
  gh release edit "$RELEASE_TAG" \
    --title "$TITLE" \
    --notes-file /tmp/release_notes.md \
    --latest
else
  gh release create "$RELEASE_TAG" "$FINAL_APK" "$LATEST_ALIAS_APK" \
    --target "$GITHUB_SHA" \
    --title "$TITLE" \
    --notes-file /tmp/release_notes.md \
    --latest
fi

# Automatically synchronize README.md and website/* with the newly published release on main.
# IMPORTANT: Do NOT include "[skip ci]" in this commit message because Cloudflare Pages skips
# deployments on "[skip ci]" commits, whereas GITHUB_TOKEN pushes already do not re-trigger GitHub Actions!
eval "$(python3 - << 'PYEOF'
import pathlib, struct
p = pathlib.Path("app/src/main/assets/crisptype_mmap.bin")
if p.exists() and p.stat().st_size >= 32:
    magic, _v, bg, _bo, cn, _co, en, _eo = struct.unpack("<4sIIIIIII", p.read_bytes()[:32])
    if magic == b"CTB2" and cn > 0 and en > 0:
        print(f"export CN_ENTRY_COUNT={cn}")
        print(f"export EN_ENTRY_COUNT={en}")
        print(f"export BIGRAM_ENTRY_COUNT={bg}")
PYEOF
)"

export FINAL_APK_BASENAME="$(basename "$FINAL_APK")"
cp -f "$FINAL_APK" "/tmp/${FINAL_APK_BASENAME}"
export FINAL_APK="/tmp/${FINAL_APK_BASENAME}"
rm -f "$LATEST_ALIAS_APK"

if [ -f "scripts/ci_sync_docs_and_website.py" ]; then
  cp -f "scripts/ci_sync_docs_and_website.py" "/tmp/ci_sync_docs_and_website_bak.py"
  git config user.name "github-actions[bot]"
  git config user.email "41898282+github-actions[bot]@users.noreply.github.com"
  git fetch origin main
  git checkout -f -B main_sync origin/main
  if [ ! -f "scripts/ci_sync_docs_and_website.py" ]; then
    cp -f "/tmp/ci_sync_docs_and_website_bak.py" "scripts/ci_sync_docs_and_website_bak2.py"
    cp -f "/tmp/ci_sync_docs_and_website_bak2.py" "scripts/ci_sync_docs_and_website.py"
  fi
  python3 scripts/ci_sync_docs_and_website.py
  if ! git diff --quiet -- README.md website/; then
    git add README.md website/
    git commit -m "chore(release): sync README and website to v${VERSION_NAME}"
    git push origin HEAD:main
  else
    echo "README.md and website/ are already synchronized with v${VERSION_NAME}."
  fi
fi
