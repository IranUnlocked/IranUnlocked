#!/usr/bin/env bash
# Build Psiphon ConsoleClient for Android arm64 + armeabi-v7a.
# Runs in GitHub Actions CI.  Outputs a native-lib-style directory
# that gets merged into app/src/main/jniLibs/.
#
# Usage:  bash scripts/build-psiphon-cli.sh <output-dir>
#
# The binary is bundled as "libpsiphoncli.so" so Android extracts it
# automatically; at runtime PsiphonVpnService finds it via
# applicationInfo.nativeLibraryDir and execs it as a subprocess.
set -euo pipefail

OUT="${1:?usage: build-psiphon-cli.sh <output-dir>}"
PSIPHON_VERSION="v2.0.28"   # last tag with ConsoleClient in releases
PSIPHON_REPO="github.com/Psiphon-Labs/psiphon-tunnel-core"

echo "=== Building Psiphon ConsoleClient for Android ==="

# Need Go 1.21+
go version

# Need Android NDK
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
    # Try to find it
    if [ -d "$ANDROID_HOME/ndk" ]; then
        ANDROID_NDK_HOME=$(ls -d "$ANDROID_HOME/ndk/"* 2>/dev/null | sort -V | tail -1)
    fi
fi
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
    echo "Installing Android NDK..."
    yes | "$ANDROID_HOME"/cmdline-tools/latest/bin/sdkmanager "ndk;27.2.12479018" > /dev/null 2>&1 || true
    ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.2.12479018"
fi
echo "NDK: $ANDROID_NDK_HOME"

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

mkdir -p "$OUT"

# Clone psiphon-tunnel-core
echo "Cloning psiphon-tunnel-core..."
git clone --depth 1 --branch "$PSIPHON_VERSION" \
    "https://${PSIPHON_REPO}.git" "$WORK/psiphon" 2>/dev/null || \
git clone --depth 1 "https://${PSIPHON_REPO}.git" "$WORK/psiphon"

cd "$WORK/psiphon"

# Build for each Android ABI
declare -A TARGETS=(
    ["arm64-v8a"]="arm64:aarch64-linux-android"
    ["armeabi-v7a"]="arm:armv7a-linux-androideabi"
)

API=21  # min API

for abi in "${!TARGETS[@]}"; do
    IFS=: read -r goarch triple <<< "${TARGETS[$abi]}"
    echo "--- Building for $abi (GOARCH=$goarch) ---"

    # Find the right NDK toolchain
    TOOLCHAIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64"
    CC="${TOOLCHAIN}/bin/${triple}${API}-clang"
    CXX="${TOOLCHAIN}/bin/${triple}${API}-clang++"

    if [ ! -f "$CC" ]; then
        echo "Warning: CC not found at $CC, trying CGO_ENABLED=0"
        CGO_ENABLED=0 GOOS=android GOARCH=$goarch \
            go build -trimpath -ldflags="-s -w" \
            -o "$OUT/$abi/libpsiphoncli.so" \
            ./ConsoleClient
    else
        CGO_ENABLED=1 GOOS=android GOARCH=$goarch \
            CC="$CC" CXX="$CXX" \
            go build -trimpath -ldflags="-s -w" \
            -o "$OUT/$abi/libpsiphoncli.so" \
            ./ConsoleClient
    fi

    chmod +x "$OUT/$abi/libpsiphoncli.so"
    ls -lh "$OUT/$abi/libpsiphoncli.so"
done

echo "=== Psiphon CLI built successfully ==="
ls -laR "$OUT"
