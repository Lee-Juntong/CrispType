#!/usr/bin/env bash
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
# Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.
set -euo pipefail

REPO_SLUG="${1:-Lee-Juntong/CrispType}"
APK_PATH="${2:-./CrispType-android-arm64-v2.0.0.apk}"
TAG="v2.0.0"

if ! command -v gh >/dev/null 2>&1; then
  echo "请先安装并登录 GitHub CLI: brew install gh && gh auth login"
  exit 1
fi

git init -b main
git add .
git commit -m "feat: release CrispType (轻言) v2.0.0 milestone under MITNC-1.1" || true

gh repo create "$REPO_SLUG" --public --source=. --remote=origin --push \
  --description "轻言 CrispType — 端侧优先 · 数据去向透明的全安卓中英双语与离线大模型语音输入法 (MIT + No Capture License MITNC-1.1)"

if [ -f "$APK_PATH" ]; then
  gh release create "$TAG" "$APK_PATH" \
    --repo "$REPO_SLUG" \
    --title "轻言 CrispType v2.0.0 (Inline Autofill · 5 Shuangpin Schemas · Single-Buffer CN/EN Lattice · Mmap Bigram)" \
    --notes "轻言 CrispType v2.0.0 — 支持 Android 11+ 系统级内联自动填充、五大双拼方案、中英单缓冲区免切换混输、候选词长按固定/删除、堆外内存映射二元词库与 7 档离线大模型流式语音。"
  echo "✅ 已成功更新仓库 https://github.com/$REPO_SLUG 并上传 Release APK!"
fi
