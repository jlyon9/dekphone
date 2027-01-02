<img src="docs/logo.svg" alt="" width="96">

# Dek

Dek turns an Android phone into a dumb phone for kids. Dek is installed via QR code during the initial Android setup phase, from the welcome screen. Dek (เด็ก) is Thai for "kid".

> [!WARNING]
> Dek is experimental and unsupported. It has only been tested on a OnePlus 5 with LineageOS 22 (Android 15) and MindTheGapps. Google Play Protect may block it on other phones.
>
> I submitted Dek to Google for Play Protect approval on January 1, 2027. Google does not notify developers whether an app was approved, so its status is unknown.

Dek was written with Claude Code. I designed it and tested it on my own phone. Code review is welcome.

<p>
  <img src="docs/screenshots/locked.png" alt="Dek when locked, with the allowed apps, an Unlock with PIN button and the time left today" width="170">
  <img src="docs/screenshots/apps.png" alt="Dek when unlocked, with a daily limit and a switch for each app" width="170">
  <img src="docs/screenshots/quiet-hours.png" alt="Quiet hours in Dek, with the start time, the end time and the apps that are always allowed" width="170">
  <img src="docs/screenshots/paused.png" alt="Dek during a pause, with the time left and an End pause now button" width="170">
</p>

## Default apps

Dek only allows the following apps by default:

- Phone
- Messages
- Contacts
- Clock
- Calculator
- Calendar
- Camera
- Photos
- Settings

After setting a PIN, you can configure Dek to allow or deny any app except Phone and Settings.

Dek also blocks installing apps, uninstalling apps, adding users, safe mode, USB debugging, sharing the phone's internet connection (hotspot) and changing the date and time. It does not restrict emergency calls or system updates.

Dek keeps the built-in emergency apps it recognizes, but it may hide a phone maker's own SOS app. If the phone has one, check that it is allowed after you set a PIN.

## Set up a phone

You must factory reset the phone during setup. You need Android 10 or later, Wi-Fi, and another screen to show and scan the QR code from.

1. Back up the phone and remove its Google account. If you leave the account on, the phone may ask for it after the reset.
2. Factory reset the phone.
3. Tap the welcome screen 6 times in the same spot.
4. Connect to Wi-Fi and scan this code:

   <img src="docs/qr.png" alt="Dek setup QR code" width="360">

5. Accept the prompts. Android describes this as setting up a work device.

   If you see "App blocked to protect your device", you can't use Dek on that phone. Factory reset it to set it up normally.

6. Open Dek and set a PIN of 4 to 8 digits. Restrictions are not applied until you do.

The Play Store should now be gone from the app list.

If you forget the PIN, you have to factory reset the phone.

## Change the allowed apps

Unlock Dek with your PIN and use the switch next to each app.

To install or update an app, tap **Pause restrictions**. You can use every app for 10 minutes, or until you tap **End pause now** or restart the phone. If you install a new app, turn on its switch to keep it visible.

The phone shows a notification during a pause. Tap **End pause now** in it to end the pause early.

Apps only update during a pause. Pause restrictions about once a month and update them in the Play Store.

To stop using Dek, tap **Release this phone**.

## Set a daily limit

You can limit how long an app can be used each day.

1. Unlock Dek with your PIN and tap **No limit** next to an app.
2. Move the slider to the number of minutes and tap **Save**.
3. The first time, Dek asks for usage access, which it needs to count app time. Tap **Open settings** and turn on **Permit usage access** for Dek.

   The switch can be greyed out if you installed or updated Dek from a downloaded file. To unlock it, open Dek's app info in Android Settings, tap the menu in the top corner, then tap **Allow restricted settings**.

Your child can open Dek to see the time left today without the PIN.

When the time is up, the app closes until midnight. If you turn off usage access, apps with a limit stay closed.

## Set quiet hours

You can close most apps at the same time every day, such as overnight.

1. Unlock Dek with your PIN and turn on **Use quiet hours**.
2. Set the **Start time** and **End time**.
3. Tap **Always allowed** and choose the apps that stay open. Phone and Settings always work.

Closed apps don't show notifications. If you leave Messages closed, your child won't see new texts until quiet hours end.

## Add a lock screen message

Unlock Dek with your PIN, tap **Lock screen message** and enter a message, such as "If found, call 555-0100". Anyone who picks up the phone can read it.

## Update Dek

Unlock Dek with your PIN and tap **Check for updates**.

To get new versions before they are fully tested, turn on **Development versions**. Dek then checks GitHub about once a day and updates itself. Android does not allow going back to an older version, so if you turn this off, Dek stays on its current version until a newer stable version is out.

> [!IMPORTANT]
> Do not download and install `dek.apk` yourself. Use the QR code to set up a phone, then **Check for updates** to update it.
>
> Dek cannot restrict apps on a phone that was set up without the QR code. On Android 15 or later, updating from a downloaded file can block usage access, which daily limits need.

## Limitations

Dek does not filter texts, or web pages that open inside an allowed app. Your child can still factory reset the phone, which removes Dek.

Dek has not been tested with Google Family Link.

Dek only connects to GitHub, to check for updates. It counts app time on the phone and does not send it anywhere.

## Build it yourself

You need JDK 17, Python 3 and the Android SDK (platform 35 and build tools 35.0.0).

1. Edit the default apps and restrictions in [`essentials.txt`](app/src/main/assets/essentials.txt).
2. Replace `io.github.jlyon9.dekphone` with your own app ID, and set `URL` and `TAG_URL` in [`tools/make_qr.py`](tools/make_qr.py) to the addresses where you will host the APK. Set `REPO` and `RELEASES` in [`Updater.kt`](app/src/main/kotlin/io/github/jlyon9/dekphone/Updater.kt) to your own repo.
3. Create a signing key, then build the APK and QR code:

   ```bash
   export ANDROID_HOME=<path-to-android-sdk>
   pip install "qrcode[pil]"
   tools/make_key.sh
   ./gradlew testReleaseUnitTest assembleRelease
   python3 tools/make_qr.py app/build/outputs/apk/release/app-release.apk
   ```

4. Upload the APK to the address in `URL`.

Back up `~/.config/dekphone`, which contains the signing key. You need the same key to update phones that already have your build.

## License

[GPL-3.0](LICENSE)
