#!/usr/bin/env bash
# Download Psiphon tunnel core AAR and strip Go runtime classes + native lib
# that conflict with libv2ray.aar (both are built with gomobile bind).
set -euo pipefail

VERSION="2.0.44"
REPO_URL="https://raw.github.com/Psiphon-Labs/psiphon-tunnel-core-Android-library/master"
AAR_URL="${REPO_URL}/ca/psiphon/psiphontunnel/${VERSION}/psiphontunnel-${VERSION}.aar"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_DIR="$(dirname "$SCRIPT_DIR")"
OUT_DIR="${PROJECT_DIR}/app/libs/psiphon"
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
curl -fsSL -o "${WORK}/original.aar" "$AAR_URL"

echo "Stripping duplicate Go runtime classes and native libs ..."

# Unpack the AAR
mkdir -p "${WORK}/aar"
unzip -q "${WORK}/original.aar" -d "${WORK}/aar"

# Strip go/ package from ALL jar files in the AAR
for jarfile in "${WORK}/aar/"*.jar; do
    [ -f "$jarfile" ] || continue
    jarname=$(basename "$jarfile")
    echo "  Stripping go/ from $jarname ..."
    mkdir -p "${WORK}/jar_tmp"
    unzip -q "$jarfile" -d "${WORK}/jar_tmp"
    rm -rf "${WORK}/jar_tmp/go"
    rm -f "$jarfile"
    (cd "${WORK}/jar_tmp" && zip -q -r "$jarfile" .)
    rm -rf "${WORK}/jar_tmp"
done

# Rename libgojni.so to libpsiphon.so (keep Psiphon's native methods, avoid clash with V2Ray's libgojni.so)
find "${WORK}/aar" -name "libgojni.so" | while read f; do
    dir=$(dirname "$f")
    echo "  Renaming $f -> ${dir}/libpsiphon.so"
    mv "$f" "${dir}/libpsiphon.so"
done

# Also check for libs/ directory inside AAR (some AARs use libs/ instead of jni/)
if [ -d "${WORK}/aar/libs" ]; then
    for jarfile in "${WORK}/aar/libs/"*.jar; do
        [ -f "$jarfile" ] || continue
        jarname=$(basename "$jarfile")
        echo "  Stripping go/ from libs/$jarname ..."
        mkdir -p "${WORK}/jar_tmp"
        unzip -q "$jarfile" -d "${WORK}/jar_tmp"
        rm -rf "${WORK}/jar_tmp/go"
        rm -f "$jarfile"
        (cd "${WORK}/jar_tmp" && zip -q -r "$jarfile" .)
        rm -rf "${WORK}/jar_tmp"
    done
fi

# Repack the AAR
(cd "${WORK}/aar" && zip -q -r "${WORK}/stripped.aar" .)

cp "${WORK}/stripped.aar" "$OUT_AAR"

echo "Prepared: $OUT_AAR ($(du -h "$OUT_AAR" | cut -f1))"
echo "Contents:"
unzip -l "$OUT_AAR" | grep -E '\.jar|\.so|go/' | head -20 || true
