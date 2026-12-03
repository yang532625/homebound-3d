#!/bin/sh
# Builds HOMEBOUND-3D-macOS.zip: HOMEBOUND.app with its own Java runtime (run on a Mac, JDK 17+).
# usage: sh packaging/package-macos.sh [path/to/Homebound3D.jar]
set -e
JAR="${1:-Homebound3D.jar}"
HERE="$(cd "$(dirname "$0")" && pwd)"
WORK="$(mktemp -d)"
mkdir "$WORK/in" && cp "$JAR" "$WORK/in/Homebound3D.jar"
jpackage --type app-image --name HOMEBOUND --input "$WORK/in" --main-jar Homebound3D.jar \
  --main-class homebound.gl.Main3D --dest "$WORK/out" --app-version 3.0 \
  --vendor "Yang Torres Aguilera" --copyright "Copyright (c) 2026 Yang Torres Aguilera" \
  --description "HOMEBOUND 3D" --mac-package-identifier com.yangtorres.homebound3d \
  --add-modules java.base,java.desktop,java.logging,java.management,jdk.management,jdk.unsupported,java.xml,java.prefs \
  --jlink-options "--strip-debug --no-man-pages --no-header-files" \
  --icon "$HERE/HOMEBOUND.icns"
# the jpackage launcher cannot start an OpenGL window on the first thread reliably: use the bundled java instead
cat > "$WORK/out/HOMEBOUND.app/Contents/MacOS/HOMEBOUND" <<'LAUNCH'
#!/bin/sh
# HOMEBOUND 3D: starts the bundled Java runtime with the OpenGL window on the first thread
DIR="$(cd "$(dirname "$0")/.." && pwd)"
cd "$HOME"
exec "$DIR/runtime/Contents/Home/bin/java" -XstartOnFirstThread -Xmx2g -Dapple.awt.application.name=HOMEBOUND -jar "$DIR/app/Homebound3D.jar" "$@"
LAUNCH
chmod +x "$WORK/out/HOMEBOUND.app/Contents/MacOS/HOMEBOUND"
PL="$WORK/out/HOMEBOUND.app/Contents/Info.plist"
plutil -replace LSApplicationCategoryType -string public.app-category.games "$PL"
plutil -remove NSMicrophoneUsageDescription "$PL" 2>/dev/null || true
codesign --force --deep -s - "$WORK/out/HOMEBOUND.app"
codesign --verify --deep "$WORK/out/HOMEBOUND.app"
rm -f HOMEBOUND-3D-macOS.zip
ditto -c -k --sequesterRsrc --keepParent "$WORK/out/HOMEBOUND.app" HOMEBOUND-3D-macOS.zip
rm -rf "$WORK"
echo "built HOMEBOUND-3D-macOS.zip"
