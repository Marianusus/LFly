#!/bin/sh
# Wraps the release binaries into LFly-VERSION-x86_64.AppImage (Linux, run from desktop/native after
# `cargo build --release` and `cargo build --release -p lfly-web`). One file: make it executable and
# open it. lfly-web sits next to lfly inside it, where the app looks for it. The system libraries
# (ALSA, Vulkan, Wayland/X11, WebKitGTK for the sign-in window) come from the computer, as with the
# .tar.gz. [APPIMAGETOOL] is the path of appimagetool, downloaded by the caller.
set -e
cd "$(dirname "$0")/.."
VERSION=$(sed -n 's/^version = "\(.*\)"/\1/p' Cargo.toml | head -1)
TOOL=${APPIMAGETOOL:-appimagetool}
OUT=target/release/appimage
DIR="$OUT/LFly.AppDir"
rm -rf "$OUT"
mkdir -p "$DIR/usr/bin"
cp target/release/lfly "$DIR/usr/bin/lfly"
if [ -x target/release/lfly-web ]; then cp target/release/lfly-web "$DIR/usr/bin/lfly-web"; fi
cp ../app/src-tauri/icons/128x128@2x.png "$DIR/lfly.png"
cat > "$DIR/lfly.desktop" <<'EOF'
[Desktop Entry]
Type=Application
Name=LFly
Comment=Music, mixes and lyrics
Exec=lfly
Icon=lfly
Categories=AudioVideo;Audio;Player;
StartupWMClass=lfly-native
Terminal=false
EOF
cat > "$DIR/AppRun" <<'EOF'
#!/bin/sh
HERE="$(dirname "$(readlink -f "$0")")"
exec "$HERE/usr/bin/lfly" "$@"
EOF
chmod +x "$DIR/AppRun"
ARCH=x86_64 "$TOOL" --no-appstream "$DIR" "$OUT/LFly-$VERSION-x86_64.AppImage"
