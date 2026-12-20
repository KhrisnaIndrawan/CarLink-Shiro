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

## Keep ZLink from taking a phone connection

Starting with Shiro 1.0.25, open **Settings → Connection → Other projection apps**
while parked. **Not detected** means Android did not find either supported package
for this profile. **Enabled** means the app can run. It does not establish that
ZLink took the phone. A missing or disabled ZLink app needs no action.

1. Disconnect any active CarLink session. If ZLink actually opens or takes the
   Bluetooth or USB connection first, tap **ZLink** or **ZLink 5** and review the
   warning. Some stereos depend on ZLink for the external Bluetooth module.
2. Tap **Disable ZLink** to stop that package for Android user 0. The setting
   survives restarts and removing CarLink. ZLink stays installed with its data.
   Approving Android's debugging prompt gives CarLink shell access to the head unit.
   Use **Cancel** or **App info** if you prefer to manage the app yourself.
3. Check that the row says **Disabled**. Leave the stereo powered on for about
   15 seconds before restarting or turning off the ignition. Android 9
   [delays saving package changes](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-9.0.0_r1/services/core/java/com/android/server/pm/PackageManagerService.java#L2293-L2301)
   by [10 seconds](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-9.0.0_r1/services/core/java/com/android/server/pm/PackageManagerService.java#L1331).
   A power cut during that window can undo a change Android has already reported.
4. Try a fresh connection with the same phone and network. If the stereo loses
   Bluetooth, return to the same row, tap **Enable ZLink**, and open ZLink if
   needed. Allow the same time for Android to save the restored state.

CarLink uses its existing local ADB client on the head unit's loopback interface
(`127.0.0.1:5555`). It does not start ADB, request root, or enable network debugging.
If local ADB is unavailable, Android's **App info** may offer **Disable** or
**Enable**. **Force stop** is temporary. The sheet also shows the command for
an already authorized computer. For example, these are the Android user 0
commands for a default-enabled Shiro installation.

| Action | Command |
| --- | --- |
| Disable | `adb shell pm disable-user --user 0 com.zjinnova.zlink` |
| Restore default | `adb shell pm default-state --user 0 com.zjinnova.zlink` |

For an explicitly enabled app, restore with `pm enable` instead of
`pm default-state`. CarLink remembers that distinction for its own changes.
For a user-disabled package without a saved
default, **Enable** explicitly enables it. The other supported package is
`com.zjinnova.zlink5`. Other profiles and system-managed states use App info.

The design follows [Open Headunit's OEM app controls](https://github.com/andreknieriem/open-headunit/blob/aae6b0ab5337d14a60e5b304665bc0648021f7774/app/src/main/java/com/andrerinas/openheadunit/utils/OemAppManager.kt#L206-L259).
Shiro changes one exact package on confirmation and checks the result with
Android. It leaves startup scripts and system processes alone. It repeats
the stereo Bluetooth check because disabling ZLink can remove the service on
port 3152. The control never changes a pairing, hotspot, or firmware setting.

## Song details in ShiroOS

Starting with Shiro 1.0.27, Android Auto shares the current song with Android's media
session by default. The phone supplies the title, artist, cover and playback time.
An existing choice to disable this setting is preserved. Audio routing stays the same.

In ShiroOS, open **Settings → Music → Music from any app**, select **ShiroOS** and
allow notification access. Android grants access to other apps' notifications too.
Play a song in Android Auto or CarPlay and return to Home. With ShiroOS 2.53.2,
disconnecting CarPlay clears the previous track or shows the next active player.

## Sound in the floating panel

From Shiro 1.0.22, tap the floating CarLink button during projection. Use the
[volume slider](screenshots/switcher/switcher_panel-muted_car-landscape_dark.webp)
or tap the speaker to mute or unmute media. When Android enters call mode, the slider
adjusts call volume. On stereos with a fixed or inaccessible mixer, use the hardware
controls. A separate Bluetooth music player may have its own volume.

Open [Sound](screenshots/switcher/switcher_sound_car-landscape_dark.webp) to choose
**Through CarLink** or **Car’s Bluetooth**. This saves the same setting as
**Settings → Sound & voice** and takes effect on the next connection. The current
session continues uninterrupted. Android Auto on a detected BYD DiLink unit with
the BYD profile keeps its required Bluetooth music route.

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

From Shiro 1.0.23 the reviewed report can include the last CarPlay wireless
`step`. `rfcomm=dial` means Shiro started the Bluetooth connection. `rfcomm=up`
means it opened. `module=NONE` means the stereo probe found no separate
Bluetooth module. On Wi-Fi Direct, compare the requested `reqMHz` with the
measured `liveMHz`. An unknown reading means the driver did not expose a usable
frequency. On the car hotspot, `ch` gives the channel hint sent to the phone.
`ch=auto` means there was no specific channel to pass on.

From 1.0.24 the reviewed report can include these fields even after a stop
with no error on screen. They also fit in the short QR summary. Automatic
public reports keep their existing format.

| Field | How to read it |
| --- | --- |
| `frame=seen` | Shiro recorded the first CarPlay picture at least once during this session. `unseen` means the available log has no such evidence. |
| `retries` | The number of engine retries logged in the session. The remaining network fields describe the latest attempt. |
| `starts` | How many StartSession sends were visible in that hotspot attempt, including repeats. |
| `browse` | How many extra Bonjour searches ran. `mdns=seen` means a CarPlay control service appeared on the network. |
| `arp` | On a dedicated Android 9 hotspot, `initial` means an IPv4 neighbor entry existed at the first sample. `later` means one appeared later. `empty` means none was observed and `unavailable` means Android hid the table or it was unreadable. |

The first sample runs near startup and subsequent samples are ten seconds apart.
An entry can be stale or belong to another device. The check keeps only the
status and never sends or saves IP or hardware addresses. It does not affect
retries. A missing field can mean the relevant log lines have rotated out.

### Session and music diagnostics

From Shiro 1.0.26, open **Diagnostics** while parked and look for **Live session**
or **Last session**. The [example card](screenshots/diagnostics/diagnostics_last-drive_car-landscape_dark.webp)
uses simulated data. The counters survive log rotation. They cover one connection
request, including automatic retries, and reset on the next request or app process
restart. For an intermittent sound problem, review the report before starting
another connection. Note roughly when the sound cut out and whether the picture
froze at the same time.

**Phone QR** includes a compact summary. **Open GitHub** can include more detail.
Missing values mean Shiro had no observation or the link ran out of room.

| Reviewed report | How to read it |
| --- | --- |
| `up`, `firstFrame` | Total time with a picture, excluding recovery, and time from the request to the first picture. |
| `startRetries`, `drops`, `reconnects` | Retries before the first picture, interruptions after it and returns to a picture following an interruption. A normal stop and a planned display restart do not count as drops. |
| `underruns`, `lateDrops`, `maxGap`, `rebuffers` | CarPlay music output underruns, discarded late packets, longest observed packet gap and buffer refills after a stall. The detailed report also shows the longest output write, write errors and decoder drops. |
| `sampleEnd`, `sampleGap`, `sampleWrite` | End time from the request, longest packet gap and longest write in the most recent music sample with an underrun, rebuffer or write error. These let you compare events in the same sample. |
| `ok`, `median` | Successful attempts out of up to 20 recorded outcomes for the same phone and connection path, and median time to a picture for successful attempts. History can include earlier releases and multiple attempts in one drive. |
| `wifiConfig`, `startSession`, `peer`, `tcp` | Car hotspot milestones for the latest attempt, in milliseconds from the original request. A peer can be observed through association or service discovery. This alone does not confirm the iPhone joined the hotspot. |

Music statistics use the player's existing five-second samples and final sample.
A pause can also produce a gap. Counts alone cannot establish when an audible
hiccup occurred or what caused it. Shiro keeps numbers in memory without saving
audio. These additions only go into reports you review. Automatic failure summaries
keep their existing fields and opt-in setting.

### Optional automatic reports

Automatic reports start **off**. On signed Shiro releases from 1.0.21, the fork
owner can set them up with a phone. Park first. Both devices need internet access
during setup. They can use separate networks.

1. Open **Diagnostics → Automatic reports → Set up reporting → Sign in with phone**.
2. Scan the QR code with your phone or open [github.com/login/device](https://github.com/login/device).
   Sign in as **KhrisnaIndrawan**. Enter the short code shown on your own stereo
   **on the phone** and approve **CarLink Shiro Reports**. Keep Shiro open. The QR
   code contains only GitHub’s sign-in address. Keep the code private.
3. On Shiro, review the public posting notice and tap **Enable public reports**.
   Setup checks the owner, the installation, Issues write permission and the
   selected repository without posting a test issue. Check for **On**.
4. Open **Automatic reports** to see pending events, errors and the last posted issue.
   See [Shiro Issues](https://github.com/KhrisnaIndrawan/CarLink-Shiro/issues) on any device.

The private **CarLink Shiro Reports** GitHub App is installed only on this fork, with
**Issues** read and write and **Metadata** read-only. The APK includes public
identifiers. Shiro uses [GitHub device sign-in](https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/generating-a-user-access-token-for-a-github-app)
and stores the access and refresh tokens encrypted using Android Keystore on the
stereo. Shiro [renews access](https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/refreshing-user-access-tokens)
when a report is due. A long period without a report, revoked access or loss of
the local key can require another sign-in. If a code expires, tap **Get a new code**.
If the car hotspot has no internet, use another internet connection for setup.

**Turn off and clear queue** removes local credentials and unsent events. An upload
that already reached GitHub may finish. Existing public issues remain. For a lost
stereo, revoke **CarLink Shiro Reports** under [Authorized GitHub Apps](https://github.com/settings/apps/authorizations).
Revocation affects other stereos using the same authorization. You can also revoke
a sign-in there if you canceled after approving it on your phone.

#### Existing fine-grained tokens

Updating from 1.0.20 keeps existing automatic reporting credentials. To switch to
phone sign-in, let the queue empty, turn reporting off, and set it up again.
[Revoke the unused token](https://github.com/settings/personal-access-tokens).

For the fallback, [create a fine-grained token](https://github.com/settings/personal-access-tokens/new?name=CarLink+Shiro+reports&target_name=KhrisnaIndrawan&issues=write)
as **KhrisnaIndrawan**, select only **CarLink-Shiro**, and grant **Issues**
[read and write](https://docs.github.com/en/rest/issues/issues#create-an-issue).
Set an expiry and keep all other permissions at their defaults. Under **Set up reporting**,
choose **Use a token instead**. Tap **Choose file** for a small UTF-8 text file
containing only the token (up to 512 bytes), **Paste** for the stereo clipboard,
or enter it and tap **Continue**. Confirm with **Enable public reports**. Shiro
checks basic access. GitHub confirms the token’s write access on the first post.
Only use a trusted device and storage. Delete the plaintext file and clear the
clipboard after setup. Never share tokens in chat or in an issue.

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

## Wi-Fi channels on Android 9

Shiro uses Android's API level. A stereo reporting SDK 28 runs the Android 9
connection path even when its settings show a newer Android version.

* **Wi-Fi Direct with CarPlay** uses the car's connected Wi-Fi channel when
  supported in Auto. Shiro checks the new group's frequency and gives the
  iPhone the channel the driver actually chose when it can read it. On Android 9
  Shiro allows at least 15 seconds for a join. If the iPhone is still silent
  nine seconds after both setup messages, Shiro can repeat StartSession once.
  An unverified Auto hint becomes channel zero on that retry so the iPhone can
  search for the same network. A manual choice or evidence of a join keeps the hint.
* **Wi-Fi Direct with Android Auto** can match an associated 5 GHz network on
  channels 36, 40, 44, 48, 149, 153, 157, 161 and 165. A retained group can move
  only when Shiro owns it, can measure a different channel and sees no phone or
  active handshake. The driver can reject channel selection. In that case Shiro
  falls back to ordinary group creation.
* **Car hotspot** uses the stereo's existing access point. If Android reports
  no channel, Shiro can read a dedicated AP interface such as `ap0`. The
  channel check leaves the stereo's hotspot settings unchanged.

## Wireless CarPlay

On Wi-Fi Direct, an empty client list gets a 12-second grace period. Decrypted audio or
video arriving after the first two seconds can invalidate a stale client list. A closed
AirPlay socket still triggers recovery. The app re-arms its StartSession retry on each
new connection attempt.

For the car hotspot, the engine uses IPv4. While waiting for the first AirPlay
connection, Shiro can repeat Bonjour discovery on the existing hotspot after
roughly 3, 9 and 21 seconds from the first StartSession. A response, an incoming
connection or a stop ends these searches. The stereo keeps its hotspot settings.

If the phone appears after StartSession and stays silent for three seconds,
Shiro requests one more StartSession. When the phone appeared earlier or
discovery stays silent, Shiro waits 15 seconds from the later of the Wi-Fi
reply and StartSession before asking again. Shiro requests at most one repeat
per attempt. The engine caps all StartSession sends at three, including
responses to the phone. Discovery and repeats share the original 30-second
TCP timeout. A history of quick connections can shorten the overall wait to
60 seconds. Starting with Shiro 1.0.28, if the engine retries after this TCP
timeout, the overall wait returns to at least 90 seconds from the original
start. A longer learned deadline stays in place, up to 120 seconds. Further
retries cannot restart that clock.
When that overall deadline expires while joining Wi-Fi or waiting for a picture,
Shiro reports the stage reached. A Bluetooth error in older reports at about
90 seconds could also result from repeated Wi-Fi timeouts.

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

Check the [Shiro 1.0.22 review of upstream pull requests](SHIRO_UPSTREAM.md) for
earlier ports, their source revisions and the parts that still need device tests.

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
