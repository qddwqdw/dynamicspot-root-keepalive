#!/bin/sh
set -eu

ROOT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
MOD_DIR="$ROOT_DIR/module"
DIST_DIR="$ROOT_DIR/dist"
OUT_ZIP="$DIST_DIR/dynamicspot-root-module.zip"

for f in \
  "$MOD_DIR/service.sh" \
  "$MOD_DIR/customize.sh" \
  "$MOD_DIR/uninstall.sh" \
  "$MOD_DIR/META-INF/com/google/android/update-binary"; do
  sh -n "$f"
done

if [ ! -f "$MOD_DIR/system/priv-app/DynamicSpot/DynamicSpot.apk" ]; then
  echo "Warning: module/system/priv-app/DynamicSpot/DynamicSpot.apk not found."
  echo "Packing current module directory as-is (place your signed APK before flashing system priv-app mode)."
fi

mkdir -p "$DIST_DIR"
rm -f "$OUT_ZIP"

(
  cd "$MOD_DIR"
  if command -v zip >/dev/null 2>&1; then
    zip -r9 "$OUT_ZIP" META-INF system module.prop customize.sh service.sh uninstall.sh \
      -x "*/PLACE_APK_HERE.txt"
  else
    python3 - "$MOD_DIR" "$OUT_ZIP" <<'PY'
import os, sys, zipfile
root, out = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames.sort()
        for fn in sorted(filenames):
            if fn == 'PLACE_APK_HERE.txt':
                continue
            full = os.path.join(dirpath, fn)
            rel = os.path.relpath(full, root)
            zi = zipfile.ZipInfo.from_file(full, rel)
            mode = os.stat(full).st_mode & 0o777
            zi.external_attr = (mode << 16)
            with open(full, 'rb') as f:
                zf.writestr(zi, f.read(), compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
PY
  fi
)

echo "Built module archive: $OUT_ZIP"
ls -lh "$OUT_ZIP"
