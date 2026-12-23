#!/usr/bin/env bash
# Download Psiphon tunnel core AAR and strip Go runtime classes + native lib
# that conflict with libv2ray.aar (both are built with gomobile bind).
set -euo pipefail

VERSION="2.0.44"
REPO_URL="https://raw.github.com/Psiphon-Labs/psiphon-tunnel-core-Android-library/master"
AAR_URL="${REPO_URL}/ca/psiphon/psiphontunnel/${VERSION}/psiphontunnel-${VERSION}.aar"
OUT_DIR="app/libs/psiphon"
OUT_AAR="${OUT_DIR}/psiphontunnel-${VERSION}.aar"

mkdir -p "$OUT_DIR"

# Skip if already prepared
if [ -f "$OUT_AAR" ]; then
    echo "Psiphon AAR already prepared at $OUT_AAR"
    exit 0
fi

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

echo "Downloading psiphontunnel-${VERSION}.aar ..."
curl -fsSL -o "$WORK/original.aar" "$AAR_URL"

echo "Stripping duplicate Go runtime classes and native libs ..."
cd "$WORK"
mkdir stripped
cd stripped
unzip -q ../original.aar

# Remove Go mobile runtime classes (already in libv2ray.aar)
rm -rf classes.jar.tmp
mkdir classes.jar.tmp
cd classes.jar.tmp
unzip -q ../classes.jar
# Remove go/ package (Seq, Universe, error, etc.)
rm -rf go/
# Repack classes.jar without go/
zip -q -r ../classes.jar .
cd ..
rm -rf classes.jar.tmp

# Remove libgojni.so from all ABIs (already in libv2ray.aar)
find jni/ -name "libgojni.so" -delete 2>/dev/null || true

# Repack the AAR
rm -f ../stripped.aar
zip -q -r ../stripped.aar .

cd "$OLDPWD"
cp "$WORK/stripped.aar" "$OUT_AAR"
echo "Prepared: $OUT_AAR"
