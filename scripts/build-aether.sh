#!/usr/bin/env bash
# Build Aether Core for Android arm64 + armeabi-v7a + x86_64.
# Runs in GitHub Actions CI.  Outputs a native-lib-style directory
# that gets merged into app/src/main/jniLibs/.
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

AETHER_REPO="https://github.com/CluvexStudio/Aether.git"

echo "=== Building Aether Core for Android ==="

rustup --version
cargo --version

# Need Android NDK
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
    if [ -d "${ANDROID_HOME:-}/ndk" ]; then
        ANDROID_NDK_HOME=$(ls -d "$ANDROID_HOME/ndk/"* 2>/dev/null | sort -V | tail -1)
    fi
fi
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
    echo "ERROR: ANDROID_NDK_HOME not set and no NDK found"
    exit 1
fi
echo "NDK: $ANDROID_NDK_HOME"

# Add Rust Android targets
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android

# Find the NDK toolchain bin
TOOLCHAIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64"
if [ ! -d "$TOOLCHAIN" ]; then
    echo "ERROR: NDK toolchain not found at $TOOLCHAIN"
    exit 1
fi

# Detect API level (minimum 21)
API=21

# Clone Aether
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
cd "$WORK"
git clone --depth 1 "$AETHER_REPO" aether
cd aether

# Configure Cargo for cross-compilation
mkdir -p .cargo
cat > .cargo/config.toml <<EOF
[target.aarch64-linux-android]
linker = "$TOOLCHAIN/bin/aarch64-linux-android${API}-clang"

[target.armv7-linux-androideabi]
linker = "$TOOLCHAIN/bin/armv7a-linux-androideabi${API}-clang"

[target.x86_64-linux-android]
linker = "$TOOLCHAIN/bin/x86_64-linux-android${API}-clang"
EOF

export CC_aarch64_linux_android="$TOOLCHAIN/bin/aarch64-linux-android${API}-clang"
export CXX_aarch64_linux_android="$TOOLCHAIN/bin/aarch64-linux-android${API}-clang++"
export AR_aarch64_linux_android="$TOOLCHAIN/bin/llvm-ar"

export CC_armv7_linux_androideabi="$TOOLCHAIN/bin/armv7a-linux-androideabi${API}-clang"
export CXX_armv7_linux_androideabi="$TOOLCHAIN/bin/armv7a-linux-androideabi${API}-clang++"
export AR_armv7_linux_androideabi="$TOOLCHAIN/bin/llvm-ar"

export CC_x86_64_linux_android="$TOOLCHAIN/bin/x86_64-linux-android${API}-clang"
export CXX_x86_64_linux_android="$TOOLCHAIN/bin/x86_64-linux-android${API}-clang++"
export AR_x86_64_linux_android="$TOOLCHAIN/bin/llvm-ar"

# Build for each target
declare -A TARGETS=(
    ["aarch64-linux-android"]="arm64-v8a"
    ["armv7-linux-androideabi"]="armeabi-v7a"
    ["x86_64-linux-android"]="x86_64"
)

for target in "${!TARGETS[@]}"; do
    abi="${TARGETS[$target]}"
    echo "--- Building for $abi ($target) ---"
    cargo build --release --target "$target"
    mkdir -p "$OUT/$abi"
    cp "target/$target/release/aether" "$OUT/$abi/libaether.so"
    echo "  -> $OUT/$abi/libaether.so ($(stat -c%s "$OUT/$abi/libaether.so") bytes)"
done

echo "=== Aether build complete ==="
ls -laR "$OUT"
