# CarLink Shiro

The [Shiro fork](https://github.com/KhrisnaIndrawan/CarLink-Shiro) keeps its changes on
`main`. [CarLink](https://github.com/F-e-n-y-x/CarLink) is the upstream project.
The Shiro release uses package `com.carlink.shiro` and a separate signing key. It can
coexist with the original app and the wireless test APK. Pause automatic connection
in other projection apps while testing. Permissions and hotspot details are separate.

## Update CarLink Shiro

On Shiro 1.0.18, download the APK from [the latest Shiro release](https://github.com/KhrisnaIndrawan/CarLink-Shiro/releases/latest)
and install it over the existing app. Keep the existing app installed to keep its settings.
From 1.0.19, choose **Settings → About → Check for updates**. When an update is available,
tap **Download & install**. Android may ask for permission to install from this source.

Automatic checks are on by default. They run at most once every six hours when Home
resumes after setup with no active or pending projection. Downloads require approval.
Both stable checks and **Get test versions** use only `KhrisnaIndrawan/CarLink-Shiro`.
Test versions include GitHub pre-releases and are off by default. If GitHub rate-limits
its API, stable checks use the same fork's public latest-release redirect and check
both asset headers. Release notes may be unavailable in that case.

The updater checks the SHA-256 checksum, package name, higher Android version code
and Shiro signing certificate before installation. Debug builds, field builds and
builds signed with another key have updates disabled. The original `com.carlink.app`
package keeps its own release source and certificate.

## Remote diagnostics

On Shiro 1.0.20 or later, open **Diagnostics** from Home while parked. Read submitted
reports at [CarLink-Shiro Issues](https://github.com/KhrisnaIndrawan/CarLink-Shiro/issues)
from any phone or computer. Closed reports appear under **Closed**. The repository
is public. Anyone can read a published issue and see the GitHub account that posted it.

### Review a report

1. Tap **Report on GitHub** in Diagnostics. Review the device and connection details
   and the log excerpt. A phone name, vehicle brand or other identifying details may
   still appear. Keep full logs, passwords, tokens and network information private.
2. Choose **Phone QR** to scan the form with a phone or **Open GitHub** to use the
   stereo browser. Opening the link shares the prefilled fields with GitHub. A QR
   link has room for fewer details. Anyone who scans it can see those details.
3. Sign in to GitHub, edit the form, remove private details and submit it. Opening a
   form does not publish an issue. No access token is needed for this flow.

### Optional automatic reports

Automatic reports start **off**. On a signed Shiro release, the fork owner can set
them up once per stereo. Use only a stereo and keyboard you trust.

1. Open **Diagnostics → Automatic reports → Set up reporting**. Scan the code or
   [create a fine-grained token on GitHub](https://github.com/settings/personal-access-tokens/new?name=CarLink+Shiro+reports&target_name=KhrisnaIndrawan&issues=write).
2. Choose the owner **KhrisnaIndrawan**, **Only select repositories** and
   **CarLink-Shiro**. Give **Issues** [read and write access](https://docs.github.com/en/rest/issues/issues#create-an-issue).
   Leave other permissions at their defaults. Pick an expiry. Anyone with the
   token can act on issues with your permissions. Never put it in an issue or chat.
3. Tap **Enter token**, enter it privately on the stereo, then **Enable public reports**.
   Shiro checks GitHub access without creating a test issue. GitHub confirms write
   permission on the first post. Shiro encrypts the token with Android Keystore and
   sends it only to `api.github.com`. Setup fails if secure storage is unavailable.
4. Check **Automatic reports** for pending events, errors and the last posted issue.
   If the token expires or access is denied, reporting turns off and clears unsent
   events. Repeat setup with a new token. **Turn off and clear queue** removes the
   local credential and unsent events. An upload that already reached GitHub may
   finish. Existing public issues remain. [Revoke unused tokens on GitHub](https://github.com/settings/personal-access-tokens).

### What gets sent

- **DROPPED** records a working projection that started retrying. **FAILED** records
  a connection attempt that ended in failure. A drop followed by unsuccessful
  recovery can count as both. A normal disconnect, a setup prompt and repeated
  retries before reconnection do not generate drop reports. Shiro also excludes
  planned CarPlay restarts for instrument-cluster changes.
- Each issue lists first and last event times in UTC to the minute, counts, Shiro
  version, Android API level, projection engine, transport, wireless path, failure
  reason, stage and an optional CarPlay signal. A random receipt identifies one
  batch for retry checks. The automatic summary excludes logs, free text, phone
  and vehicle names, addresses,
  Wi-Fi names, credentials and device identifiers. The codes show what Shiro observed.
  They cannot establish the physical cause of an interruption.
- The first batch waits at least one minute. Android waits for connectivity and
  retries temporary network or rate-limit failures. A car hotspot may have no
  internet access. A successful upload starts a six-hour cooldown. Later events
  queue separately. Each batch keeps eight distinct combinations and counts the
  remaining events together. If delivery was interrupted, Shiro checks the newest
  30 issues and pull requests (including closed ones) for its receipt before retrying.
  This reduces duplicates but cannot guarantee exactly-once delivery.

### Reading the codes

CarPlay can report `LINK_TOO_WEAK` when an established session ends. The code
does not measure Wi-Fi signal strength. Use the additional signal when available.

| Code | What Shiro observed |
| --- | --- |
| `EVENT_PEER_EOF` | The peer closed the AirPlay event stream. Its reason is unknown. |
| `EVENT_IO_FAILED` | Shiro could not read, answer or parse an AirPlay event. |
| `EVENT_DECRYPT_FAILED` | Shiro could not decrypt a record on the event channel. |
| `SESSION_ENDED` | The session closed without a more specific event-channel cause. |
| `TRANSPORT_ERROR` | The CarPlay transport reported an error. |
| `PHONE_NEVER_REACHED_CAR` | After initial authentication, the iPhone did not open the AirPlay TCP connection. Check the reported network path. |
| `WIFI_SETUP_FAILED` | Check the selected wireless method, hotspot state and saved network details. |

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
`ANDROID_HOME` to the SDK. The Shiro script uses NDK 29 for both engines and APK
packaging so the packaged native libraries omit local debug paths. Other builds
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
CarPlay authentication files are bundled in the APK and can be extracted. Keep any
build containing private authentication files private. The Android release signing key
stays outside the APK.

```sh
./scripts/shiro-release.sh
```

The output is `app/build/outputs/apk/release/app-release.apk`. The script runs locally
and never publishes.

## Publish a Shiro update

1. Increase `carlink.shiroVersion` in [gradle.properties](../gradle.properties) for
   every new APK, including pre-releases. Use `X.Y.Z` with Y and Z below 100. Android's
   version code is `X * 10000 + Y * 100 + Z`. Changing just the tag suffix keeps the
   same version code and will never trigger an update.
2. Run the [tests](BUILDING.md#build-and-test) and `./scripts/shiro-release.sh --prepare-update`.
   This checks the package, version and pinned signing certificate, then writes
   `CarLink-Shiro-X.Y.Z-release.apk` and `CarLink-Shiro-X.Y.Z-release.apk.sha256`
   to `build/shiro/`. Test the APK and push its source to the fork.
3. [Create a release in the fork](https://github.com/KhrisnaIndrawan/CarLink-Shiro/releases/new)
   at that exact commit. Tag it `vX.Y.Z-shiro.1` and attach both files unchanged.
   Put driver-facing notes above a line containing `<!-- more -->` and install details
   below it. Mark a stable release as latest, or mark a test build as a pre-release.
   The upstream `scripts/release.sh` uses the original project's package and key.
4. Check that the public [latest release](https://github.com/KhrisnaIndrawan/CarLink-Shiro/releases/latest)
   shows the expected stable version. Verify **Settings → About → Check for updates**
   on a Shiro release with the updater enabled.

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
