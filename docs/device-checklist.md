# QualityHoarder device checklist

Run these on the real phone with the signed release APK. Each step lists the expected result. Note any failure with the step number.

## Back up your signing key

Do this before anything else. These two files are in the project root:

- `release.jks`
- `keystore.properties`

The project folder is inside OneDrive, so both files are already synced to your private OneDrive. That counts as one backup. Keep a second copy somewhere offline, for example a USB drive or a password manager attachment. Never share the QualityHoarder folder or these two files publicly or with anyone, and never commit them to git.

Without them you cannot build updates that install over the existing app. You would have to uninstall and reinstall, which wipes the local data. Your saves are still in the Telegram channel backup, so you can restore them, but the key is much easier to keep.

## Install

1. Plug in the phone with USB debugging on, then run `adb devices`. The phone must show as `device`.
2. Check the CPU: `adb shell getprop ro.product.cpu.abilist`. It must include `arm64-v8a`. If it does not, add `armeabi-v7a` to `ndk.abiFilters` in `app/build.gradle.kts` and rebuild.
3. Install: `adb install -r app\build\outputs\apk\release\app-release.apk`. Expected: `Success`.

Alternative without adb: copy `app\build\outputs\apk\release\app-release.apk` to the phone (USB, or a private share). Open it in the file manager. Android asks you to turn on "Install unknown apps" for that file manager. Allow it, then install.

## First run and setup

- [ ] Open the app and finish the setup steps and the maker-specific background screen. The OpenRouter key step (a key starting with sk-or-) has "Skip for now"; Analyze needs the key later.
- [ ] Settings → Update downloader once before your first share.
- [ ] Deny notifications when asked. Nothing crashes, and saving and listening still work (you just see no notification).
- [ ] After a reinstall with existing saves, setup offers "Restore from channel backup" rather than silently replacing them.
- [ ] Home shows "Running" for the listener.

## Saving

1. **Instagram reel.** Share a reel from Instagram to QualityHoarder. Expected:
   - The bottom sheet shows "What caught your eye? (optional)".
   - The download is 20 MB or less.
   - 50 comments are saved.
   - The channel gets the JSON post, then the video.
   - "Saved to your channel" appears.
   - The video file is gone from the phone.
2. **YouTube Short.** Share a Short. Expected: it plays inline in Telegram (H.264). If it posts as a file with no preview, note the format.
3. **Photo post.** Share a photo post, a carousel and a Story. Expected: "Not a video, not saved" for the photo post and the carousel (after one try, no retries), "Stories can't be saved yet" for the Story, and nothing posted.
4. **Airplane mode mid-save.** Start a save, then turn airplane mode on mid-way, then off. Expected: the job retries and finishes. The JSON is posted once and the video is not deleted before its post exists.
5. **Double-share.** Share the same reel twice in a row. Expected: one save and one post. The second share shows "Saved on …" with Save again.
6. **Noisy share text.** Share text like `Check this 🔥 https://www.instagram.com/reel/ABC123/?igsh=xyz more text` (use a real reel link), and an `instagram.com/share/reel/…` short link. Expected: the first URL is used and the reel saves.
7. **Odd captions.** Save a reel whose caption has emoji, `<`, `&` and a very long text. Expected: the caption is cut at 1024 characters without splitting an emoji, and Telegram accepts the post.
8. **Instagram login.** In Settings, sign in to Instagram through the WebView. Expected: it detects the successful login by itself.

## Listener

- [ ] Reboot the phone. Expected: the listener comes back and Home shows "Running".
- [ ] Leave the phone overnight with the screen off. Expected: in the morning Home still shows "Running", and tapping 🔍 Analyze on a saved post makes the bot answer "Analysis isn't built yet" (until Task 13 replaces this).

## After Task 13 (analysis)

Run these only once Task 13 (GPT-6.3 Astra analysis) is built.

1. **Analyze twice.** Tap 🔍 Analyze twice. Expected: one prompt "💭 What's your idea for this one? Reply to this post with it." The second tap answers "Already waiting for your idea above." and posts no new prompt. A tap from someone other than the owner does nothing.
2. **Reply with an idea.** Reply to the prompt with an idea. Expected: "⏳ Analyzing…", then the analysis.
3. **Refine.** Reply to the analysis with a follow-up. Expected: a refined analysis.
4. **Use my note / Just analyze.** Tap Analyze on a save that has a note. Expected: "Use my note" and "Just analyze" are offered and both work.
5. **Restore, then Analyze.** Wipe the app data, set it up again, restore from the channel backup, then tap Analyze on an old reel. Expected: it works, or "I lost track of this one. Tap 🔍 Analyze again." appears and a second tap works.
6. **Overnight, then Analyze.** After the phone has been idle overnight with the screen off, tap Analyze. Expected: it responds.
7. **Cost.** Open Settings. Expected: the cost shown matches the number of analyses you ran ($8.00 per 1M input tokens, $0.40 cached, $40.00 output).
8. **HTML safety.** Check that an analysis containing `<` or `&` still posts (if Telegram rejects it, the bot resends it as plain text).
