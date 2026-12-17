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
- [ ] Leave the phone overnight with the screen off. Expected: in the morning Home still shows "Running", and tapping 🔍 Analyze on a saved post makes the bot post its idea prompt (see the next section).

## After Task 13 (analysis)

Analysis runs GPT-6.3 Astra through OpenRouter, with the OpenRouter key stored in the app. The phone sends 12 still frames and the audio track (as a WAV file) with the caption, the comments, your note and your idea. The video is downloaded again for this and deleted from the phone as soon as the frames and audio are read.

1. **No key set.** Do this only if you skipped the OpenRouter step in setup. Tap 🔍 Analyze under a saved reel. Expected: a small pop-up "Add your OpenRouter key in QualityHoarder first", and nothing is posted in the channel.
2. **Set the key.** Settings, then Redo next to the OpenRouter step. Paste your key (it starts with `sk-or-`) and tap Check. Expected: the key is accepted. Your OpenRouter account needs credits.
3. **A tap, then the idea prompt.** Tap 🔍 Analyze under a saved reel. Expected: the button stops spinning, and the bot replies to the video with "💭 How should I analyze this video? Reply to this post with your own idea, or pick one below. The video, caption and comments are always included." The buttons are "Video + my note" (only when the save has a note) and "Video only, suggest ideas".
4. **Tap twice.** Tap 🔍 Analyze again on the same reel within an hour. Expected: a pop-up "Already waiting for your idea above." and no second prompt. A tap from anyone other than you does nothing.
5. **Reply with an idea.** Reply to the prompt with an idea, for example "do this with my cat". Expected: "⏳ Analyzing…" appears as a reply to your idea within a few seconds. Within about two minutes it is replaced by the analysis, which starts with 🔍 and has four sections: What happens, Why it works, What people react to, and Your version. Your version is built around your idea. A long analysis continues in more posts, each a reply to the one before.
6. **Video + my note / Video only.** On a reel saved with a note, tap 🔍 Analyze, then Video + my note. Expected: Your version is built around the note. On another reel, tap Video only, suggest ideas. Expected: Your version gives 3 short directions. Tapping either button a second time does nothing.
7. **Refine.** Reply to an analysis post with an instruction, for example "make it 3 scenes, more casual". Expected: "⏳ Revising…", then a revised version that starts with ✏️. Replying to the revision refines it again.
8. **No emojis or em dashes.** Read two or three analyses and revisions. Expected: the model's text has no emojis and no em dashes (—). The only emoji is the bot's marker at the very start (🔍 or ✏️). Quoted comments should have their emojis left out; note it if one slips through.
9. **A wrong key.** On openrouter.ai, disable or delete the key the app uses, then ask for an analysis. Expected: "⚠️ Analysis failed: OpenRouter rejected the key. Reply here with your idea to try again." Then create a new key, add it with Settings, Redo, and reply to the failure post with your idea. Expected: the analysis runs. With an empty balance the failure reads "Out of OpenRouter credits" instead.
10. **Offline.** Reply to a prompt with an idea, then turn on airplane mode at once. Turn it off after a minute. Expected: the analysis still arrives. If it can't get through after three tries, the post reads "⚠️ Analysis failed: Network problem. Reply here with your idea to try again.", and a reply to it tries again.
11. **Cost.** Note the "Analysis cost so far" in Settings, run one analysis, and look again. Expected: it went up by the cost OpenRouter shows for that request on its Activity page.
12. **Big or lost video.** Analyze a reel whose upload was over 20 MB. Expected: it works (the phone downloads it again with yt-dlp). If the video can't be had at all, the analysis still posts and says in its first line that the video couldn't be read.
13. **Restore, then Analyze.** Wipe the app data, set it up again, restore from the channel backup, then tap 🔍 Analyze on an old reel. Expected: the idea prompt appears. If it says "I lost track of this one. Tap 🔍 Analyze again.", a second tap works.
14. **Overnight, then Analyze.** After the phone has been idle overnight with the screen off, tap 🔍 Analyze. Expected: the prompt appears.
15. **HTML safety.** Ask for a revision that includes `<` and `&`, for example "add a line comparing views < likes & comments". Expected: it posts. If Telegram rejects the formatting, the bot sends it again as plain text.
