#!/usr/bin/env bash
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
set -euo pipefail

cat <<'RELNOTES_END' > /tmp/release_notes_tpl.md
## 轻言 CrispType `v__VERSION_NAME__` — 旗舰中英双语与离线大模型语音输入法

> **无损覆盖升级承诺 / Seamless In-Place Upgrade**：本安装包由 GitHub Actions 使用轻言持久化发布密钥自动签名（证书 SHA-256 指纹 `__CERT_SHA256__`），从此前任意正式版直接覆盖安装即可无损升级，**已下载的离线语音大模型、个人自学习词频、热词与本地统计完整保留**。

### 核心能力矩阵 (`v__VERSION_NAME__`)

- **键盘横滑速率双模手势 · 全场景实时流式语音恢复 · APK 版本号构建强校验（`v2.4.0` 全新升级）**：
  - **键盘横滑速率感知双模手势（慢滑移光标 / 快滑切单手）**：基于屏幕物理速率（`VelocityTracker` + 弦速度）在 26 键主键盘实现双模手势——**慢速左右平推（`< 750 dp/s`）**化身全键盘顺滑光标触控板并伴随线性马达刻度反馈（自动取消按键落字），**快速左右横扫（`>= 760 dp/s`）**即刻切换靠左/靠右 70% 单手模式或恢复全宽，与双手高速并发打字、上滑副符号完全正交零冲突。
  - **全场景语音实时流式上屏恢复（覆盖全部 7 档离线模型与纯云端 API）**：对齐 Android `VOICE_RECOGNITION` 原始无增益麦克风电平阈值（解决正常握持音量下仅松手后一次性出字、说话中不触发流式预览的问题），为 1.1B–1.7B 自回归大模型引入 4 秒停顿滚动滑窗提速，并为纯云端语音模式新增独立非阻塞流式预览线程；同时加固宿主 `restartInput` 期间的流式预编辑跨度保护。
  - **二进制 Manifest 版本号强同步与动态读取**：CI 打包流水线将 `app/build.gradle.kts` 版本号硬写入编译期 `AndroidManifest.xml` 并通过 `aapt2 dump badging` 强校验（彻底解决系统安装器与设置页仍显示 `2.0.0` 的问题），设置首页版本号改为通过 `PackageManager` 动态读取真实安装版本。
- **8105 现代通用字频校准 · 多音字跨音节隔离 · 跳光标预编辑原位落地（`v2.3.0+`）**：
  - 重标定全部 414 音节前 8 常用单字与日常高频词，切断单字全局词频向生僻多音读音的跨音节泄漏，关闭双字词后的跨词尾字硬凑词；完整实现 `onUpdateSelection` 光标同步，手动点移光标时原下划线自动原位定稿，新打字绝不跳回原下划线末尾。
- **主流中文 26 键人体工学布局 · 定制矢量大逗号 · 一键双栏锁定符号库（`v2.3.0+`）**：
  - 底栏恢复直觉化一键「**符**」（双栏侧边分类导航 + 底部「🔒 锁定」连续输入）与独立「**123**」九宫格数字盘；逗号键加宽 **26%** 并采用定制高辨识度矢量字形；26 字母等宽错位排布，候选展开面板内置「全部 / 单字 / 二字 / 多字」筛选栏。
- **605 精选 Emoji & 160 分类颜文字 · 五大双拼方案 · 单缓冲区中英混输（`v2.0–v2.2`）**：内置全拼、小鹤、自然码、微软、通用、智能 ABC，支持免切换整句中英混输、Android 11+ 系统密码库内联填充与堆外 `MappedByteBuffer` 零拷贝词库。

### 安装包校验信息 / Checksums

| 字段 | 值 |
| :--- | :--- |
| 文件名 | `__FINAL_APK__` |
| 适用架构 / 系统 | `arm64-v8a` · Android 8.0 – Android 16 (`minSdk 26`, `targetSdk 34`) |
| 包名 / 版本号 | `io.github.leejuntong.crisptype` · `versionName = __VERSION_NAME__` (`versionCode = __VERSION_CODE__`) |
| APK SHA-256 | `__APK_SHA256__` |
| 签名证书 SHA-256 | `__CERT_SHA256__` |
RELNOTES_END

python3 - << 'PYEOF'
import os, pathlib
s = pathlib.Path("/tmp/release_notes_tpl.md").read_text(encoding="utf-8")
for k in ("VERSION_NAME", "VERSION_CODE", "FINAL_APK", "APK_SHA256", "CERT_SHA256"):
    s = s.replace(f"__{k}__", os.environ[k])
pathlib.Path("/tmp/release_notes.md").write_text(s, encoding="utf-8")
PYEOF

TITLE="轻言 CrispType v${VERSION_NAME} — 键盘慢滑光标/快滑单手双模手势 · 全场景实时流式语音恢复 · 版本号同步修复"

if gh release view "$RELEASE_TAG" >/dev/null 2>&1; then
  gh release upload "$RELEASE_TAG" "$FINAL_APK" --clobber
  gh release edit "$RELEASE_TAG" \
    --title "$TITLE" \
    --notes-file /tmp/release_notes.md \
    --latest
else
  gh release create "$RELEASE_TAG" "$FINAL_APK" \
    --target "$GITHUB_SHA" \
    --title "$TITLE" \
    --notes-file /tmp/release_notes.md \
    --latest
fi
