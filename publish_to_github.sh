#!/usr/bin/env bash
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
# Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.
set -euo pipefail

REPO_SLUG="${1:-Lee-Juntong/CrispType}"
APK_PATH="${2:-./CrispType-android-arm64-v1.8.0.apk}"
TAG="v1.8.0"

if ! command -v gh >/dev/null 2>&1; then
  echo "请先安装并登录 GitHub CLI: brew install gh && gh auth login"
  exit 1
fi

git init -b main
git add .
git commit -m "feat: initial MITNC-1.1 release of CrispType (轻言) v1.8.0 bilingual & voice-disfluency IME" || true

gh repo create "$REPO_SLUG" --public --source=. --remote=origin --push \
  --description "轻言 CrispType — HyperOS 极简风中英双语 + 端侧 SenseVoice 去停顿/去语气助词输入法 (MITNC-1.1)"

if [ -f "$APK_PATH" ]; then
  gh release create "$TAG" "$APK_PATH" \
    --repo "$REPO_SLUG" \
    --title "轻言 CrispType v1.8.0 (HyperOS UI & Smart Lazy-Memory Edition)" \
    --notes "轻言 CrispType v1.8.0 — 内置 19.0 万 MIT/Apache 纯净中英词库（支持本机一键热更雾凇增强词库）+ SenseVoice/Paraformer 动态零负担离线语音三级净音管线。"
  echo "✅ 已成功创建仓库 https://github.com/$REPO_SLUG 并上传 Release APK!"
fi
