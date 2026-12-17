# CarLink Shiro

The [Shiro fork](https://github.com/KhrisnaIndrawan/CarLink-Shiro) keeps its changes on
`main`. [CarLink](https://github.com/F-e-n-y-x/CarLink) is the upstream project.
The Shiro release uses package `com.carlink.shiro` and a separate signing key. It can
coexist with the original app and the wireless test APK. Pause automatic connection
in other projection apps while testing. Permissions and hotspot details are separate.

## Wireless CarPlay

On Wi-Fi Direct, an empty client list gets a 12-second grace period. Decrypted audio or
video arriving after the first two seconds can invalidate a stale client list. A closed
AirPlay socket still triggers recovery. The app re-arms its StartSession retry on each
new connection attempt.

For the car hotspot, the engine uses IPv4. A late join can trigger one extra StartSession
request. If discovery stays silent after both setup messages, the app requests it again
after 15 seconds. CarLink allows at least 32 seconds for this join and respects the
engine's own retry after its 30-second TCP timeout. The overall deadline remains bounded.

For an on-device check, choose each method under **Settings → Connection** and test
music and navigation with the car parked. Save **Diagnostics → Share log** privately
after a drop and note its time. Emulator startup cannot establish radio reliability.

## Build a signed release

Use JDK 25, Android SDK 36 and 37.1, CMake 3.22.1 and NDK 29.0.14206865. Set
`ANDROID_HOME` to the SDK. The Shiro script uses NDK 29 for both engines. Other builds
keep DiPlay's default NDK unless you pass `-Pcarlink.diplayNdkVersion=29.0.14206865`.

Keep the following inputs outside Git under `~/.local/share/carlink-shiro/` or the
directory named by `SHIRO_PRIVATE_DIR`. Restrict access to your account.

| File | Purpose |
| --- | --- |
| `release.p12` | Android release keystore with alias `shiro` |
| `release.password` | Single-line store and key password |
| `carplay/offline-mfi/certificate.p7b` and `carplay/offline-mfi/identity.pk8` | Locally supplied [CarPlay authentication files](BUILDING.md#carplay-authentication-files-not-in-git) |

Back up the keystore and its password securely. Keep the same key for future updates.
Existing signing environments can set `ANDROID_KEYSTORE_PATH`, `ANDROID_KEY_ALIAS`,
`ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_PASSWORD` and `DIPLAY_AUTH_ASSETS_DIR`.
CarPlay authentication files are bundled in the APK and can be extracted. Keep these
builds private. The Android release signing key stays outside the APK.

```sh
./scripts/shiro-release.sh
```

The output is `app/build/outputs/apk/release/app-release.apk`. The script builds locally
and never publishes. The original project's in-app updater only applies to its own
package and signature. Install subsequent Shiro builds manually.

## Merge upstream changes

After a fresh clone, add the original project once.

```sh
git clone https://github.com/KhrisnaIndrawan/CarLink-Shiro.git
cd CarLink-Shiro
git remote add upstream https://github.com/F-e-n-y-x/CarLink.git
git config remote.pushDefault origin
```

Start each update with a clean working tree. Review the changes on a separate branch.

```sh
git switch main
git pull --ff-only origin main
git fetch --no-tags upstream main
git log --oneline main..upstream/main
git switch -c "sync/carlink-$(git rev-parse --short upstream/main)"
git merge upstream/main
```

Resolve any conflicts, check the [vendor changes](VENDOR_CHANGES.md) and run the
[test suites](BUILDING.md#build-and-test) and Shiro release build. Push the tested
branch to `origin` and merge it into the fork's `main` with a merge commit so Git
retains the shared upstream history. For a pull request, choose **KhrisnaIndrawan/CarLink-Shiro**
as the base repository.
