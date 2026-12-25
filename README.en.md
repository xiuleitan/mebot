# mebot

[中文](README.md)

![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-2563EB)
![Room](https://img.shields.io/badge/Room-Local%20Storage-16A34A)
![probe-vps](https://img.shields.io/badge/probe--vps-Legacy-2563EB)

mebot is a personal utility app for Android. The home screen brings together to-dos, upcoming events, and items that need attention. Schedules, quick notes, subscriptions, cycle records, and archives are stored on the device. The repository also includes [probe-vps](probe-vps/README.md) as a separate legacy service.

## Version history

### 0.21.28

The home composer sends text and attachments directly to Schedule. An explicit mention such as `@闪念` still sends to the selected bot. The system Back action opens or closes the navigation drawer on the home screen.

This release includes the retirement of mobile trading from 0.21.27. Room 44 preserves compatibility with existing app data, including local trading history.

### 0.21.26

Switch between standard futures and read-only lead trading accounts, view weekly opening counts and CNY profit and loss, and receive a stop-adjustment reminder at 0.8R. Trading returns to the home screen after a configurable time away, set to two hours by default.

This update also includes the Morning Light launcher icon, price-axis inversion, open-order and exit lines, and a holding-duration display.

### 0.21.24

Tap the orange `bot?` button to choose a destination bot, check the resulting label, then tap the green arrow to send. Trading reviews now store opening and closing reasons, chart drawings appear as blue bands, and price alerts have a vibration toggle. The Room 41→42 migration preserves existing position data and plans.

## Features

- **Home, schedules, and quick notes** show today's items, pin or rotate quick notes, and keep local drafts and attachments. Scheduled events can be edited manually and use the system calendar for on-time and advance reminders once access is granted.
- **Cycle and subscription tracking** keeps cycle records, statistics, subscriptions, and billing history on the device. Related reminders appear on the home screen.
- **Archives** organize local text, images, and files. Text search works locally. Model-based extraction and semantic search are optional.
- **Appearance** settings include themes, launcher icons, and haptics.

## Requirements and build

Install Android SDK 36. Open the repository in Android Studio, or supply Gradle with JDK 17 and an Android SDK. The app runs on Android 8.0 (API 26) and later.

```sh
./gradlew :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Run it from Android Studio or install it with the Android SDK's `adb` on a device with USB debugging authorized.

## Configuration

| Feature | Setup |
| --- | --- |
| Models and semantic search | Enter your model endpoints and credentials in the app's model settings. |
| Android SDK path | Configure Android Studio or see [local.properties.example](local.properties.example). |

## Development and verification

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
python3 -B -m unittest discover -s probe-vps -p 'test_*.py'
```

Room schemas are in `app/schemas/`. Schema updates require migrations that preserve user data. The [engineering notes](AGENTS.md) and [home screen design](docs/design/home-ui.md) describe the implementation.

## Privacy and security

Core records and attachments stay on the device. Optional model features contact the configured provider as needed. Android client settings, private keys, access tokens, databases, logs, and build outputs are ignored by Git. This repository ships source and placeholder configuration you can use with your own services and credentials.

## License

The project is intended for personal, non-commercial use. App source code is distributed under the [MIT License](LICENSE). `probe-vps` retains its [MIT License and upstream attribution](probe-vps/LICENSE).
