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

- **安装包无损瘦身 36%（`60.6 MB` → `~38.5 MB`）· 多 CDN 扩展词库直连 · 端侧小模型卡片修复（`v2.6.1` 更新）**：
  - **APK 下载体积直降约 `22.1 MB`（100% 保留 189.7 万词库与零堆内存 `mmap` 性能）**：`crisptype_mmap.bin` 改为 APK `DEFLATE-9` 高压缩打包，安装或升级后首次启动在 `< 250 ms` 内通过原生 `zlib` 单次原子解包至本地免备份目录（自动清理旧版残留）并执行 `FileChannel.map(READ_ONLY)` 堆外内存映射。
  - **端侧小模型卡片 2×3 单行网格对齐与双向状态同步**：修复 `v2.6.0` 设置页预设标签与数据源索引错位一格及单行五列断词折行问题，升级为 2 行 × 3 列单行网格（`MiniCPM5-1B`、`Qwen3.5-2B`、`Qwen3.5-0.8B`、`Hunyuan-1.8B`、`Gemma-4-E2B`、`MNN-0.3B`），与输入框及保存按钮双向精准同步。
  - **4 路全球/境内可达 Anycast CDN 扩展词库与热词故障转移**：彻底移除已失效的 `ghfast.top` 镜像域名，切换至 `testingcf.jsdelivr.net` → `fastly.jsdelivr.net` → `cdn.jsdelivr.net` → `raw.githubusercontent.com` 四节点自动容灾（支持 GZIP 传输与拦截页校验），并自动清理旧版冗余叠加文件释放内存。
- **189.7 万全领域现代双语词库 · 零堆内存分块 `mmap` 引擎 · 拼音预编辑原地回改 · 光标横滑触底零失焦（`v2.6.0+`）**：
  - **1,897,417 条宽松协议现代双语词库 + 420,000 组口语二元语法 + 567,486 组多字简拼索引**：覆盖现代日常口语、2026 本地生活/健身卡券/新消费品牌（如 `乐刻`、`乐刻次卡`、`次卡/周卡/季卡/年卡`、`团购券`、`霸王茶姬`、`瑞幸咖啡`、`小红书` 等）、全国省市区地名、现代百科专名与八大专业领域词表。
  - **中英混输全小写拼音缩写防抢占与拼音原地回改**：消除 `ci`、`ai` 等短缩写在全小写输入时抢占首词的缺陷（`lekecika`、`le'ke'ci'ka`、`lkck` 均精准首选 `乐刻次卡`）；支持点击下划线拼音串内任意前序字母退格删改并原地插入新字母；横滑光标首尾边界防越界锁止，滑到底绝不丢失焦点。
- **端侧上下文语义感知选词 · 中文语音免句号 · 7 档离线流式语音 · 26 键大逗号与双栏锁定符号库（`v2.3.0 – v2.5.0+`）**：
  - 聊天富文本表情（`ImageSpan`）与 `@提及` 标签一键退格；100% 端侧光标前后上下文语义选词与中文语音智能免句号；慢速平推移动光标、快速横扫切换单手模式；全拼 + 5 大双拼方案、Android 11+ 原生密码库内联自动填充与 100% 实时可审计数据去向账本。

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

TITLE="轻言 CrispType v${VERSION_NAME} — 安装包瘦身 36% · 189.7 万分块 mmap 词库 · 多 CDN 扩展词库直连 · 端侧小模型卡片修复"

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
