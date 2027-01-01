#!/usr/bin/env bash
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
# Atomic zero-credential website puller for /var/www/crisptype.exusiai.uk
# Usage (one-shot or cron every 5 min):
#   */5 * * * * /usr/bin/env bash /var/www/crisptype.exusiai.uk/deploy/sync_from_github.sh >/dev/null 2>&1
set -euo pipefail

WEB_ROOT="${1:-/var/www/crisptype.exusiai.uk}"
TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

curl -fsSL "https://codeload.github.com/Lee-Juntong/CrispType/tar.gz/refs/heads/main" \
  | tar xzf - -C "$TMP_DIR" --strip-components=1

mkdir -p "$WEB_ROOT/assets" "$WEB_ROOT/deploy"
cp -rf "$TMP_DIR/website/"* "$WEB_ROOT/"
