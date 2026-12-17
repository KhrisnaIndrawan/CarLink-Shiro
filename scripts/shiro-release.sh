#!/usr/bin/env bash
# Build a signed local release without publishing an APK or changing any Git refs.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."

private_dir="${SHIRO_PRIVATE_DIR:-$HOME/.local/share/carlink-shiro}"
export ANDROID_KEYSTORE_PATH="${ANDROID_KEYSTORE_PATH:-$private_dir/release.p12}"
export ANDROID_KEY_ALIAS="${ANDROID_KEY_ALIAS:-shiro}"
export DIPLAY_AUTH_ASSETS_DIR="${DIPLAY_AUTH_ASSETS_DIR:-$private_dir/carplay}"
if [[ -z "${ANDROID_KEYSTORE_PASSWORD:-}" && -r "$private_dir/release.password" ]]; then
    ANDROID_KEYSTORE_PASSWORD="$(<"$private_dir/release.password")"
fi
: "${ANDROID_KEYSTORE_PASSWORD:?Provide a release password as described in docs/SHIRO.md}"
export ANDROID_KEYSTORE_PASSWORD
export ANDROID_KEY_PASSWORD="${ANDROID_KEY_PASSWORD:-$ANDROID_KEYSTORE_PASSWORD}"
for asset in "$ANDROID_KEYSTORE_PATH" "$DIPLAY_AUTH_ASSETS_DIR"/offline-mfi/{certificate.p7b,identity.pk8}; do
    if [[ ! -s "$asset" ]]; then
        echo "Missing private release input $asset. See docs/SHIRO.md." >&2
        exit 1
    fi
done

./gradlew --no-daemon --no-configuration-cache \
    -Pcarlink.applicationId=com.carlink.shiro \
    -Pcarlink.diplayNdkVersion=29.0.14206865 \
    -Pcarlink.abiSplits=false :app:assembleRelease
