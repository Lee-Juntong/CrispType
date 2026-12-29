#!/usr/bin/env bash
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
set -euo pipefail

cat <<EOF > /tmp/release_notes.md
## 轻言 CrispType \`v${VERSION_NAME}\` — 旗舰中英双语与离线大模型语音输入法

> **无损覆盖升级承诺 / Seamless In-Place Upgrade**：本安装包由 GitHub Actions 使用轻言持久化发布密钥自动签名（证书 SHA-256 指纹 \`${CERT_SHA256}\`），从此前任意正式版直接覆盖安装即可无损升级，**已下载的离线语音大模型、个人自学习词频、热词与本地统计完整保留**。

### 核心能力矩阵 (\`v${VERSION_NAME}\`)

- **五大主流双拼方案 & 单缓冲区中英免切换整句混输**：内置 **全拼（默认）、小鹤双拼、自然码、微软双拼、通用双拼（\`; = ing\`）、智能 ABC**（415 音节 100% 覆盖）；支持单缓冲区中英混合 Viterbi 整句解码（如 \`wozaiyonggithubxiedaima\` → \`我在用GitHub写代码\`、\`mingtiankaizoomhuiyi\` → \`明天开Zoom会议\`、\`fageemail\` → \`发个email\`），内置短词拼音碰撞降权保护与 ~120 项科技品牌大小写还原。
- **Android 11+ 系统级内联自动填充 & 剪贴板隐私保护**：原生支持系统密码服务、Bitwarden、1Password、KeePassDX 与通行密钥（Passkeys）顶栏内联填充；遵循 Android 13+ \`EXTRA_IS_SENSITIVE\` 密码防留存、未置顶记录 1 小时自动过期及短信/邮件 4–8 位验证码 3 分钟顶栏一键快填。
- **候选词长按固定/删除/撤销 & 堆外 \`MappedByteBuffer\` 零拷贝二元词库**：长按任意候选词可固定首位、删除错词或一键撤销；内置 4 字节页对齐无压缩 \`crisptype_mmap.bin\`（205,230 中文词条 + 25,037 英文词条 + 6,408 组静态二元语法搭配，\`O(log B)\` 零堆内存二分检索）。
- **动态日期/农历/计算器宏、四档线性马达触感、SAF 离线备份 & 语音退格自学习**：支持 \`rq\`/\`sj\`/\`xq\`/\`nl\` 日期时间农历与 \`=128*3.5\` / \`v128*3.5\` 实时算式计算；支持四档线性马达语义触感、独立顶部数字行（\`1–0\`）、五档键盘高度（\`90%–115%\`）、智能成对交替引号（\`“\`/\`”\`）、无痕/密码框暂停词频学习、语音退格改词一键记忆热词及 SAF 本地 \`.zip\` 备份恢复（自动剔除私密 API Key）。

### 安装包校验信息 / Checksums

| 字段 | 值 |
| :--- | :--- |
| 文件名 | \`${FINAL_APK}\` |
| 适用架构 / 系统 | \`arm64-v8a\` · Android 8.0 – Android 16 (\`minSdk 26\`, \`targetSdk 34\`) |
| 包名 / 版本号 | \`io.github.leejuntong.crisptype\` · \`versionName = ${VERSION_NAME}\` (\`versionCode = ${VERSION_CODE}\`) |
| APK SHA-256 | \`${APK_SHA256}\` |
| 签名证书 SHA-256 | \`${CERT_SHA256}\` |
EOF

TITLE="轻言 CrispType v${VERSION_NAME} — 系统级内联自动填充 · 五大双拼 · 单缓冲区中英混输 · 堆外 mmap 词库"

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
