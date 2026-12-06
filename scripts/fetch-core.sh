#!/usr/bin/env bash
# Downloads the Xray core (libv2ray.aar) and geo data files needed to build the app locally.
set -e
cd "$(dirname "$0")/.."
mkdir -p app/libs app/src/main/assets
curl -fL --retry 3 -o app/libs/libv2ray.aar https://github.com/2dust/AndroidLibXrayLite/releases/latest/download/libv2ray.aar
curl -fL --retry 3 -o app/src/main/assets/geoip.dat https://github.com/Loyalsoldier/v2ray-rules-dat/releases/latest/download/geoip.dat
curl -fL --retry 3 -o app/src/main/assets/geosite.dat https://github.com/Loyalsoldier/v2ray-rules-dat/releases/latest/download/geosite.dat
echo "Done."
