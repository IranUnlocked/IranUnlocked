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

OUT_ARG="${1:?usage: build-psiphon-cli.sh <output-dir>}"
mkdir -p "$OUT_ARG"
OUT="$(cd "$OUT_ARG" && pwd)"
## Use shirokhorshid fork — has SkipCertVerify + CDN gate relaxation for Iran
PSIPHON_REPO="https://github.com/shirokhorshid/psiphon-tunnel-core.git"
PSIPHON_BRANCH="shirokhorshid"

echo "=== Building Psiphon ConsoleClient for Android ==="

# Need Go 1.22+
go version

# Need Android NDK
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
    if [ -d "${ANDROID_HOME:-}/ndk" ]; then
        ANDROID_NDK_HOME=$(ls -d "$ANDROID_HOME/ndk/"* 2>/dev/null | sort -V | tail -1)
    fi
fi
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
    echo "Installing Android NDK..."
    yes | "$ANDROID_HOME"/cmdline-tools/latest/bin/sdkmanager "ndk;27.2.12479018" > /dev/null 2>&1 || true
    ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.2.12479018"
fi
echo "NDK: $ANDROID_NDK_HOME"

TOOLCHAIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64"
if [ ! -d "$TOOLCHAIN" ]; then
    echo "ERROR: NDK toolchain not found at $TOOLCHAIN"
    exit 1
fi

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

# Clone psiphon-tunnel-core (shallow, master branch — tags don't work with go modules)
echo "Cloning psiphon-tunnel-core..."
git clone --depth 1 --branch "$PSIPHON_BRANCH" "$PSIPHON_REPO" "$WORK/psiphon"

cd "$WORK/psiphon"
echo "Psiphon commit: $(git rev-parse --short HEAD)"

# Build for each Android ABI
API=21

build_abi() {
    local abi="$1" goarch="$2" triple="$3" goarm="${4:-}"

    echo "--- Building for $abi (GOARCH=$goarch) ---"
    mkdir -p "$OUT/$abi"

    local cc="${TOOLCHAIN}/bin/${triple}${API}-clang"
    local cxx="${TOOLCHAIN}/bin/${triple}${API}-clang++"

    local env_vars=(
        "GOOS=android"
        "GOARCH=$goarch"
        "CGO_ENABLED=1"
        "CC=$cc"
        "CXX=$cxx"
    )
    if [ -n "$goarm" ]; then
        env_vars+=("GOARM=$goarm")
    fi

    if [ ! -f "$cc" ]; then
        echo "Warning: CC not found at $cc, trying CGO_ENABLED=0"
        env_vars=("GOOS=android" "GOARCH=$goarch" "CGO_ENABLED=0")
        if [ -n "$goarm" ]; then
            env_vars+=("GOARM=$goarm")
        fi
    fi

    env "${env_vars[@]}" \
        go build -trimpath -ldflags="-s -w -checklinkname=0" \
        -o "$OUT/$abi/libpsiphoncli.so" \
        ./ConsoleClient

    chmod +x "$OUT/$abi/libpsiphoncli.so"
    ls -lh "$OUT/$abi/libpsiphoncli.so"
}

build_abi "arm64-v8a"   "arm64" "aarch64-linux-android"
build_abi "armeabi-v7a" "arm"   "armv7a-linux-androideabi" "7"

echo "=== Psiphon CLI built successfully ==="
ls -laR "$OUT"
