# NotiDock for Android

NotiDock shows a Now Playing card, app alerts, and M-Pencil charging status at the top of the screen. It was tested on the Huawei MatePad Pro 12.2 Global (MRDI-W09). The included IslandNotification library uses the Android SDK directly and supports Android 8.0 (API 26) and later.

[Download NotiDock v1.0.1](https://github.com/gigabeat89/notidock/releases/download/v1.0.1/NotiDock-v1.0.1.apk) · [GitHub Releases](https://github.com/gigabeat89/notidock/releases) · [Changelog](CHANGELOG.md)

## Set up NotiDock

1. Install the APK and open NotiDock.
2. Under **Permissions**, open **Accessibility** and enable the **NotiDock status bar gestures** service.
3. Open **Notification access** and allow **NotiDock Now Playing** to read media sessions. NotiDock also uses notification package, channel, and timing information to recognize a system screen recording when there's no media card to show.

Choose **Island** or **Notch** under **Dock style**. Island expands sideways. Notch slides down from the top edge. Both styles have the same features and remember your selection. Use **Dock size** to resize either style and **Island top gap** to adjust the distance from the top when using Island.

## Gestures and Now Playing

- Swipe down from the center of the top edge to open NotiDock. The invisible gesture area is about 80% as wide as the card.
- Swipe down on the card to open the system Notification Center. Swiping down from the left side of the top edge also opens Notification Center. If NotiDock has nothing to show, a center swipe opens Notification Center directly.
- Swipe up to dismiss the card. An unpinned card normally closes after five seconds of inactivity.
- Tap **Now Playing** to expand the music controls. Play, pause, previous, next, and seeking depend on what the player supports. The panel shows one player, preferring the one currently playing and otherwise choosing the most recently used paused player.
- Turn on **Pin Now Playing** under **Playback**, or touch and hold a playing card to pin it. Touch and hold it again to unpin. The card hides while its media app is in the foreground.
- When you leave an app that is playing media, NotiDock briefly shows its card. The waveform animates while media is playing.

When an app alert arrives while a music card is visible, the alert takes the main position and the music waveform moves into a smaller slot on the right. The music card returns when the alert expires or when you tap the waveform. While Music Controls are open, alerts appear in the side slot. Tapping an alert opens the destination supplied by the app, just as tapping it in Notification Center would.

## Advanced settings

The main screen includes setup instructions under **Advanced settings → How to start Shizuku**.

### App notifications

Turn on **App notifications** under **Advanced settings → Notifications** to show supported alerts in NotiDock. This disables Android's heads-up banners across the device. Turning it off restores system banners. Alerts remain in Notification Center in both modes. Changing the heads-up setting requires Shizuku.

### M-Pencil charging

Turn on **Hide Huawei charging popup** under **Advanced settings → M-Pencil**. This uses Shizuku to disable Huawei's M-Pencil Floating Menu on supported MatePads and enables the NotiDock charging card. Attach the pen to see the battery percentage reported by the tablet. The card dismisses automatically. Turning the option off restores Huawei's popup. Disabling the Floating Menu can also affect Huawei's pen shortcuts.

NotiDock monitors pen status on the Home screen through a foreground service with a silent status notification. Reopen NotiDock after a force stop or reboot to resume monitoring. If Huawei stops monitoring in the background, go to **Launch manager → NotiDock → Manage manually** and enable **Run in background**. You can also exempt NotiDock from **Battery optimization**.

To set the battery exemption through ADB, run `adb shell cmd deviceidle whitelist +local.droplet.poc`. To remove it, run `adb shell cmd deviceidle whitelist -local.droplet.poc`.

## Privacy and permissions

NotiDock uses media and notification information to show cards on your device. It uses Accessibility to handle top-edge gestures and identify the active app or system window. You choose when to copy or share diagnostic reports. **Check for updates** contacts GitHub to look for a new release. See [Privacy & Permissions](PRIVACY.md) or **Settings → About** in the app.

## Use IslandNotification in another Android project

Place `IslandNotification.aar` in `app/libs/` and add it to `app/build.gradle.kts`.

```kotlin
dependencies {
    implementation(files("libs/IslandNotification.aar"))
}
```

Call it on the main thread after the root `FrameLayout` is visible.

```kotlin
import local.droplet.island.IslandNotification

IslandNotification.show(
    rootFrameLayout,
    getDrawable(R.drawable.ic_sync),
    "Sync complete",
    "Your data is up to date"
)
```

Pass an app `Drawable` for the icon, or `null` for a text-only card. The card closes after about four seconds. Calling it again on the same root replaces the previous card. In-app cards use the top edge of the supplied `FrameLayout` and require no additional permission.

### Show a floating overlay

Declare the following permission in the calling app's manifest.

```xml
<uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />
```

After the user grants **Display over other apps**, call the library on the main thread.

```kotlin
val shown = IslandNotification.showOverlay(
    this,
    getDrawable(R.drawable.ic_sync),
    "Sync complete",
    "Your data is up to date"
)
```

The return value is `false` if permission is missing or Android rejects the window. Tap the overlay to dismiss it. A new overlay replaces the previous one from the same app.

Use `showStatusOverlay(context, artwork, title, message, statusIcon)` for larger artwork on the left, right-aligned text, and an optional small icon before the second line. Pass `IslandNotification.Style.NOTCH` as the last argument to `show`, `showOverlay`, or `showStatusOverlay` for the Notch shape. The default shape is Island. The library renders the supplied content. M-Pencil monitoring lives in the NotiDock app.

## Build from source

Use JDK 17 or 21, Android SDK Platform 34, and Build Tools 36.0.0. Set `JAVA_HOME` and `ANDROID_HOME`, then run `./build.sh`. The script creates `build/IslandNotification.aar` and `build/Droplet-PoC.apk`. Use `./build.sh --library-only` to build just the AAR.

The library source is in `island/`. The app source is in `src/`, and the app compiles against the same AAR produced by the build.

### Publish an update

**Check for updates** downloads the APK for a newer public GitHub release and starts installation. Android may ask for permission or confirmation.

Keep the same package name and signing key, increment `versionCode`, and match `versionName` to the Git tag, such as `1.0` for `v1.0`. Attach the APK to the release as `NotiDock-v1.0.apk`, replacing the version in the filename for each release.

## License

NotiDock is free to use. You may share the official download links or redistribute the original, unmodified APK free of charge. Selling the app or distributing it for a fee requires written permission. See the [NotiDock Free Use License](LICENSE) and the [Shizuku API license](licenses/Shizuku-API.txt).
