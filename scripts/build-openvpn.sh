#!/usr/bin/env bash
# Builds the OpenVPN 2.6 binary (libovpnexec.so) + libopenvpn.so from ics-openvpn with the NDK.
# Usage: build-openvpn.sh <ics-openvpn checkout> <output dir>
set -euo pipefail
ICS="$(cd "$1" && pwd)"
OUT="$(mkdir -p "$2" && cd "$2" && pwd)"
NDK="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:-}}"
[ -d "$NDK" ] || { echo "NDK not found"; exit 1; }
echo "Using NDK: $NDK"
STRIP="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
READELF="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf"

for ABI in ${ABIS:-arm64-v8a armeabi-v7a x86_64}; do
  B="$PWD/ovpn-build-$ABI"
  # ics-openvpn skips the OpenVPN 3 / SWIG parts when the output dir looks like a "skeleton" build
  LIBOUT="$B/build/intermediates/cmake/skeletonRelease/obj/$ABI/"
  cmake -S "$ICS/main/src/main/cpp" -B "$B" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-24 -DANDROID_STL=c++_static \
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DCMAKE_LIBRARY_OUTPUT_DIRECTORY="$LIBOUT" -DCMAKE_RUNTIME_OUTPUT_DIRECTORY="$LIBOUT"
  cmake --build "$B" --target libovpnexec.so -j"$(nproc)"
  mkdir -p "$OUT/$ABI"
  cp "$LIBOUT/libovpnexec.so" "$LIBOUT/libopenvpn.so" "$OUT/$ABI/"
  # copy any other non-system shared library the binary needs
  for lib in $("$READELF" -d "$LIBOUT/libopenvpn.so" "$LIBOUT/libovpnexec.so" | sed -n 's/.*Shared library: \[\(.*\)\]/\1/p' | sort -u); do
    if [ -f "$LIBOUT/$lib" ]; then cp "$LIBOUT/$lib" "$OUT/$ABI/"; fi
  done
  "$STRIP" --strip-unneeded "$OUT/$ABI/"*.so
  echo "== $ABI"; ls -la "$OUT/$ABI"; "$READELF" -d "$OUT/$ABI/libovpnexec.so" | grep NEEDED || true
done
