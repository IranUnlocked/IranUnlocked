#!/usr/bin/env bash
# Download pre-built Aether Core binaries for Android.
# Fetches from CluvexStudio/Aether GitHub releases.
#
# The binary is bundled as "libaether.so" so Android extracts it
# automatically; at runtime AetherVpnService finds it via
# applicationInfo.nativeLibraryDir and execs it as a subprocess.
#
# Usage:  bash scripts/build-aether.sh <output-dir>
set -euo pipefail

OUT_ARG="${1:?usage: build-aether.sh <output-dir>}"
mkdir -p "$OUT_ARG"
OUT="$(cd "$OUT_ARG" && pwd)"

REPO="CluvexStudio/Aether"
# Fetch latest release tag
TAG=$(curl -fsSL "https://api.github.com/repos/$REPO/releases/latest" | grep '"tag_name"' | sed 's/.*"tag_name": *"//;s/".*//')
echo "=== Downloading Aether Core $TAG for Android ==="

BASE_URL="https://github.com/$REPO/releases/download/$TAG"

declare -A ASSETS=(
    ["arm64-v8a"]="aether-android-arm64.tar.gz"
    ["armeabi-v7a"]="aether-android-armv7.tar.gz"
    ["x86_64"]="aether-android-x86_64.tar.gz"
)

TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

for abi in "${!ASSETS[@]}"; do
    asset="${ASSETS[$abi]}"
    echo "--- Downloading $asset for $abi ---"
    curl -fL --retry 3 -o "$TMP/$asset" "$BASE_URL/$asset"
    mkdir -p "$OUT/$abi"
    tar -xzf "$TMP/$asset" -C "$TMP"
    # Find the aether binary (could be at root or in a subdirectory)
    BINARY=$(find "$TMP" -name "aether" -type f ! -name "*.tar.gz" | head -1)
    if [ -z "$BINARY" ]; then
        echo "ERROR: aether binary not found in $asset"
        exit 1
    fi
    cp "$BINARY" "$OUT/$abi/libaether.so"
    chmod +x "$OUT/$abi/libaether.so"
    echo "  -> $OUT/$abi/libaether.so ($(stat -c%s "$OUT/$abi/libaether.so") bytes)"
    # Clean tmp for next iteration
    find "$TMP" -mindepth 1 -not -name "*.tar.gz" -delete 2>/dev/null || true
done

echo "=== Aether download complete ==="
ls -laR "$OUT"
