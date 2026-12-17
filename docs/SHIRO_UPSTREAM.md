# Upstream review for Shiro 1.0.22

On 17 December 2026, Shiro already contained [CarLink main at `63b1de52`](https://github.com/F-e-n-y-x/CarLink/commit/63b1de52869c17144a30096445ab5570bbe09862).
These are the 16 open pull requests at that point. Each row identifies the version
reviewed. Check later revisions against the fork before merging them.

## Changes in this release

| PR | Reviewed head | Decision |
| --- | --- | --- |
| [#140](https://github.com/F-e-n-y-x/CarLink/pull/140) | `45ba3cf9` | Completed kthejoker20’s updater fixes. Each download owns its temporary APK and progress. A cancelled read cannot fail a retry, and repeated Home resumes wait on one install. Kept Shiro’s feed and signer checks. Also removed a redundant USB accessory flag and tested restarting a wired session. The same-name phone fixes were already present. |
| [#120](https://github.com/F-e-n-y-x/CarLink/pull/120) | `2b8dc293` | Adapted jkaberg’s Android Auto Wi-Fi Direct fix. On Android 10 or later, a new connection can move an idle, owned group to the connected network’s known 5 GHz channel. Preserve unknown channels, phone handoffs and band fallbacks. Left the broader BYD detection and picture changes out. See [engine changes](VENDOR_CHANGES.md#diauto-vendordiauto). |
| [#163](https://github.com/F-e-n-y-x/CarLink/pull/163) | `7d9a6813` | Adapted reason706’s [volume and music output controls](SHIRO.md#sound-in-the-floating-panel). Route changes wait for the next connection. Kept the existing dimmer, avoiding a system settings grant and changes to automatic brightness. |
| [#151](https://github.com/F-e-n-y-x/CarLink/pull/151) | `59abaf8b` | Added eyeslow’s Mazda option in setup and Settings. The generic vehicle profile stays in use. |

## Already covered

| PR | Reviewed head | Decision |
| --- | --- | --- |
| [#138](https://github.com/F-e-n-y-x/CarLink/pull/138) | `3100c5ba` | Session recovery, hotspot preflight, stale groups, queued starts and call-mode handling are present. Keep Shiro’s additional [wireless CarPlay safeguards](SHIRO.md#wireless-carplay). |
| [#139](https://github.com/F-e-n-y-x/CarLink/pull/139) | `15a8a48e` | Backup and restore, advanced settings and automatic picture fixes are present. |
| [#142](https://github.com/F-e-n-y-x/CarLink/pull/142) | `29bfa792` | The existing HCN headlight mode follows the stereo’s day and night brightness. |
| [#143](https://github.com/F-e-n-y-x/CarLink/pull/143) | `5a22fea2` | Shiro already displays HCN outside temperature and restricts the broadcast to a privileged sender. Retain the sender check and clear stale readings. |
| [#145](https://github.com/F-e-n-y-x/CarLink/pull/145) | `06a8605f` | The Android Auto decoder already stops and detaches when the current surface is destroyed. |

## Deferred

| PR | Reviewed head | Decision |
| --- | --- | --- |
| [#102](https://github.com/F-e-n-y-x/CarLink/pull/102) | `8b8cf10e` | The navigation overlay depends on accessibility access and global gestures. Revisit after the input-routing review and a test with a head unit that needs it. |
| [#103](https://github.com/F-e-n-y-x/CarLink/pull/103) | `1eafa9e2` | Hands-free Bluetooth restoration uses device-dependent APIs. Wait for a successful reconnect and call test on matching firmware. |
| [#122](https://github.com/F-e-n-y-x/CarLink/pull/122) | `d7f53f0f` | The video acknowledgment experiment changes Android Auto decoder backpressure. Compare frame loss and latency on lower-powered units before enabling it. |
| [#123](https://github.com/F-e-n-y-x/CarLink/pull/123) | `3bed4eb2` | A 3–4 second ping deadline could end a recoverable Android Auto session. Test it against a congested link and a real departure before considering it for release. |
| [#124](https://github.com/F-e-n-y-x/CarLink/pull/124) | `228ae6ac` | The CarPlay experiments combine longer reconnects, keepalives and video timing changes. Repeated group creation on a single radio needs separate testing. An empty client list alone cannot distinguish a phone that left from a stale reading. |
| [#153](https://github.com/F-e-n-y-x/CarLink/pull/153) | `9ee206e5` | The ZJ Bluetooth socket path needs a matching external module and a real iPhone handshake. It does not change an established Android Bluetooth session. |
| [#155](https://github.com/F-e-n-y-x/CarLink/pull/155) | `426cb35c` | The wheel and audio integration is specific to FCE firmware. Validate input ownership and call recovery on matching hardware first. |

## Android 9 follow-up in Shiro 1.0.23

On 17 December 2026 the 16 open PRs still matched the revisions above. Shiro had
no open PRs. The follow-up adapts #120 to Android 9 and addresses three Shiro
CarPlay reports. The original change in 1.0.22 covered Android Auto on Android 10 and later.
[Android reports the group frequency from API 29](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pGroup#getFrequency()).
Shiro uses a read-only driver query on API 28. See [Wi-Fi channels on Android 9](SHIRO.md#wi-fi-channels-on-android-9).

We also reviewed
the closed [dual-stack proposal #104](https://github.com/F-e-n-y-x/CarLink/pull/104#issuecomment-7228475970).
The author still saw the problem on an iPhone personal hotspot. Keep IPv4 for the
car hotspot and distinguish these two network paths in any follow-up test.

For future updates, follow the [upstream merge guide](SHIRO.md#merge-upstream-changes).
