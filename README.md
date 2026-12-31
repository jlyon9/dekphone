<img src="docs/logo.svg" alt="" width="96">

# Dek

Dek turns an Android phone into a simple phone for a child. You scan a QR code when you set up the phone, choose a PIN, and only the apps you allow are left. Dek (เด็ก) is Thai for "child".

> [!WARNING]
> Dek is experimental and has no support. Setup and app hiding are tested on one phone: a OnePlus 5 with LineageOS 22 (Android 15) and Google apps. Do not use it on a phone your child depends on.

## What stays on the phone

- Phone, Messages, and Contacts
- Clock, Calculator, and Calendar
- Camera and Photos
- Settings and Dek

Dek hides every other app that has an icon, including browsers and the Play Store. It also blocks app installs, app removal, new users, and safe mode. You can allow more apps with your PIN.

Dek does not restrict emergency calls, system updates, or factory reset.

## Set up a phone

You need:

- A phone with Android 10 or later that you can erase
- A second screen to show the QR code
- Wi-Fi

1. Back up the phone, then remove its Google account in Settings. If you skip this, the phone can ask for the old account after the reset.
2. Factory reset the phone.
3. Tap the welcome screen 6 times in the same place.
4. Connect to Wi-Fi and scan this code:

   <img src="docs/qr.png" alt="QR code that installs Dek during phone setup" width="360">

5. Accept the prompts. Android calls this a work device and says an admin can see your data. That is Android's standard text for a managed phone.

   If you see "App blocked to protect your device", Google Play Protect has blocked Dek on that phone. Stop here and factory reset the phone to use it normally.

6. Open **Dek** and tap **Set PIN**. Choose 4 to 8 digits. The restrictions start when you save the PIN, so do this before you hand over the phone.

The Play Store and the browser are now gone from the app list.

> [!IMPORTANT]
> There is no way to recover a forgotten PIN. You must factory reset the phone, which erases it.

## Change the rules

Open **Dek** and tap **Unlock with PIN**.

| To | Do this |
|---|---|
| Show or hide an app | Use the switch next to its name. |
| Install or update apps | Tap **Pause restrictions**. |
| Return to the original app list | Tap **Go back to Essentials**. |
| Stop managing the phone | Tap **Release this phone**. |

A pause shows every app and allows installs. It ends after 10 minutes, after a restart, or when you tap **End pause now**. An app you install during a pause is hidden when the pause ends, until you turn on its switch.

## Update Dek

Dek does not update itself. On the phone:

1. Start a pause.
2. Download `dek.apk` from the [latest release](https://github.com/jlyon9/dekphone/releases/latest) and open it.
3. Tap **End pause now** in Dek.

## Know the limits

- **Texts are not filtered.** Your child can receive messages and pictures from anyone.
- **Allowed apps can show web pages.** Dek hides browsers, not web pages inside other apps.
- **A factory reset removes Dek.** Your child can do this, but it erases the phone.
- **USB debugging still works.** Someone with a computer can use it to get around some rules.
- **Family Link is not tested with Dek.** Expect to use one or the other.

## Privacy

Dek has no accounts, ads, or tracking. It does not request internet access, so it cannot send data itself. The PIN is stored on the phone as a salted hash.

## Build your own version

You need JDK 17 and the Android SDK (platform 35 and build tools 35.0.0).

1. Edit the app list and rules in [`essentials.txt`](app/src/main/assets/essentials.txt).
2. Replace the app ID `io.github.jlyon9.dekphone` in the code, and the `URL` and `ADMIN` values in [`tools/make_qr.py`](tools/make_qr.py), with your own.
3. Create a signing key, build the app, and make your QR code:

   ```bash
   export ANDROID_HOME=<path-to-android-sdk>
   tools/make_key.sh
   ./gradlew testReleaseUnitTest assembleRelease
   pip install "qrcode[pil]"
   python3 tools/make_qr.py app/build/outputs/apk/release/app-release.apk
   ```

4. Publish the APK at the address you set in `URL`.

The key is saved in `~/.config/dekphone`. Back up that folder. Phones that already have your app only accept updates signed with the same key.

## License

[GPL-3.0](LICENSE). Dek comes with no warranty.
