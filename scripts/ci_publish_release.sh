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

cat <<'RELNOTES_END' > /tmp/release_notes_tpl.md
## 轻言 CrispType `v__VERSION_NAME__` — 全安卓（Android 8.0–16）189.7 万词库双语与离线大模型语音输入法

> **无损覆盖升级承诺 / Seamless In-Place Upgrade**：本安装包由 GitHub Actions 使用轻言持久化发布密钥自动签名（证书 SHA-256 指纹 `__CERT_SHA256__`），适用于所有 **Android 8.0 – Android 16 (`arm64-v8a`)** 手机，从此前任意正式版直接覆盖安装即可无损升级，**已下载的离线语音大模型、个人自学习词频、热词与本地统计完整保留**。

### 核心能力矩阵 (`v__VERSION_NAME__`)

- **189.7 万全领域现代双语词库 · 零堆内存分块 `mmap` 引擎 · 拼音预编辑原地回改 · 光标横滑触底零失焦（`v2.6.0` 全新升级）**：
  - **1,897,417 条宽松协议现代双语词库 + 420,000 组口语二元语法 + 567,486 组多字简拼索引**：内置词库从 29.1 万跨越式扩充 6.5 倍至 **1,840,035 条现代中文词条**与 **57,382 条全 A–Z 英文词条**，全面覆盖现代日常口语、2026 本地生活/健身卡券/新消费品牌（如 `乐刻`、`乐刻次卡`、`次卡/周卡/季卡/年卡/早鸟卡`、`团购券`、`核销`、`霸王茶姬`、`瑞幸咖啡`、`小红书` 等）、全国省市区地名、现代百科专名与八大专业领域词表（IT、财经、餐饮、汽车、医学、法律、地名、成语）。
  - **零堆内存 64 词分块前缀压缩 `MappedByteBuffer` 引擎（`CTB2 v3`）**：百万级全拼、紧凑拼音、多字简拼与 42 万 64-bit FNV-1a 二元语法全部采用 APK 页对齐无压缩堆外内存映射，常驻 JVM 堆增量仅 `< 2 MB`，线程安全位置读取 `O(log B)` 毫秒级并发定位，彻底告别大词表导致的后台内存回收与候选词丢失。
  - **中英混输全小写拼音缩写防抢占与纯简拼整词提权**：消除 `ci`、`ai` 等与高频中文音节重合的 2–3 字母缩写在全小写输入时抢占首词的缺陷（`lekecika`、`le'ke'ci'ka`、`lkck` 均精准首选 `乐刻次卡`；显式大写 `这个项目的CI流程`、`我们是AI公司` 与 `我在用GitHub写代码` 保持精准混输）。
  - **中文拼音预编辑串内点选/横滑原地回改与光标触底防消失**：打字时发现前序拼音字母输错或漏输，可直接手动点击下划线拼音串中的前序字母（或在空格键/键盘区横滑移动拼音内光标），按退格删改并原地插入新字母后无缝继续选词；重构横滑光标引擎为 `setSelection` 直达定位 + 首尾边界防越界锁止 + UAX #29 Emoji 字素簇原子步进，彻底消除滑到输入框首尾边界时焦点外溢导致光标消失的问题。
- **端侧上下文语义感知选词 · 中文语音免句号 · 富文本表情一键退格 · 词库常驻自愈（`v2.5.0+`）**：
  - **聊天应用内置富文本表情（`ImageSpan`）与 `@提及` 标签一键退格**：派发原生 `KEYCODE_DEL` 单次点击整颗删除宿主富文本表情与 `@群成员` 标签，同时保留多码点组合 Unicode Emoji 原子整簇退格。
  - **100% 端侧上下文语义选词与中文语音末尾智能免句号**：纯本地读取光标前后上下文驱动六大领域同音词消歧与会话专名缓存；中文语音定稿默认自动去除单句末尾生硬陈述句号；内置 2026 端侧小模型预设。
- **键盘横滑速率双模手势 · 7 档离线流式语音 · 26 键大逗号与双栏锁定符号库（`v2.3.0 – v2.4.0+`）**：
  - 慢速平推移动光标、快速横扫切换单手模式；全拼 + 5 大双拼方案、Android 11+ 原生密码库内联自动填充与 100% 实时可审计数据去向账本。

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

TITLE="轻言 CrispType v${VERSION_NAME} — 189.7 万全领域双语词库 · 零堆内存分块 mmap 引擎 · 拼音原地回改 · 光标触底防消失"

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
    cp -f "/tmp/ci_sync_docs_and_website_bak.py" "scripts/ci_sync_docs_and_website.py"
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
