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

# Unpack classes.jar, remove go/ package, repack
mkdir -p "${WORK}/classes"
unzip -q "${WORK}/aar/classes.jar" -d "${WORK}/classes"
rm -rf "${WORK}/classes/go"
(cd "${WORK}/classes" && zip -q -r "${WORK}/aar/classes.jar" .)

# Remove libgojni.so from all ABIs
find "${WORK}/aar" -name "libgojni.so" -delete 2>/dev/null || true

# Repack the AAR
(cd "${WORK}/aar" && zip -q -r "${WORK}/stripped.aar" .)

cp "${WORK}/stripped.aar" "$OUT_AAR"
echo "Prepared: $OUT_AAR ($(du -h "$OUT_AAR" | cut -f1))"
