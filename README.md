# Hoardly

Hoardly is a personal Android app for keeping the reels that catch your eye and turning them into your own content.

Share a reel from Instagram (or a YouTube Short) to Hoardly. It saves the video, its caption and its first 50 comments to your own private Telegram channel, then deletes the video from your phone. When you want ideas from a saved reel, tap **Analyze** under it in the channel. Hoardly sends the reel to GPT-6.3 Astra and posts:

- what happens in the reel
- why it works
- what people react to in the comments
- your own version of it, built around your idea or your saved note

You can reply to an analysis to get a revised version.

The app is built for one person and installed from an APK file (sideloaded). There is no server: everything runs on the phone, with Telegram as the storage and the library.

## How it works

```
Instagram / YouTube
      │  share
      ▼
Hoardly (phone) ── downloads the video, caption, first 50 comments, your note
      │
      ▼
Your private Telegram channel
  - a JSON file with the caption, comments and your note
  - the video, as a reply to the JSON, with an Analyze button
      │  tap Analyze, reply with an idea or pick an option
      ▼
Hoardly (phone, listening in the background)
  - fetches the video back from Telegram
  - takes 12 still frames and the audio track
  - asks GPT-6.3 Astra through OpenRouter
      │
      ▼
The analysis posted in the channel. Reply to it to revise.
```

## Features

- **Save from the share sheet.** Instagram reels, YouTube Shorts and other video links work, using yt-dlp inside the app. You can add an optional note on what caught your eye. Photo posts, carousels and Stories aren't supported yet.
- **Telegram as the library.** Every save becomes two posts in your private channel. A backup pinned in the channel lets a new phone restore everything.
- **Analyze in Telegram.** The model gets still frames, the audio track, the caption, the comments and your note or idea. The analysis has no emojis or em dashes, by design.
- **Bento-grid home screen.** Each save is a thumbnail tile. Tap a tile to open the original post in Instagram, YouTube or the browser. Long-press a tile to resize it, retry a failed save, or discard it.
- **Resilient saving.** Saves resume after network drops and never post twice, and every failure is visible with a Retry. Instagram is called at a human pace.
- **Keys stay on the phone.** The Telegram bot token, the OpenRouter key and the Instagram session are stored encrypted with the Android Keystore. They're never logged, never put in the channel backup, and never committed to this repo.

## What you need

- An Android phone on Android 8.0 or newer (API 26+), with a 64-bit (arm64) CPU.
- A Telegram bot, created with [@BotFather](https://t.me/BotFather), and a private Telegram channel.
- An Instagram account to log in with inside the app. A spare account is safer than your main one; it's needed for comments and reliable downloads.
- An [OpenRouter](https://openrouter.ai) API key, for Analyze. This is optional: saving works without it.

## Set up on the phone

1. **Telegram bot.** Create a bot with @BotFather, and paste its token into the app's first setup step.
2. **Channel.** Create a private channel and add your bot as an admin with **Post Messages**, **Edit Messages of Others** and **Delete Messages of Others** turned on. The app finds the channel by itself. Telegram keeps that "bot was added" event for 24 hours, so if setup comes later, remove the bot and add it again.
3. **Instagram.** Log in inside the app.
4. **OpenRouter key.** Paste your `sk-or-…` key, or tap **Skip for now**.
5. **Permissions.** Allow notifications and turn off battery optimization for the app. On Xiaomi, Oppo, Vivo, OnePlus, Huawei and Samsung phones, also turn on Autostart or background activity; the app opens the right settings page.

## Build from source

You need JDK 17 and the Android SDK, with platform 35 and build-tools 35. The project uses the Gradle wrapper (Gradle 8.9), Android Gradle Plugin 8.7.3, Kotlin 2.0.20 and Jetpack Compose.

1. **Point Gradle at your SDK.** Create `local.properties` in the project root:

   ```properties
   sdk.dir=C\:\\path\\to\\android_sdk
   ```

2. **Run the tests and build a debug APK:**

   ```powershell
   .\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
   ```

   The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

3. **For a signed release build,** create a keystore and a `keystore.properties` file in the project root:

   ```properties
   storeFile=release.jks
   storePassword=...
   keyAlias=qualityhoarder
   keyPassword=...
   ```

   Then build it:

   ```powershell
   .\gradlew.bat :app:assembleRelease
   ```

   If `keystore.properties` is missing or incomplete, the release build is left unsigned.

4. **Install it** with USB debugging on:

   ```powershell
   adb install -r app\build\outputs\apk\release\app-release.apk
   ```

Updates install over the existing app and keep its data, as long as they're signed with the same key. Keep `release.jks` and `keystore.properties` backed up and out of git. They're already listed in `.gitignore`.

## Project layout

All code is in `app/src/main/java/com/qualityhoarder/`. The app ID stays `com.qualityhoarder` from before the rename, so updates keep installing over existing installs.

| Package | What it does |
|---|---|
| `share/` | The share-sheet entry point and duplicate checks |
| `save/` | The resumable save job: download, comments, post, delete |
| `media/` | The yt-dlp probe and download, format choice, downloader updates |
| `instagram/` | The paginated Instagram comments client |
| `telegram/` | The Telegram Bot API client and text helpers |
| `bot/` | The background listener, update routing, and the Analyze controller |
| `analysis/` | The OpenRouter client, the prompt, frame and audio sampling, and the analysis job |
| `backup/` | The backup pinned in the channel, and restore |
| `data/` | The Room database of saves and bot messages |
| `core/` | Encrypted secrets, settings, the Instagram session |
| `ui/` | Setup, the bento-grid Home, Settings |

There are 428 JVM unit tests under `app/src/test/`.

## Documentation

- [Design spec](docs/superpowers/specs/2026-12-17-qualityhoarder-design.md): what the app does and why. The amendment at the top covers the move to OpenRouter.
- [Implementation plan](docs/superpowers/plans/2026-12-17-qualityhoarder.md): how it was built, task by task.
- [Build notes](docs/build-notes.md): every decision made during the build, and the known small issues left for later.
- [Device checklist](docs/device-checklist.md): what to test on a real phone.

## Limits and caveats

- **Instagram doesn't offer an official API** for downloading other people's reels or reading their comments. Hoardly uses yt-dlp and Instagram's web endpoints with your session, so this can break when Instagram changes things. The app updates yt-dlp by itself every week, and you can also update it from Settings.
- **GPT-6.3 Astra on OpenRouter doesn't accept video files.** Hoardly sends 12 still frames and the audio track instead.
- **Telegram limits:** bots can upload files up to 50 MB and download them back up to 20 MB. Hoardly picks the best video quality under 20 MB when it can.
- **The listener needs the phone online.** Analyze taps are answered by your phone. If it's off or offline, Telegram holds a tap for up to 24 hours.

## License

No license has been chosen yet. All rights reserved by the author.
