#!/usr/bin/env bash
# Build a signed local release without publishing an APK or changing any Git refs.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."

if [[ $# -gt 1 || ( $# -eq 1 && "$1" != --prepare-update ) ]]; then
    echo "Usage: $0 [--prepare-update]" >&2
    exit 2
fi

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

[[ "${1:-}" == --prepare-update ]] || exit 0

# Match the package, version and single signer that the installed updater will accept.
apk=app/build/outputs/apk/release/app-release.apk
tools="$(ls -d "${ANDROID_HOME:?Set ANDROID_HOME}"/build-tools/*/ | sort -V | tail -n1)"
version="$(sed -n 's/^carlink\.shiroVersion=//p' gradle.properties)"
[[ "$version" =~ ^[0-9]{1,4}\.[0-9]{1,2}\.[0-9]{1,2}$ ]] || { echo "Invalid carlink.shiroVersion" >&2; exit 1; }
IFS=. read -r major minor patch <<<"$version"
code=$((10#$major * 10000 + 10#$minor * 100 + 10#$patch))
badging="$("${tools}aapt2" dump badging "$apk")"
if [[ "$badging" != *"package: name='com.carlink.shiro' versionCode='$code' versionName='$version'"* ||
      "$badging" == *"application-debuggable"* ]]; then
    echo "Expected a Shiro release for $version ($code)." >&2
    exit 1
fi
pin="$(sed -n 's/.*const val SHIRO_CERT_SHA256 = "\([0-9A-Fa-f:]*\)".*/\1/p' \
    app/src/main/java/com/carlink/app/update/UpdateVerifier.kt | tr -d ':' | tr 'A-F' 'a-f')"
signers="$("${tools}apksigner" verify --print-certs "$apk" |
    sed -nE 's/^(Signer #[0-9]+|V[0-9.]+ Signer:) certificate SHA-256 digest: //p' | tr -d ': ' | tr 'A-F' 'a-f' | sort -u)"
if [[ ${#pin} -ne 64 || "$signers" != "$pin" ]]; then
    echo "APK certificate does not match the pinned Shiro key." >&2
    exit 1
fi
listing="$(unzip -Z1 "$apk")"
if grep -qiE '^assets/(release/|.*\.(jks|keystore|p12|pfx|password)$|.*signing\.env$)' <<<"$listing"; then
    echo "Unexpected signing files in APK assets." >&2
    exit 1
fi
if unzip -p "$apk" 'lib/*/*.so' | LC_ALL=C grep -aF "$(pwd -P)/" >/dev/null; then
    echo "Local build paths remain in native libraries. Check the NDK and stripReleaseDebugSymbols." >&2
    exit 1
fi

asset="CarLink-Shiro-$version-release.apk"
mkdir -p build/shiro
install -m 600 "$apk" "build/shiro/$asset"
(
    cd build/shiro
    if command -v sha256sum >/dev/null; then
        sha256sum "$asset"
    else
        shasum -a 256 "$asset"
    fi > "$asset.sha256"
)
echo "Ready for v$version-shiro.1 in build/shiro: $asset and $asset.sha256"
