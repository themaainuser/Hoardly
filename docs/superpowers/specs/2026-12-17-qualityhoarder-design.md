# QualityHoarder: design

Date: 2026-12-17
Status: approved by the owner on 2026-12-17 (v1 is video-only; every format comes later)

> **Amendment, 2026-12-17: the analysis goes through OpenRouter.** The owner decided that GPT-6.3 Astra is called **through OpenRouter**, not OpenAI directly. Setup step 4 already takes an **OpenRouter API key** (`sk-or-…`), checked with `GET https://openrouter.ai/api/v1/key`, and stored as `SecretKey.OPENROUTER_KEY`. That step is optional ("Skip for now") until Analyze exists. For Task 13 this supersedes every OpenAI-specific detail below (§5, §6.4, §7.4's video upload, §7.5's request shape, §8 risk 1):
> - **The model can't take video.** OpenRouter's public model list (checked 2026-12-17) gives `openai/gpt-6.3-astra` the input modalities `file, image, text, audio`, with **no video**. OpenAI's `video_read` tool and Files upload don't exist there. Pricing is the same: $8 per 1M input tokens and $40 per 1M output (the `:batch` variant is $4 / $20).
> - **So the request becomes** `POST https://openrouter.ai/api/v1/responses` (or `/chat/completions`) with model `openai/gpt-6.3-astra`, containing:
>   - about 12 still frames from the video (`MediaMetadataRetriever`, about 1024 px, JPEG) as image parts
>   - the video's audio track as one audio part: the Responses API's `input_audio` accepts `wav` or `mp3` base64, so decode the AAC to PCM and write a WAV
>   - the caption, comments, note and idea as text
> - **Refinements** send the previous analysis text plus the instruction (there's no `previous_response_id` dependency).
> - **There are no uploaded files,** so the daily OpenAI-file janitor isn't needed.
> - **The alternative, if the owner wants the model to take the whole video file:** OpenRouter documents `input_video` (base64 `data:video/mp4`) for other models, e.g. Google Gemini.

## 1. What this is and why

QualityHoarder is a personal Android app for one person, the owner. When a reel catches their eye, they share it to the app. The app saves it to the owner's own private Telegram channel with everything around it:

- the video
- its caption
- the first 50 comments
- an optional note on what caught their eye

The video then gets deleted from the phone. The channel is the owner's library.

Later, whenever they want, the owner taps **Analyze** under a reel in the channel. They give their own idea, and the bot posts why the reel works plus a version of it built around that idea. They reply in the channel to tweak it until it's theirs.

The point is a personal stash of things that are unique to the owner's taste, kept in a form they can come back to and turn into their own content.

How it's delivered:
- The app is installed from an APK file (sideloaded), not from the Play Store.
- It has one user.
- There is no server: everything runs on the phone.

## 2. Goals

1. The app appears in Android's share sheet. Sharing a reel to it starts a save.
2. It asks "What caught your eye?". The owner can type a note or skip.
3. It downloads the video to the phone. It also collects the reel's caption and its first 50 comments with usernames.
4. It posts to the owner's private Telegram channel through their bot:
   - first a JSON file with the collected data
   - then the video as a reply to that file, with a caption and an **Analyze** button
5. Once the video is in Telegram, it **deletes the video from the phone**.
6. Tapping **Analyze** makes the bot ask, in the channel, for the owner's idea. The owner can reply with an idea, reuse the saved note, or skip.
7. GPT-6.3 Astra then watches and listens to the video. With the caption, comments, note and idea, it produces an analysis and a version built around the idea. The bot posts that in the channel.
8. Replying in the channel to an analysis post makes the bot post a revised version.

## 3. Non-goals for v1

- **Automatic analysis.** Analysis runs only when the owner taps Analyze.
- **A library, search or brainstorm screen inside the app.** The Telegram channel is the library.
- **Photo posts, carousels and Stories in v1.** The owner's decision is that v1 saves videos only: Instagram reels, YouTube Shorts, and other video links. A link that turns out not to be a video ends in a visible "Not a video, not saved" notification.
  - The owner wants **every format eventually**, so nothing in v1 may assume "always one video" in a way that's hard to undo.
  - The JSON has a `kind` field, and the save pipeline has one "fetch media" step that later formats can extend.
- **Guaranteed support for sites other than Instagram and YouTube.**
  - YouTube Shorts are a supported source. youtubedl-android bundles the QuickJS JavaScript runtime and passes it to yt-dlp (`--js-runtimes quickjs:…`). yt-dlp has needed a JavaScript runtime for full YouTube support since late 2025.
  - Comments for Shorts come from yt-dlp (capped at 50).
  - Other video sites are best effort: they work if yt-dlp handles them, and fail visibly otherwise.
- **Multiple users, a Play Store release, iOS, or a cloud server.**

## 4. Anti-goals: what makes it a failure even if it works

- **A share that is silently lost.** Every share must end up in the channel, or show a visible failure with a Retry. The video is deleted from the phone only after Telegram has confirmed the upload.
- **Getting stuck in the app after sharing.** The owner goes back to Instagram right after the note sheet. The work happens in the background.
- **The owner's Instagram account getting flagged.**
  - Instagram calls happen only once per save, at a human pace, with no bulk fetching.
  - The setup screen recommends a spare Instagram account.
- **Leaking secrets.**
  - The bot token, the OpenAI API key and the Instagram session are stored encrypted on the phone.
  - They are sent only to their own service and never written to logs.
  - Telegram file URLs contain the bot token, so they are never passed to OpenAI or anywhere else.
- **Strangers spending the owner's money.** Only the owner's Analyze taps count. Taps from anyone else are ignored.
- **Spamming the channel.** The bot posts only:
  - saves
  - its idea prompt after an Analyze tap
  - analyses
  - revisions

  It ignores the owner's other posts in the channel. The owner's own notes are left alone.

## 5. Constraints and facts the design rests on

**Telegram Bot API** (core.telegram.org/bots/api):
- Size limits:
  - Uploads with multipart are limited to 50 MB for video and documents.
  - Bots can download files up to 20 MB (`getFile`).
  - Captions are limited to 1024 characters, messages to 4096 characters, and `callback_data` to 1–64 bytes.
- A bot that is an admin of a channel can post there.
  - It receives `channel_post` updates for new posts, including the owner's replies.
  - It receives `callback_query` updates for button taps on its posts. `from` is the user who tapped.
  - When it's added as an admin, it receives a `my_chat_member` update. That update carries the channel and the user who added it.
- `ForceReply` doesn't apply in channels. The owner answers by replying to a post, and the bot sees the reply's `reply_to_message` (one level deep).
- `getUpdates` and webhooks can't be used together. Updates wait on Telegram's server for at most 24 hours, so a tap made while the phone is offline gets answered when the phone comes back within 24 hours.

**Instagram:**
- There is no official API for downloading someone else's reel or reading its comments.
- Without a login, the yt-dlp extractor works only some of the time. With a logged-in session cookie (`sessionid`), it calls `GET https://www.instagram.com/api/v1/media/{pk}/info/`, which is the reliable path.
- yt-dlp reads comments from `GET /api/v1/media/{pk}/comments/?can_support_threading=true&permalink_enabled=false`, but it reads **only the first page**, and a failure there is silent. Getting 50 comments needs the app's own paginated fetch.

**OpenAI GPT-6.3 Astra** (developers.openai.com, model id `gpt-6.3-astra`):
- Video goes through the Responses API in three parts:
  1. Upload the file to the Files API with `purpose=user_data` (files up to 512 MB).
  2. Add the tool `{"type": "video_read", "execution": "server"}`.
  3. Reference the video in the user content as `{"type": "input_video_reference", "execution": "server", "file_id": "…"}`.
- OpenAI reads the video's frames and audio itself, and returns the answer in `output_text`.
- **Pricing:** $8 per 1M input tokens, $0.40 cached, and $40 per 1M output tokens. Video frames and audio are charged at the input rate, with no per-call fee.
- **Not documented:** a duration cap or codec list for video.
- **Java SDK:** the official library is `com.openai:openai-java`. Its docs show Java examples for hosted video reads: `ResponseHostedVideoReference`, `addVideoReadTool(ResponseVideoReadTool.Execution.SERVER)`, and Files upload with `FilePurpose.USER_DATA`. It says "Java 8+". Android support isn't stated.

**Android:**
- On Android 15+, the `dataSync` and `mediaProcessing` foreground service types are limited to 6 hours per 24 hours.
- `specialUse` has no stated time limit. It needs the `FOREGROUND_SERVICE_SPECIAL_USE` permission and a `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` manifest property. Play review doesn't apply because the app is sideloaded.
- Some phone brands close background apps aggressively, so the app asks to be exempted from battery optimization.

**Development machine:**
- Android SDK at `C:\android_sdk`: platform `android-35`, build-tools 34.0.0 and 35.0.0, platform-tools 37.0.1, cmdline-tools 22.0, license accepted.
- JDK 17.0.12.
- Gradle 8.9 and 9.2.0 are already in the Gradle cache.
- adb is available.
- So the project targets **compileSdk/targetSdk 35** with an Android Gradle Plugin that works with that SDK and JDK 17 (for example, AGP 8.7.x on the cached Gradle 8.9), and needs no extra SDK installs. Library versions are pinned to ones that work with compileSdk 35.

## 6. Approaches considered

### 6.1 What answers the Analyze button. Decided by the owner: the phone.

| Option | Trade-off |
|---|---|
| **Phone listens (chosen)** | One Kotlin app and no server. Needs a permanent notification and an exemption from battery optimization. While the phone is off or offline, taps wait (up to 24 h). |
| Small cloud bot | Answers instantly even with the phone off. A second piece outside the app, and it needs a cloud account. |
| Button opens the app | Telegram buttons can't reliably open an arbitrary app, and this breaks the "do it in Telegram" flow. Rejected. |

### 6.2 Where saves go. Decided by the owner: a private channel.

The owner's private channel, with the bot as an admin. The alternative was the bot's private chat. A channel is a cleaner library and is easier to browse.

### 6.3 Where the Analyze conversation happens. Decided by the owner: right in the channel.

| Option | Trade-off |
|---|---|
| **In the channel, as replies (chosen)** | Nothing extra to set up. The bot's prompts, the owner's ideas and the analyses sit between the reels as posts. |
| In each reel's comments (a linked discussion group) | Keeps the feed to reels only. Needs a second group linked to the channel. |
| In the bot's private chat | A clean channel, but the owner would jump between two chats. |

### 6.4 What analyzes. Decided by the owner: GPT-6.3 Astra.

GPT-6.3 Astra sees and hears the video, so voiceovers, music and spoken hooks are part of the analysis. The earlier option was Claude Opus 5.5 on still frames. It was cheaper ($4 / $20 per 1M tokens), but it couldn't hear audio.

Calls go through the official `openai-java` library. If that library won't run on Android, the app calls the same Responses and Files endpoints directly over HTTPS with OkHttp. *(My call.)*

### 6.5 How the video is downloaded. My call: yt-dlp inside the app.

| Option | Trade-off |
|---|---|
| **yt-dlp via youtubedl-android (chosen)** | A maintained extractor that fixes Instagram breakages quickly. The app can update yt-dlp at runtime (`updateYoutubeDL`) without a new APK. Adds tens of MB to the APK (it bundles Python and ffmpeg). |
| Own Kotlin calls to Instagram's API | A tiny APK, but every Instagram change needs a code fix and a new APK. |

### 6.6 How the comments are fetched. My call: the app's own paginated fetch.

yt-dlp reads only one page of comments, which is fewer than 50. The app makes its own paginated calls to the same endpoint with the owner's Instagram session. For links outside Instagram, it uses whatever comments yt-dlp returns, capped at 50.

## 7. The design

### 7.1 First-run setup screen

Setup is five steps. Each shows a ✓ when done, and any of them can be redone later from Settings.

1. **Telegram bot.** The owner creates a bot with @BotFather and pastes its token. The app validates it with `getMe` and shows the bot's name.
2. **Channel.**
   - The screen says:

     > Create a private channel (any name, e.g. "Reel Vault"), then add @<bot> as an admin with *Post*, *Edit* and *Delete messages*.

   - The app polls `getUpdates` until a `my_chat_member` update shows the bot became an admin of a channel.
   - It stores that channel's id as **the channel**, and the update's `from.id` as **the owner user id**. It shows "Connected to Reel Vault".
   - From then on, the bot ignores every other chat.
   - If the channel already has a pinned QualityHoarder backup (§7.9), the app offers to restore from it. This is what happens on a new phone or after a reinstall.
3. **Instagram login.**
   - An in-app WebView opens `https://www.instagram.com/accounts/login/`.
   - Once a `sessionid` cookie exists, the app copies the instagram.com cookies from `CookieManager` and stores them encrypted. It shows "Logged in as @username".
   - A note recommends a spare account.
   - If a later call fails because the session expired, a notification asks the owner to log in again.
4. **OpenAI API key.** The owner pastes it. The app validates it with a free call that lists models.
5. **Permissions.** The app asks for notifications (Android 13+) and for exemption from battery optimization.
   - On phones whose makers add their own background killer (Xiaomi/HyperOS, Oppo/Realme/ColorOS, Vivo, OnePlus, Huawei, Samsung's "sleeping apps"), the app shows one extra screen. It explains the needed setting (Autostart, or allowing background activity) and opens that maker's settings page where possible. If it can't, it opens the app's info page. The maker is detected from `Build.MANUFACTURER`. *(My call.)*
   - Then it starts the listener (§7.4).

### 7.2 Sharing a reel

- An activity declares an `ACTION_SEND` filter for `text/plain`, which is how Instagram shares a reel link. The app takes the first URL in `EXTRA_TEXT`. If there's no URL, it shows a short error and closes.
- The activity appears as a translucent bottom sheet over Instagram:

```
┌─────────────────────────────────────┐
│ Save to QualityHoarder          ✕   │
│ instagram.com/reel/C9xYz…           │
│ ┌─────────────────────────────────┐ │
│ │ What caught your eye? (optional)│ │
│ └─────────────────────────────────┘ │
│            [ Skip ]   [ Save ]      │
└─────────────────────────────────────┘
```

- What each control does:
  - **Save** stores the note.
  - **Skip** saves without a note.
  - Both close the sheet at once and queue the save job.
  - **✕** cancels, and nothing is saved.
  - The back button behaves like Skip, so a share is never lost by accident.
- If the same reel was already saved, the sheet says so ("Saved on 12 Dec") and offers **Save again**.

### 7.3 The save job, in the background, one per reel

The job runs through WorkManager, as unique work for each save:
- It requires a network connection, and runs expedited when possible.
- Each step's result is written to a local database (Room), so a retry picks up at the step that failed.
- Nothing already posted is posted again.
- A progress notification shows the current step.

The steps:

1. **Resolve.** Normalize the URL. For Instagram, take the shortcode from `/reel/`, `/reels/` or `/p/`, and compute the media `pk` from it with Instagram's base64 alphabet.
2. **Download.**
   - Run yt-dlp into the app's **private cache folder**, never the shared Movies folder or the gallery.
   - Pass the stored cookies as a Netscape-format cookies file, also in private storage. yt-dlp writes the video and an info JSON.
   - Choose the format:
     - Pick the best MP4 **under 20 MB**, so the bot can always fetch it back from Telegram later.
     - If there is none, pick the best under 50 MB and mark the save as "too big to fetch back". Analysis then downloads it again from the source.
     - If nothing is under 50 MB, the video can't be posted (see step 6).
3. **Metadata.** From the info JSON, read the caption (description), uploader, post date, duration, and like and view counts where present.
4. **Comments.**
   - **For Instagram:** call `GET https://www.instagram.com/api/v1/media/{pk}/comments/?can_support_threading=true&permalink_enabled=false`.
     - Send the session cookies and the headers the Instagram web app sends: `X-IG-App-ID`, `X-CSRFToken` taken from the `csrftoken` cookie, and a normal browser User-Agent.
     - Keep following the next-page cursor the response returns until there are 50 top-level comments or no more pages. Wait about 1–2 s between pages.
     - Keep the username, text, like count and time. Replies are left out.
   - **If the fetch fails:** set `comments_status` to `unavailable`, record why, and carry on.
5. **Post the JSON.** Call `sendDocument` with `reel_<shortcode>.json` (schema in §7.6) to the channel.
6. **Post the video.**
   - Call `sendVideo` to the channel with:
     - `reply_parameters` pointing at the JSON post
     - `supports_streaming=true`
     - a caption (format below, trimmed to 1024 characters)
     - an inline keyboard with one button, `🔍 Analyze`, whose `callback_data` is `an:<saveId>`
   - If the video couldn't be downloaded under 50 MB, post the caption as a text post instead. It replies to the JSON, carries the same button, and says the video wasn't uploaded.
7. **Delete from the phone.** Only after Telegram confirms the video post, delete the downloaded video, the info JSON and every temp file for this save. Keep the save's row in the database: Telegram message ids, the video's Telegram `file_id`, the text data and the status.
8. **Done.**
   - The save is marked as sent, and a notification says "Saved to your channel".
   - On any failure, a notification gives the reason and a **Retry** action. Temp files of a failed save are kept until it succeeds or is discarded.

Caption format (empty lines are left out):

```
💡 <owner's note>
👤 @<uploader>
📝 <reel caption, trimmed to fit>
🔗 <url>
```

**Why the JSON comes first:** it gives a second way to rebuild a save, after the pinned backup (§7.9). When Analyze is tapped, the callback usually carries the tapped post, which is the video with its `file_id` and caption. That post's `reply_to_message` is the JSON post, with its own `file_id`.

Telegram types this field as `MaybeInaccessibleMessage`, so it can arrive with no content. So it's only a fallback: the pinned backup is the main way to restore. *(My call.)*

**How the channel looks:**

```
📢 Reel Vault (private channel)
  📎 reel_C9xYz.json
  ↪ [ ▶ reel video ]
    💡 the transition at 0:04 …
    👤 @someone · 🔗 instagram.com/reel/C9xYz…
            [ 🔍 Analyze ]
  ↪ 💭 How should I analyze this video? Reply to this post with your own idea, or pick one below. The video, caption and comments are always included.
            [ Video + my note ]  [ Video only, suggest ideas ]
  ↪ (you) for my coffee page
  ↪ 🔍 Analysis: why it works + your version
  ↪ (you) make it 3 scenes, more casual
  ↪ ✏️ Revised version
```

### 7.4 The listener: the bot's brain on the phone

**The service:**
- A foreground service of type `specialUse` keeps a low-priority, permanent notification: "Listening for Telegram".
- It starts:
  - after setup
  - when the phone boots (`BOOT_COMPLETED`)
  - whenever the app is opened
- A periodic WorkManager check (every 15 min) restarts it if it has died.

**The polling loop:**
- It long-polls `getUpdates` (timeout about 50 s) with `allowed_updates` set to `channel_post`, `callback_query` and `my_chat_member`.
- The update offset is saved, so a restart never handles an update twice.
- Network errors back off and retry.
- Only updates from the channel are handled.
- A callback query counts only if `from.id` is the owner user id.
- Posts the bot made itself are ignored. The bot keeps the ids of the messages it sent.

**The Analyze flow:**

1. **The owner taps `🔍 Analyze`** (callback `an:<saveId>`).
   - The app answers the callback query right away. If the phone was offline long enough for the query to expire, that answer fails harmlessly.
   - If the save isn't in the database, the app restores it from the pinned backup (§7.9). If that fails, it rebuilds the save from the tapped post (§7.3).
   - The app posts in the channel a reply to the video: "💭 How should I analyze this video? Reply to this post with your own idea, or pick one below. The video, caption and comments are always included." It has the buttons `[Video + my note]` (only when a note exists) and `[Video only, suggest ideas]`, with callbacks `idea:<saveId>:note` and `idea:<saveId>:none`.
   - The app records prompt post id → saveId.
2. **The idea arrives** in one of two ways:
   - a `channel_post` whose `reply_to_message` is that prompt (the post's text is the idea)
   - one of the two buttons
3. **Analysis** (§7.5).
   - The app posts "⏳ Analyzing…" as a reply to the idea (or to the prompt, when a button was used).
   - It replaces that post with the result (`editMessageText`). If the result is too long, it continues in more posts of under 4096 characters each.
   - It records each analysis post id → (saveId, OpenAI response id).
4. **Refine.**
   - A `channel_post` that replies to an analysis or revision post is an instruction ("make it 3 scenes, more casual").
   - The app continues the conversation through the Responses API with `previous_response_id`, so the video doesn't need to be sent again.
   - It posts the revised version as a reply.
   - If the earlier response can't be found (expired, or the database was wiped), it starts a new request from the text of the post being replied to plus the instruction.
5. **Everything else is ignored:**
   - other `channel_post`s (the owner's own notes)
   - replies to the reel or JSON posts
   - replies to an idea prompt whose save can't be found. In that last case the bot answers once: "I lost track of this one. Tap 🔍 Analyze again."

**Getting the video for an analysis.** The video is no longer on the phone. The app:
1. Downloads it from Telegram with `getFile` into the private cache. This works when it's 20 MB or less, which the save step aims for.
2. If it's bigger, or Telegram fails, downloads it again from the original URL with yt-dlp.
3. Uploads it to OpenAI Files (`purpose=user_data`).
4. Deletes the local copy as soon as the upload finishes.

The OpenAI file id is stored with the save, so later analyses of the same reel reuse it. A daily job deletes OpenAI files that haven't been used for 7 days. If no video can be obtained, the app analyzes the caption and comments alone, and the post says so.

### 7.5 The analysis

**The request** (Responses API, model `gpt-6.3-astra`):
- tools: `[{"type": "video_read", "execution": "server"}]`
- input: one user message with:
  - the `input_video_reference` (file id)
  - an `input_text` holding the instructions, the caption, the comments (username, text, likes), the owner's note, the owner's idea and the video's duration

**The output** is Telegram-friendly text (HTML parse mode, correctly escaped) in four sections:
1. **What happens**: a short scene-by-scene description, including what's said, on-screen text, and the music or sound.
2. **Why it works**: the hook in the first seconds, structure and pacing, editing and format techniques, how the audio is used (voiceover, trending sound, beat-synced cuts), and the mood.
3. **What people react to**: the themes in the comments, quoting 2–3 notable comments with their usernames.
4. **Your version**: built around the owner's idea, with the concept, the opening hook, a scene or shot list, audio suggestions, a caption draft and practical tips. If there's no idea, 3 short directions the owner could take it.

**Cost:**
- The price is $8 per 1M input tokens and $40 per 1M output tokens.
- How many tokens a video costs depends on how much the model chooses to read.
- A rough estimate is 20–60 cents per analysis, and revisions cost less.
- The first real analysis is measured, and the actual cost (from the response's `usage`) is logged in the app.
- Nothing is spent unless the owner taps Analyze.

### 7.6 The JSON file posted with each reel

```json
{
  "schema": "qualityhoarder.save/v1",
  "id": "<saveId>",
  "kind": "video",
  "saved_at": "2026-12-17T10:42:00+05:30",
  "my_note": "the transition at 0:04 is so clean",
  "source": {
    "platform": "instagram",
    "url": "https://www.instagram.com/reel/C9xYz.../",
    "shortcode": "C9xYz...",
    "uploader": "someone",
    "posted_at": "2026-12-10T18:03:00Z",
    "duration_sec": 27,
    "like_count": 12034,
    "view_count": null
  },
  "caption": "full original caption",
  "comments_status": "ok",
  "comments": [
    { "username": "a_user", "text": "the cut at 0:04 😮", "like_count": 210, "posted_at": "2026-12-10T19:00:00Z" }
  ],
  "video": {
    "size_bytes": 8123456,
    "width": 1080,
    "height": 1920
  }
}
```

- `my_note` is `null` when the note was skipped.
- `comments_status` takes one of three values:
  - `ok`: got 50, or every comment there is
  - `partial`: stopped early
  - `unavailable`: failed
- Unknown fields are `null`.

### 7.7 The app's own screens

These are kept deliberately small:

- **Home.**
  - A listener status row: Running or Stopped, with a Start button.
  - A list of saves, newest first. Each shows a thumbnail (taken before the video is deleted and kept small), @uploader, date and status: Downloading, Uploading, In channel or Failed. Tapping a failed save retries it.
- **Settings.**
  - Redo any setup step.
  - "Update downloader" (yt-dlp), which also runs automatically about once a week.
  - How many comments to collect (default 50).
  - The running total of analysis cost.

### 7.8 Building and delivering it

- **Stack:**
  - Kotlin, Gradle Kotlin DSL, Jetpack Compose (Material 3).
  - Room, WorkManager, DataStore, OkHttp, kotlinx.serialization.
  - youtubedl-android: `io.github.junkfood02.youtubedl-android:library` and `:ffmpeg`. It needs `android:extractNativeLibs="true"`.
  - `com.openai:openai-java`.
- **SDK:** compileSdk and targetSdk 35, using the SDK at `C:\android_sdk` through `local.properties`, plus the Gradle wrapper.
- **ABI:** the build is for `arm64-v8a` only, to keep the APK smaller. Before the first install, the phone's CPU type is read over adb (`ro.product.cpu.abilist`), and `armeabi-v7a` is added if needed. *(My call.)*
- **Foreground service type:** `specialUse` exists only on Android 14+. On older Android, the listener runs as a plain foreground service.
- **Signing:** a release signing key is generated once and kept in the project folder, outside version control. The owner is told to back it up. Every build is signed with it, so updates install over the previous version and keep its data. *(My call.)*
- **Install:** either copy the APK to the phone, or install it with adb over USB debugging.
- **Tests:**
  - Unit tests for the pure logic:
    - URL and shortcode parsing, and shortcode → pk
    - building and trimming the caption
    - building the JSON
    - routing updates: Analyze tap, idea reply, idea buttons, refine reply, ignored posts, and taps from non-owners
    - splitting long messages
  - Flows that need a device are checked by hand on the phone, against a checklist.

### 7.9 The backup pinned in the channel

**What it holds:** after every change to the save data, the app keeps one pinned message in the channel up to date: a document, `qualityhoarder-backup.json`, sent without a notification. For every save, it has:
- the save id
- the channel message ids (JSON, video, prompts, analyses)
- the Telegram file ids
- the text data (note, caption, comments)
- the OpenAI file id and response ids

It has no secrets: no tokens, keys or cookies.

**How it's kept current:**
- The first time, the app sends the document and pins it (`pinChatMessage`, with `disable_notification`).
- After that, it replaces the file in the same message (`editMessageMedia`).
- Writes are batched, at most about once a minute.

**How it's restored:** during setup on a new phone, `getChat` returns the channel's `pinned_message`. The app downloads the document with `getFile` and loads it into the database.

*(My call: it makes "Telegram is the library" hold even when the phone is lost.)*

## 8. Risks to check first, before building the rest

1. **openai-java on Android, including `video_read` support.** Confirm the library runs on Android and has the hosted video-read types. If it doesn't, use direct HTTPS calls (§6.4).
2. **yt-dlp with cookies on a real reel.** On the owner's phone, confirm a download works with the stored session and that a format under 20 MB is offered.
3. **The Instagram comments endpoint.** Confirm the required headers, the pagination cursor's name and behavior, and that a popular reel returns 50 comments.
4. **Channel behavior.** Confirm that:
   - the bot receives the owner's replies as `channel_post`, with `reply_to_message` filled in
   - a callback query from a channel post carries the owner's `from.id`
   - the bot doesn't receive updates for its own posts (or that it filters them)
5. **The listener surviving on the owner's phone** overnight, with the screen off.
6. **The real cost of one analysis.**
7. **The pinned backup.** Confirm that `editMessageMedia` can replace the document in a pinned channel post, and that `getChat` returns it as `pinned_message`.

**Build order:** saving to the channel (sharing, download, comments, posting, deleting the video) doesn't need OpenAI. So it's built and tested on the phone first. Analysis comes last, and that's when the OpenAI key and access to `gpt-6.3-astra` are needed.

## 9. Left to the builder

- Package and module names.
- Code architecture and the database schema.
- Exact UI styling.
- minSdk (26 or higher is fine).
- Prompt wording.
- Retry and backoff numbers.
- How secrets are encrypted (Keystore-backed).
- The exact Telegram text formatting.
- Exact library versions, within the compileSdk 35 / JDK 17 constraint.
