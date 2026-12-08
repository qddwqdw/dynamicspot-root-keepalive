#!/bin/sh
set -eu

ROOT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
SRC_DIR="$ROOT_DIR/app-patch/src"
STUBS_DIR="$ROOT_DIR/app-patch/stubs"
BUILD_DIR="$ROOT_DIR/build/root_classes"
CLASSES_DIR="$BUILD_DIR/classes"
FILTERED_DIR="$BUILD_DIR/filtered"
DEX_DIR="$BUILD_DIR/dex"
SMALI_OUT="$ROOT_DIR/build/root_smali"

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"

if [ -z "${ANDROID_JAR:-}" ]; then
  for api in 35 36 34 33; do
    if [ -f "$SDK_ROOT/platforms/android-${api}/android.jar" ]; then
      ANDROID_JAR="$SDK_ROOT/platforms/android-${api}/android.jar"
      break
    fi
  done
fi
if [ -z "${ANDROID_JAR:-}" ] || [ ! -f "$ANDROID_JAR" ]; then
  echo "Error: android.jar not found. Set ANDROID_JAR or ANDROID_HOME." >&2
  exit 1
fi

if [ -z "${D8_BIN:-}" ]; then
  for ver in 35.0.0 34.0.0 33.0.2; do
    if [ -x "$SDK_ROOT/build-tools/${ver}/d8" ]; then
      D8_BIN="$SDK_ROOT/build-tools/${ver}/d8"
      break
    fi
  done
  if [ -z "${D8_BIN:-}" ] && command -v d8 >/dev/null 2>&1; then
    D8_BIN=$(command -v d8)
  fi
fi
if [ -z "${D8_BIN:-}" ] || [ ! -x "$D8_BIN" ]; then
  echo "Error: d8 not found. Set D8_BIN or install Android build-tools (35.0.0+ recommended)." >&2
  exit 1
fi

APKTOOL_BIN="${APKTOOL_BIN:-$(command -v apktool || true)}"
if [ -z "$APKTOOL_BIN" ]; then
  echo "Error: apktool not found on PATH. Set APKTOOL_BIN or install apktool." >&2
  exit 1
fi

rm -rf "$BUILD_DIR" "$SMALI_OUT"
mkdir -p "$CLASSES_DIR" "$FILTERED_DIR/com/jamworks/dynamicspot" "$DEX_DIR"

JAVA_FILES=$(find "$STUBS_DIR" "$SRC_DIR" -type f -name '*.java' | sort)
# shellcheck disable=SC2086
javac --release 8 -encoding UTF-8 -cp "$ANDROID_JAR" -d "$CLASSES_DIR" $JAVA_FILES

cp "$CLASSES_DIR/com/jamworks/dynamicspot/RootManager"*.class \
   "$CLASSES_DIR/com/jamworks/dynamicspot/RootKeepAliveService"*.class \
   "$CLASSES_DIR/com/jamworks/dynamicspot/RootBootReceiver"*.class \
   "$FILTERED_DIR/com/jamworks/dynamicspot/"

CLASS_LIST=$(find "$FILTERED_DIR" -type f -name '*.class' | sort)
# shellcheck disable=SC2086
"$D8_BIN" --min-api 28 --lib "$ANDROID_JAR" --output "$DEX_DIR" $CLASS_LIST

python3 - "$DEX_DIR/classes.dex" "$DEX_DIR/mini.zip" <<'PY'
import sys, zipfile
dex_path, zip_path = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(zip_path, 'w', zipfile.ZIP_DEFLATED) as zf:
    zf.write(dex_path, 'classes.dex')
PY

"$APKTOOL_BIN" d -f -r "$DEX_DIR/mini.zip" -o "$SMALI_OUT" >/dev/null

SMALI_DIR="$SMALI_OUT/smali/com/jamworks/dynamicspot"
COUNT=$(find "$SMALI_DIR" -maxdepth 1 -type f -name '*.smali' | wc -l)
echo "Generated $COUNT smali files in: $SMALI_DIR"
find "$SMALI_DIR" -maxdepth 1 -type f -name '*.smali' -printf '%f\n' | sort
