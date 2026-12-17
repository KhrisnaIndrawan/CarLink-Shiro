# Security policy

How to report a security problem in CarLink, and what is known and intended about the app's
security.

## Supported versions

Only the latest release on [GitHub Releases](https://github.com/KhrisnaIndrawan/CarLink-Shiro/releases/latest)
gets fixes. The in-app updater offers new releases to installed copies.

## Reporting a vulnerability

Please do not open a public issue for a security problem. Report it privately through GitHub:
**Security › Report a vulnerability** on this repository
([direct link](https://github.com/KhrisnaIndrawan/CarLink-Shiro/security/advisories/new)). If that is not
available, open an issue that asks for a private contact, without any details.

Include the CarLink version, the device and Android version, what an attacker can do and the
steps to reproduce. Do not include Wi-Fi or hotspot passwords or other personal data.

This is a volunteer project: reports are answered as time allows, and fixes ship as a new
release.

## Known and intended

- **The CarPlay accessory identity is extractable by design.** As in DiPlay's releases, the
  release APK bundles an experimental accessory identity recovered from public Carlinkit
  firmware, including its private key. Anyone with the APK can extract it. It is not a secret,
  and a report that it can be extracted is not a vulnerability. Builds from source contain no
  identity ([docs/BUILDING.md](docs/BUILDING.md#carplay-authentication-files-not-in-git)).
- **Shiro updates are verified.** The updater for `com.carlink.shiro` checks the fork's
  SHA-256 file, package, higher version code and sole signing certificate. Its certificate
  SHA-256 is `35:6C:AD:F0:8D:D0:AA:A3:AC:00:5E:F6:EF:B8:4C:D8:40:25:A0:5D:BC:7F:66:F7:13:C3:C8:D9:48:29:7D:AF`.
  The upstream package `com.carlink.app` has its own repository and signing certificate.
- **Reviewed reports are public once submitted.** The browser link and QR code can contain
  phone and device details and a log excerpt. Opening the form shares them with GitHub.
  Check for private information before opening the link and again before submitting.
  Keep the full connection log private.
- **Automatic reports require explicit setup.** Shiro posts limited public summaries
  as the GitHub user. Approve **CarLink Shiro Reports** only for a code displayed
  on your own trusted stereo. The private GitHub App needs Issues read and write
  and Metadata read-only on CarLink-Shiro. The stereo encrypts credentials with
  Android Keystore. The sign-in QR contains only GitHub’s device activation URL.
  If the stereo is lost, revoke the [GitHub App authorization](https://github.com/settings/apps/authorizations)
  or the [fine-grained token](https://github.com/settings/personal-access-tokens)
  used for the fallback. Remove any plaintext token file or clipboard copy after use.
  See [remote diagnostics](docs/SHIRO.md#remote-diagnostics) for the fields, controls
  and limitations.
