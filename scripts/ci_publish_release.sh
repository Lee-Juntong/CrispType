#!/usr/bin/env bash
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
set -euo pipefail

cat <<EOF > /tmp/release_notes.md
## 轻言 CrispType \`v${VERSION_NAME}\` — 旗舰中英双语与离线大模型语音输入法

> **无损覆盖升级承诺 / Seamless In-Place Upgrade**：本安装包由 GitHub Actions 使用轻言持久化发布密钥自动签名（证书 SHA-256 指纹 \`${CERT_SHA256}\`），从此前任意正式版直接覆盖安装即可无损升级，**已下载的离线语音大模型、个人自学习词频、热词与本地统计完整保留**。

### 核心能力矩阵 (\`v${VERSION_NAME}\`)

- **主流双声母/多声母简拼词序校准 & 单字越级拦截（\`v2.2.0\` 全新升级）**：重构多音节完整匹配与单字前缀回退的严格分层机制（修复 \`dz\` 等双声母输入时高频单字「的」因自学习加成越级占首位的问题）；全面校准口语核心词频与热词权重比例（\`dz → 打字/地址/电子/导致\`、\`zj → 自己/最近/直接\`、\`ds → 但是/都是/多少\`、\`sj → 时间/手机/数据\`、\`dj → 大家/点击\`、\`wl → 为了/未来/网络\`、\`hh → 哈哈/好好\`）。
- **零冗余功能键对齐架构 & 全套二级面板视觉焕新（\`v2.2.0\` 全新升级）**：
  - **主键盘去重与像素级纵向对齐**：合并底栏冗余双键为统一 \`?123\`（轻点进三栏分体数字符号盘，上滑/长按 \`😊\` 直达表情颜文字），空格键加宽 35% 并采用极简呼吸横条，第四行按键缝隙与第三行 \`⇧ / Z..M / ⌫\` 像素级对齐；顶栏精简为 \`⊞ 快捷控制 | 😊 表情颜文字 | 📋 剪贴板 | I↔ 光标编辑\` 四大无重叠入口。
  - **七大二级面板现代卡片化重绘**：全系引入触感按压态与微边框层次——**3×2 Bento 快捷控制卡片**（新增键盘内一键开关「数字专行」）、**无白框悬浮 Emoji + 贴纸胶囊颜文字 + 底栏一体化分段坞站**（可视面积提升 35%）、**左侧滑动符号轨 + 中央 3×4 立体数字盘 + 右侧操作列**、**正交十字对称光标编辑盘**，以及卡片化剪贴板、常用短语与流式语音卡片。
- **605 精选 Emoji & 160 分类颜文字引擎（\`v2.1.0+\`）**：支持 7 大类 Emoji、6 大类自适应双列/三列防截断颜文字、本地最近使用记忆（无痕/密码框自动暂停）、\`ywz\`/\`bq\` 快捷暗号、200+ 中英文词条双联表情联想，以及 UAX #29 多码点 ZWJ 组合 Emoji（如 \`❤️‍🔥\`、\`🐻‍❄️\`）单次退格整颗干净删除。
- **五大主流双拼方案、单缓冲区中英混输 & Android 11+ 内联自动填充**：内置全拼、小鹤、自然码、微软、通用、智能 ABC；支持 \`wozaiyonggithubxiedaima → 我在用GitHub写代码\` 免切换整句混输；支持系统密码库内联填充、\`EXTRA_IS_SENSITIVE\` 密码零留存、3 分钟验证码快填、堆外 \`MappedByteBuffer\` 零拷贝词库与 SAF 离线 \`.zip\` 备份恢复。

### 安装包校验信息 / Checksums

| 字段 | 值 |
| :--- | :--- |
| 文件名 | \`${FINAL_APK}\` |
| 适用架构 / 系统 | \`arm64-v8a\` · Android 8.0 – Android 16 (\`minSdk 26\`, \`targetSdk 34\`) |
| 包名 / 版本号 | \`io.github.leejuntong.crisptype\` · \`versionName = ${VERSION_NAME}\` (\`versionCode = ${VERSION_CODE}\`) |
| APK SHA-256 | \`${APK_SHA256}\` |
| 签名证书 SHA-256 | \`${CERT_SHA256}\` |
EOF

TITLE="轻言 CrispType v${VERSION_NAME} — 简拼词序校准 · 零冗余对齐键盘与 Bento 面板焕新 · 605 Emoji & 160 颜文字"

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
