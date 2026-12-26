# ParcelWidget

[简体中文](README.md) · Android 10+ · App interface in Simplified Chinese

Group pickup codes from Chinese delivery messages by collection point. Add a code by hand or teach the app a message format. Both portrait and landscape widgets are included.

**[Download v1.0.11 APK](https://github.com/Auseam/ParcelWidget/releases/download/v1.0.11/ParcelWidget-v1.0.11.apk)** · [Release notes](https://github.com/Auseam/ParcelWidget/releases/tag/v1.0.11) · [Checksums](https://github.com/Auseam/ParcelWidget/releases/download/v1.0.11/SHA256SUMS.txt)

<p>
  <img src="docs/screenshots/pickups.png" alt="Pending pickups from fictional messages" width="288">
  <img src="docs/screenshots/preferences.png" alt="Widget settings and permissions" width="288">
</p>

Pending pickups from fictional messages · Widget settings and permissions

## Install

Download `ParcelWidget-v1.0.11.apk` to your phone and open the file. If prompted, allow this download source to install apps. You can switch that permission off afterwards.

Open 取件码 and try a manual entry with the sample message “【示例物流】包裹已到北门驿站，取件码 A102。” Long-press the home screen to add either widget.

Manual entry works without SMS access. SMS and notification access are optional. The app has no Internet permission. Anyone who sees your home screen can see the codes.

<details>
<summary>Verify the download and signing certificate</summary>

This app has its own release key. Android cannot update a build signed with another key in place. Preserve your existing data before considering a reinstall.

- APK SHA-256  `66eaa5d32d2a4a13a91ff44c47196166f2879fddc083b86711aa8c4ca3bd828f`
- Signing certificate SHA-256  `1204bf9ecb49138b2dd7927937fb80a7e8d19df68ed1e31e7e7972f0ce78cb65`

~~~powershell
Get-FileHash -Algorithm SHA256 .\ParcelWidget-v1.0.11.apk
~~~

</details>

## Collect and manage codes

1. Use **添加取件码** to enter a message or a code. Confirm the pickup point and code before saving.
2. Check pending items at the collection point. Mark an item as collected after pickup and review it in the collected list.
3. Open settings to adjust widget opacity and text contrast. Use **短信模板** to teach the app an unfamiliar format using a fictional sample.

<img src="docs/screenshots/widget.png" alt="Pickup widget on the home screen with sample data" width="270">

The home screen also shows the separate AgendaWidget and WeatherWidget apps.

## Optional access

Reading historical texts and receiving new texts use separate Android permissions. Some installers and devices restrict SMS access. The manual path remains available.

Notification access grants broad system-level visibility. Enable it only if needed. The app processes new notifications from the default SMS app and cannot retrieve dismissed notifications. Detection can miss or misclassify messages. Check the original before relying on a code. Never include actual pickup codes, verification codes or messages in a bug report.

## Build from source

Use JDK 21 and Android SDK 35. The first build downloads dependencies.

~~~sh
./gradlew :app:testDebugUnitTest :app:lintRelease :app:assembleRelease
~~~

The project exposes local unit tests on the debug variant. Device tests write example records, templates and clipboard contents. Run them only on a dedicated emulator.

Use `.\gradlew.bat` on Windows. A local release build is unsigned.

## License

Original project work is available under [MIT](LICENSE-MIT) or [Apache-2.0](LICENSE-APACHE), at your option. See [third-party notices](THIRD_PARTY.md) for other components.
