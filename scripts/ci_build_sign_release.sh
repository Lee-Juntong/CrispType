#!/usr/bin/env bash
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

VERSION_CODE=$(python3 -c 'import re, pathlib; s=pathlib.Path("app/build.gradle.kts").read_text(); print(re.search(r"versionCode\s*=\s*(\d+)", s).group(1))')
VERSION_NAME=$(python3 -c 'import re, pathlib; s=pathlib.Path("app/build.gradle.kts").read_text(); print(re.search(r"versionName\s*=\s*\"([^\"]+)\"", s).group(1))')

INPUT_TAG="${INPUT_RELEASE_TAG:-}"
if [ -n "$INPUT_TAG" ]; then
  TAG="$INPUT_TAG"
elif [[ "${GITHUB_REF:-}" == refs/tags/v* ]]; then
  TAG="${GITHUB_REF#refs/tags/}"
else
  TAG="v${VERSION_NAME}"
fi

FINAL_APK="CrispType-android-arm64-v${VERSION_NAME}.apk"
if [ -n "${GITHUB_ENV:-}" ]; then
  {
    echo "VERSION_CODE=${VERSION_CODE}"
    echo "VERSION_NAME=${VERSION_NAME}"
    echo "RELEASE_TAG=${TAG}"
    echo "FINAL_APK=${FINAL_APK}"
  } >> "$GITHUB_ENV"
fi
echo "Resolved CrispType v${VERSION_NAME} (versionCode=${VERSION_CODE}, tag=${TAG}, apk=${FINAL_APK})"

python3 -c "import PIL" 2>/dev/null || python3 -m pip install -q --user pillow || python3 -m pip install -q --break-system-packages pillow
python3 -c "import wordfreq" 2>/dev/null || python3 -m pip install -q --user wordfreq || python3 -m pip install -q --break-system-packages wordfreq
python3 scripts/materialize_v173_assets.py
python3 scripts/build_permissive_lexicons.py
python3 scripts/compile_binary_lexicon.py
ls -lh app/src/main/assets/ app/src/main/res/drawable-xxhdpi/

SDK_ROOT="${ANDROID_HOME:-$ANDROID_SDK_ROOT}"
BT_DIR=$(ls -d "$SDK_ROOT/build-tools/34."* "$SDK_ROOT/build-tools/35."* "$SDK_ROOT/build-tools/"* 2>/dev/null | head -n 1)
ANDROID_JAR=$(ls "$SDK_ROOT/platforms/android-34/android.jar" "$SDK_ROOT/platforms/android-35/android.jar" "$SDK_ROOT/platforms/android-"*/android.jar 2>/dev/null | head -n 1)
export PATH="$BT_DIR:$PATH"

rm -rf /tmp/deps /tmp/build
mkdir -p /tmp/deps /tmp/build/gen /tmp/build/classes /tmp/build/dex /tmp/deps/static_jar

curl -L --retry 3 -sS -o /tmp/deps/kotlinc.zip \
  https://github.com/JetBrains/kotlin/releases/download/v2.0.21/kotlin-compiler-2.0.21.zip
unzip -q /tmp/deps/kotlinc.zip -d /tmp/deps

curl -L --retry 3 -sS -o /tmp/deps/sherpa-static.aar \
  https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-static-link-onnxruntime-2.0.4.aar
unzip -q /tmp/deps/sherpa-static.aar classes.jar -d /tmp/deps/static_jar

python3 - "$REPO_ROOT/app/src/main/AndroidManifest.xml" "/tmp/build/AndroidManifest.xml" "$VERSION_CODE" "$VERSION_NAME" << 'MANIFESTPY'
import pathlib, re, sys
src, dst, vc, vn = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
txt = pathlib.Path(src).read_text(encoding="utf-8")
txt = re.sub(r'android:versionCode="[^"]*"', f'android:versionCode="{vc}"', txt)
txt = re.sub(r'android:versionName="[^"]*"', f'android:versionName="{vn}"', txt)
pathlib.Path(dst).write_text(txt, encoding="utf-8")
MANIFESTPY

aapt2 compile --dir "$REPO_ROOT/app/src/main/res" -o /tmp/build/res.zip
aapt2 link \
  -o /tmp/build/base.apk \
  -I "$ANDROID_JAR" \
  --manifest /tmp/build/AndroidManifest.xml \
  --java /tmp/build/gen \
  -A "$REPO_ROOT/app/src/main/assets" \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  --replace-version \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  /tmp/build/res.zip

R_JAVA=$(find /tmp/build/gen -name "R.java")
javac -source 17 -target 17 -cp "$ANDROID_JAR" -d /tmp/build/classes "$R_JAVA"

/tmp/deps/kotlinc/bin/kotlinc \
  "$REPO_ROOT"/app/src/main/java/io/github/leejuntong/crisptype/*.kt \
  "$R_JAVA" \
  -cp "$ANDROID_JAR:/tmp/deps/static_jar/classes.jar:/tmp/deps/kotlinc/lib/kotlin-stdlib.jar:/tmp/build/classes" \
  -jvm-target 17 \
  -d /tmp/build/classes

jar cf /tmp/build/app_classes.jar -C /tmp/build/classes .

d8 --release \
  --min-api 26 \
  --lib "$ANDROID_JAR" \
  --output /tmp/build/dex \
  /tmp/build/app_classes.jar \
  /tmp/deps/static_jar/classes.jar \
  /tmp/deps/kotlinc/lib/kotlin-stdlib.jar

python3 - << 'INNERPY'
import zipfile, glob, os
with zipfile.ZipFile("/tmp/build/unsigned.apk", "w") as zout:
    with zipfile.ZipFile("/tmp/build/base.apk", "r") as zin:
        for item in zin.infolist():
            if item.filename in ("assets/cn_lexicon.tsv", "assets/en_lexicon.tsv", "assets/mined_bigrams.tsv"):
                continue
            is_stored = (item.filename == "resources.arsc")
            zi = zipfile.ZipInfo(item.filename)
            if is_stored:
                zi.compress_type = zipfile.ZIP_STORED
                zout.writestr(zi, zin.read(item.filename), compress_type=zipfile.ZIP_STORED)
            else:
                zi.compress_type = zipfile.ZIP_DEFLATED
                zout.writestr(zi, zin.read(item.filename), compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
    for df in sorted(glob.glob("/tmp/build/dex/classes*.dex")):
        zi = zipfile.ZipInfo(os.path.basename(df))
        zi.compress_type = zipfile.ZIP_DEFLATED
        with open(df, "rb") as f:
            zout.writestr(zi, f.read(), compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
    with zipfile.ZipFile("/tmp/deps/sherpa-static.aar", "r") as zaar:
        for item in zaar.infolist():
            if item.filename.startswith("jni/arm64-v8a/") and item.filename.endswith(".so"):
                zi = zipfile.ZipInfo("lib/arm64-v8a/" + os.path.basename(item.filename))
                zi.compress_type = zipfile.ZIP_DEFLATED
                zout.writestr(zi, zaar.read(item.filename), compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
INNERPY

zipalign -f 4 /tmp/build/unsigned.apk /tmp/build/aligned.apk

if [ -z "${SIGNING_KEYSTORE_BASE64:-}" ]; then
  if [ -n "${GITHUB_ENV:-}" ]; then
    echo "SIGNED_RELEASE_READY=false" >> "$GITHUB_ENV"
  fi
  echo "Compile & zipalign verification succeeded for CrispType v${VERSION_NAME}."
  echo "Skipping Release signing/upload until SIGNING_KEYSTORE_BASE64 secret is configured."
  exit 0
fi

echo "Signing with persistent repository Secret keystore for seamless in-place APK upgrades"
printf '%s' "$SIGNING_KEYSTORE_BASE64" | tr -d ' \t\r\n' | base64 -d > /tmp/build/release.jks
KS_ALIAS="${SIGNING_KEY_ALIAS:-crisptype_release}"
KS_PASS="${SIGNING_STORE_PASSWORD}"
KEY_PASS="${SIGNING_KEY_PASSWORD:-$SIGNING_STORE_PASSWORD}"

apksigner sign \
  --ks /tmp/build/release.jks \
  --ks-key-alias "$KS_ALIAS" \
  --ks-pass "pass:$KS_PASS" \
  --key-pass "pass:$KEY_PASS" \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --out "$FINAL_APK" \
  /tmp/build/aligned.apk

rm -f /tmp/build/release.jks
CERT_INFO=$(apksigner verify --verbose --print-certs "$FINAL_APK")
echo "$CERT_INFO"
CERT_SHA256=$(printf '%s\n' "$CERT_INFO" | awk '/Signer #1 certificate SHA-256 digest:/ {print $NF}')
EXPECTED_CERT="a525587df0695f95172b5ada789d07c11f3a63f3f537b4478abf4df83b026cae"
if [ "$CERT_SHA256" != "$EXPECTED_CERT" ]; then
  echo "ERROR: Certificate SHA-256 mismatch! Got $CERT_SHA256, expected $EXPECTED_CERT"
  exit 1
fi

BADGING_HEADER=$(aapt2 dump badging "$FINAL_APK" | head -n 1)
echo "APK badging header: $BADGING_HEADER"
if [[ "$BADGING_HEADER" != *"versionCode='${VERSION_CODE}'"* ]] || [[ "$BADGING_HEADER" != *"versionName='${VERSION_NAME}'"* ]]; then
  echo "ERROR: APK binary manifest version mismatch! Expected versionCode=${VERSION_CODE} versionName=${VERSION_NAME}, got: $BADGING_HEADER"
  exit 1
fi

APK_SHA256=$(sha256sum "$FINAL_APK" | awk '{print $1}')
if [ -n "${GITHUB_ENV:-}" ]; then
  {
    echo "SIGNED_RELEASE_READY=true"
    echo "APK_SHA256=${APK_SHA256}"
    echo "CERT_SHA256=${CERT_SHA256}"
  } >> "$GITHUB_ENV"
fi
ls -lh "$FINAL_APK"
