# QualityHoarder Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a sideloaded Kotlin Android app. Sharing a video (an Instagram reel or YouTube Short) to it saves the video, its caption, its first 50 comments and the owner's note to the owner's private Telegram channel, then deletes the video from the phone. Tapping 🔍 Analyze in the channel runs a GPT-6.3 Astra analysis that the owner refines by replying.

**Architecture:**
- The app has one `app` module:
  - Pure logic (parsing, formatting, routing, cost, JSON) lives in plain Kotlin objects with JVM unit tests.
  - Input/output (yt-dlp, Telegram, Instagram, OpenAI, Room) sits behind small interfaces, so the save pipeline and the bot controller can be tested with fakes.
- Two long-running parts:
  - a WorkManager **save job** per share
  - a `specialUse` **listener service** that long-polls Telegram and dispatches routed actions

**Tech Stack:**
- Kotlin 2.0.20, AGP 8.7.3, Gradle 8.9 (wrapper)
- Jetpack Compose (BOM 2024.10.00, Material 3)
- Room 2.6.1 (KSP 2.0.20-1.0.25), WorkManager 2.9.1, DataStore 1.1.1
- OkHttp 4.12.0, kotlinx.serialization 1.7.3, coroutines 1.8.1
- youtubedl-android 0.18.1 (library and ffmpeg)
- openai-java (latest version that has `ResponseVideoReadTool`, added in Task 13)
- JUnit 4, MockWebServer 4.12.0

**Spec:** `docs/superpowers/specs/2026-12-17-qualityhoarder-design.md` (read it before any task; section numbers below refer to it).

## Global Constraints

**Project**
- applicationId and root package: `com.qualityhoarder`.
- compileSdk 35, targetSdk 35, minSdk 26. JDK 17. The SDK is at `C:\android_sdk`, referenced from `local.properties` (`sdk.dir=C\:\\android_sdk`), which is gitignored.
- ABI filter: `arm64-v8a` only. youtubedl-android needs `android:extractNativeLibs="true"` and `packaging.jniLibs.useLegacyPackaging = true`.
- Kotlin, AGP, KSP and Compose BOM versions are pinned as in Tech Stack. These match what is already in the machine's Gradle cache. Do not upgrade them unless a task says so.

**Telegram**
- Bot uploads are at most 50 MB.
- `getFile` downloads are at most 20 MB.
- Captions are at most 1024 characters and messages at most 4096 characters. Both are counted in UTF-16 code units, on the text after parsing.
- `callback_data` is at most 64 bytes.
- Captions are sent as plain text (no `parse_mode`). Bot replies (prompts, analyses) use `parse_mode=HTML`.

**Video size**
- Choose the best format estimated at 20 MB or less.
- If none fits, choose the best at 50 MB or less and set `tooBigToFetchBack = true`.
- If none is at 50 MB or less, post the text post with no video.

**Comments**
- Default limit 50 (configurable).
- Top-level comments only.
- Wait 1–2 s between Instagram pages.
- Instagram requests send:
  - `X-IG-App-ID: 936619743392459`
  - `X-CSRFToken` set to the `csrftoken` cookie
  - `X-Requested-With: XMLHttpRequest`
  - `Referer: https://www.instagram.com/`
  - a desktop Chrome User-Agent
  - the session cookies

**OpenAI**
- Model `gpt-6.3-astra`.
- The tool is `{"type":"video_read","execution":"server"}`, and the video part is `{"type":"input_video_reference","execution":"server","file_id":…}`.
- Files are uploaded with `purpose=user_data`.
- Cost is $8.00 per 1M input tokens, $0.40 per 1M cached input tokens and $40.00 per 1M output tokens.

**Security**
- Secrets never go in logs, exception messages, the backup or the JSON. The secrets are the bot token, the OpenAI key and the Instagram cookies.
- A Telegram file URL contains the token. Never pass it anywhere except the downloader.

**Bot behavior**
- The bot acts only on its channel.
- It counts callbacks only from `ownerUserId`.
- It ignores its own posts and the owner's posts that aren't replies.

**Deleting files**
- Delete the downloaded video only after Telegram returns the posted video message. A failed save keeps its temp files.

**Exact copy**
- `What caught your eye? (optional)`
- `Not a video, not saved`
- `Saved to your channel`
- `Listening for Telegram`
- `🔍 Analyze`
- `💭 How should I analyze this video? Reply to this post with your own idea, or pick one below. The video, caption and comments are always included.`
- `Video + my note`
- `Video only, suggest ideas`
- `⏳ Analyzing…`
- `I lost track of this one. Tap 🔍 Analyze again.`
- `Already waiting for your idea above.`

**JSON:** the schema is `qualityhoarder.save/v1`, with `"kind": "video"` (spec §7.6). Explicit `null` is written for unknown fields.

**Commits:** run `git add` with explicit paths. Every commit message ends with a blank line and then `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

**Tests:** run them with `.\gradlew.bat :app:testDebugUnitTest` from the project root (PowerShell). Unit tests use only JVM APIs; never use `android.*` or `org.json` in tested code.

## Review Focus

1. **Share text with noise.** For example `Check this 🔥 https://www.instagram.com/reel/ABC123/?igsh=xyz more text`, or an `instagram.com/share/reel/…` short link. Expected: the first URL is used, `igsh` and other query parameters are stripped, and `/share/` links are followed through their redirect before parsing. → Task 2.
2. **A caption full of emoji, `<`, `&` and very long text.** Expected:
   - The caption never goes over 1024 characters and never splits an emoji (surrogate pair).
   - The model's HTML output never makes Telegram reject the message with "can't parse entities".
   - If it still does, the bot resends the text as plain text.
   → Tasks 3 and 13.
3. **The same reel shared twice in a row (a double tap).** Expected: a single save and a single post. The second share shows "Saved on …" with Save again. → Tasks 8 and 9.
4. **The network drops in the middle of a save.** Expected:
   - The job retries and resumes at the failed step.
   - The JSON is never posted twice.
   - The video is not deleted before the video post exists.
   → Task 8.
5. **Analyze tapped twice, or tapped by someone other than the owner.** Expected:
   - A second tap while a prompt is still unanswered (posted less than 1 h ago) posts no new prompt and answers the callback with `Already waiting for your idea above.`
   - A tap from someone other than the owner does nothing.
   → Tasks 11 and 13.

---

## File map

All source is under `app/src/main/java/com/qualityhoarder/`. All tests are under `app/src/test/java/com/qualityhoarder/`, with fixtures in `app/src/test/resources/fixtures/`.

| File | Responsibility |
|---|---|
| `QualityHoarderApp.kt` | Application: youtubedl/ffmpeg init, notification channels, periodic workers |
| `link/LinkParser.kt`, `link/LinkResolver.kt` | URL extraction and classification, shortcode → pk, following `/share/` redirects |
| `telegram/TelegramModels.kt`, `telegram/TelegramApi.kt`, `telegram/TgText.kt` | Bot API types and client; escaping, trimming, splitting and HTML sanitizing |
| `core/SecretStore.kt`, `core/AppSettings.kt`, `core/InstagramSession.kt` | Keystore-encrypted secrets, DataStore settings, cookie helpers |
| `data/SaveRecord.kt`, `data/BotMessageLink.kt`, `data/AppDatabase.kt`, `data/SaveRepository.kt` | Room entities, DAO, repository interface and Room implementation |
| `save/SaveDocument.kt`, `save/CaptionFormatter.kt` | JSON schema v1, channel caption |
| `media/MediaInfo.kt`, `media/YtDlpInfoParser.kt`, `media/FormatSelector.kt`, `media/MediaFetcher.kt` | yt-dlp probe and download, format choice |
| `instagram/InstagramComments.kt` | Paginated comments client and parser |
| `save/SavePipeline.kt`, `save/ChannelPoster.kt`, `save/SaveWorker.kt` | Resumable save steps, Telegram posting adapter, WorkManager job |
| `share/ShareActivity.kt`, `share/ShareIntake.kt` | Share sheet bottom sheet, duplicate check, enqueue |
| `notify/Notifications.kt` | Channels and notification builders |
| `backup/BackupCodec.kt`, `backup/BackupManager.kt`, `backup/BackupWorker.kt` | Pinned backup publish and restore |
| `bot/UpdateRouter.kt`, `bot/BotController.kt`, `bot/ListenerService.kt`, `bot/ListenerWatchdogWorker.kt`, `bot/BootReceiver.kt` | Routing updates to actions, carrying them out, the polling service |
| `analysis/AnalysisPrompt.kt`, `analysis/Cost.kt`, `analysis/VideoAnalyzer.kt`, `analysis/OpenAiVideoAnalyzer.kt`, `analysis/VideoSource.kt`, `analysis/AnalysisService.kt`, `analysis/OpenAiFileJanitorWorker.kt` | GPT-6.3 Astra analysis |
| `ui/MainActivity.kt`, `ui/setup/*`, `ui/home/*`, `ui/settings/*` | Setup (5 steps and the maker-specific background screen), Home, Settings |
| `ui/setup/OemBackgroundSettings.kt` | Pure mapping from phone maker to background-settings screen |
| `media/YtDlpUpdateWorker.kt` | Weekly yt-dlp self-update |

---

### Task 1: Project scaffold that builds

**Files:**
- Create:
  - `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`
  - the Gradle wrapper (8.9)
  - `.gitignore`, `local.properties`
  - `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`
  - `QualityHoarderApp.kt`, `ui/MainActivity.kt`
  - `app/src/test/java/com/qualityhoarder/SmokeTest.kt`

**Interfaces:**
- Produces: a building project, and `QualityHoarderApp` (registered in the manifest) that calls `YoutubeDL.getInstance().init(this)` and `FFmpeg.getInstance().init(this)` on a background thread at start-up.

- [ ] **Step 1: Initialize git and commit the spec.**
  - Run `git init` and `git branch -M main`.
  - `.gitignore`: `.gradle/`, `build/`, `app/build/`, `local.properties`, `keystore.properties`, `*.jks`, `.idea/`, `*.iml`.
  - Commit `docs/` and `.gitignore`.
- [ ] **Step 2: Generate the wrapper.** Run `& C:\Gradle\gradle-8.9\bin\gradle.bat wrapper --gradle-version 8.9 --distribution-type bin`. Expected: `gradlew.bat` and `gradle/wrapper/gradle-wrapper.properties` pointing at `gradle-8.9-bin.zip`.
- [ ] **Step 3: Write the version catalog and build files.**
  - Use exactly the Tech Stack versions.
  - Plugins: `com.android.application`, `org.jetbrains.kotlin.android`, `org.jetbrains.kotlin.plugin.compose`, `org.jetbrains.kotlin.plugin.serialization`, `com.google.devtools.ksp`.
  - `app` dependencies:
    - compose-bom, material3, activity-compose 1.9.3, core-ktx 1.13.1
    - lifecycle-runtime-ktx, viewmodel-compose and runtime-compose 2.8.7
    - room-runtime and room-ktx, with room-compiler on `ksp`
    - work-runtime-ktx, datastore-preferences, okhttp, kotlinx-serialization-json, kotlinx-coroutines-android
    - `io.github.junkfood02.youtubedl-android:library:0.18.1` and `:ffmpeg:0.18.1`
  - Test dependencies: junit 4.13.2, kotlinx-coroutines-test 1.8.1, mockwebserver 4.12.0.
  - Add `testOptions.unitTests.isReturnDefaultValues = true`, `ndk.abiFilters += "arm64-v8a"` and `buildFeatures.compose = true`.
- [ ] **Step 4: Write the manifest.**
  - `android:extractNativeLibs="true"` and `android:name=".QualityHoarderApp"`.
  - `MainActivity` as the launcher, showing a `Text("QualityHoarder")`.
  - Permissions: `INTERNET`, `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `FOREGROUND_SERVICE_DATA_SYNC`, `RECEIVE_BOOT_COMPLETED`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`.
- [ ] **Step 5: Write `SmokeTest`** with `@Test fun toolchainRuns() = assertEquals(4, 2 + 2)`.
- [ ] **Step 6: Build.**
  - Run `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest`.
  - Expected: `BUILD SUCCESSFUL`, and `app/build/outputs/apk/debug/app-debug.apk` exists.
  - If the build fails with "incompatible version of Kotlin" from a library, raise Kotlin to the lowest version that reads that library's metadata, with the KSP release that matches it, and record the change in the catalog comment.
- [ ] **Step 7: Commit** with the message "Scaffold QualityHoarder Android project".

### Task 2: Link parsing and resolving

**Files:**
- Create: `link/LinkParser.kt`, `link/LinkResolver.kt`
- Test: `link/LinkParserTest.kt`, `link/LinkResolverTest.kt`

**Interfaces:**
- Produces:
  - `sealed interface SourceLink { val url: String }`
  - `data class InstagramLink(override val url: String, val shortcode: String) : SourceLink`
  - `data class OtherVideoLink(override val url: String, val host: String) : SourceLink`
  - `object LinkParser`:
    - `fun firstUrl(text: String?): String?`
    - `fun classify(url: String): SourceLink?` (returns null when the string isn't an http(s) URL)
    - `fun shortcodeToPk(shortcode: String): String`
  - `class LinkResolver(client: OkHttpClient)` with `suspend fun resolve(url: String): String`

- [ ] **Step 1: Write the failing tests.**

```kotlin
@Test fun firstUrlIgnoresSurroundingText() = assertEquals(
    "https://www.instagram.com/reel/ABC123/?igsh=xyz",
    LinkParser.firstUrl("Check this 🔥 https://www.instagram.com/reel/ABC123/?igsh=xyz more text"))
@Test fun firstUrlNullWhenNone() = assertNull(LinkParser.firstUrl("no link here"))
@Test fun classifiesReelAndStripsQuery() = assertEquals(
    InstagramLink("https://www.instagram.com/reel/ABC123/", "ABC123"),
    LinkParser.classify("http://instagram.com/reels/ABC123?igsh=xyz&utm_source=ig"))
@Test fun classifiesPostPath() = assertEquals("XYZ", (LinkParser.classify("https://www.instagram.com/p/XYZ/") as InstagramLink).shortcode)
@Test fun classifiesUserPrefixedReel() = assertEquals("ABC", (LinkParser.classify("https://www.instagram.com/someone/reel/ABC/") as InstagramLink).shortcode)
@Test fun classifiesShorts() = assertEquals(
    OtherVideoLink("https://www.youtube.com/shorts/dQw4w9WgXcQ", "www.youtube.com"),
    LinkParser.classify("https://www.youtube.com/shorts/dQw4w9WgXcQ?si=abc"))
@Test fun pkFromShortcode() {
    assertEquals("0", LinkParser.shortcodeToPk("A")); assertEquals("1", LinkParser.shortcodeToPk("B"))
    assertEquals("64", LinkParser.shortcodeToPk("BA")); assertEquals("4096", LinkParser.shortcodeToPk("BAA"))
    assertEquals("63", LinkParser.shortcodeToPk("_"))
    assertEquals(LinkParser.shortcodeToPk("BAAAAAAAAAA"), LinkParser.shortcodeToPk("BAAAAAAAAAAzzzz")) // only first 11 chars
}
// LinkResolverTest with MockWebServer: GET /share/reel/xyz → 301 Location /reel/ABC/ ; resolve(server.url("/share/reel/xyz")) endsWith "/reel/ABC/"
// and resolve(non-share url) returns it unchanged without any request (server.requestCount == 0)
```

- [ ] **Step 2: Run the tests.** `.\gradlew.bat :app:testDebugUnitTest --tests "com.qualityhoarder.link.*"`. Expected: they fail to compile.
- [ ] **Step 3: Implement.**
  - **Query parameters:** strip them all for Instagram. For YouTube keep only `v` and drop the rest (so `/shorts/<id>` has none).
  - **Instagram URLs:** normalize to `https://www.instagram.com/<reel|p>/<code>/`, mapping `reels` to `reel`.
  - **`shortcodeToPk`:** use `BigInteger` base 64 with the alphabet `ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_`, over the first 11 characters.
  - **`LinkResolver.resolve`:** make a request only when the path starts with `/share/`. Use `GET` with redirects followed, and return `response.request.url`.
- [ ] **Step 4: Run the tests.** Expected: they pass.
- [ ] **Step 5: Commit** with the message "Add link parsing and share-link resolving".

### Task 3: Telegram client and text helpers

**Files:**
- Create: `telegram/TelegramModels.kt`, `telegram/TelegramApi.kt`, `telegram/TgText.kt`
- Test: `telegram/TgTextTest.kt`, `telegram/TelegramApiTest.kt`

**Interfaces:**
- Produces: `@Serializable` models with snake_case `@SerialName`s, decoded with `ignoreUnknownKeys = true`:
  - `TgUpdate(updateId, message, channelPost, callbackQuery, myChatMember)`
  - `TgMessage(messageId: Long, chat: TgChat, date: Long, text: String?, caption: String?, video: TgVideo?, document: TgDocument?, replyToMessage: TgMessage?, from: TgUser?)`
  - `TgChat(id: Long, type: String, title: String?, pinnedMessage: TgMessage?)`
  - `TgUser(id: Long, isBot: Boolean, username: String?)`
  - `TgCallbackQuery(id: String, from: TgUser, message: TgMessage?, data: String?)`
  - `TgChatMemberUpdated(chat: TgChat, from: TgUser, newChatMember: TgChatMember(status: String, user: TgUser))`
  - `TgVideo(fileId, fileSize: Long?)`, `TgDocument(fileId, fileName: String?, fileSize: Long?)`
  - `InlineButton(text: String, callbackData: String)`; a keyboard is `List<List<InlineButton>>`
- Produces: `interface TelegramApi`, implemented by `class HttpTelegramApi(token: String, client: OkHttpClient, baseUrl: HttpUrl = "https://api.telegram.org".toHttpUrl()) : TelegramApi`. Later tasks depend only on the interface, and their tests use in-memory fakes. Its suspend functions:
  - `getMe(): TgUser`
  - `getUpdates(offset: Long?, timeoutSec: Int, allowed: List<String>): List<TgUpdate>`
  - `sendDocument(chatId: Long, file: File, fileName: String, replyTo: Long? = null, silent: Boolean = false): TgMessage`
  - `sendVideo(chatId: Long, file: File, caption: String, replyTo: Long?, keyboard: List<List<InlineButton>>?, width: Int?, height: Int?, durationSec: Int?): TgMessage`
  - `sendMessage(chatId: Long, text: String, html: Boolean, replyTo: Long?, keyboard: List<List<InlineButton>>? = null): TgMessage`
  - `editMessageText(chatId: Long, messageId: Long, text: String, html: Boolean): TgMessage`
  - `editMessageDocument(chatId: Long, messageId: Long, file: File, fileName: String): TgMessage`
  - `answerCallbackQuery(id: String, text: String? = null)`
  - `pinChatMessage(chatId: Long, messageId: Long)`
  - `getChat(chatId: Long): TgChat`
  - `downloadFile(fileId: String, dest: File, maxBytes: Long = 20L * 1024 * 1024): File`
- Produces: `class TelegramException(val code: Int, val description: String, val retryAfterSec: Int?) : IOException(description)`. A message is "inaccessible" when `date == 0L`.
- Produces: `object TgText`:
  - `escape(s: String): String`
  - `trim(s: String, max: Int): String` (cuts on a code-point boundary and appends `…`; the result's length is at most `max`)
  - `split(html: String, max: Int = 4096): List<String>` (splits only at `\n\n`, then `\n`, then spaces, never inside a tag or entity)
  - `sanitizeHtml(s: String): String`: keeps only `b, strong, i, em, u, s, code, pre, blockquote`, plus `a href="http(s)…"`. Escapes every other `<`, `>` and `&` that isn't a valid entity, and closes unclosed allowed tags.

- [ ] **Step 1: Write the failing tests.**

```kotlin
@Test fun escapeHtml() = assertEquals("a &lt;b&gt; &amp; c", TgText.escape("a <b> & c"))
@Test fun trimNeverSplitsEmoji() { val s = "x".repeat(1022) + "😀😀"; val t = TgText.trim(s, 1024)
    assertTrue(t.length <= 1024); assertFalse(Character.isHighSurrogate(t[t.length - 2]) && t.last() == '…') }
@Test fun splitRespectsLimitAndTags() { val chunks = TgText.split(("<b>para</b> " + "w ".repeat(50) + "\n\n").repeat(200), 4096)
    assertTrue(chunks.all { it.length <= 4096 }); assertTrue(chunks.all { it.count { c -> c == '<' } % 2 == 0 }) }
@Test fun sanitizeKeepsAllowedEscapesRest() = assertEquals(
    "<b>Hook</b> 1 &lt; 2 &amp; &lt;script&gt;x&lt;/script&gt;", TgText.sanitizeHtml("<b>Hook</b> 1 < 2 & <script>x</script>"))
@Test fun sanitizeClosesUnclosed() = assertEquals("<b>bold</b>", TgText.sanitizeHtml("<b>bold"))
```

`TelegramApiTest` (MockWebServer, `baseUrl = server.url("/")`):
- `sendVideo` posts multipart to `/bot<token>/sendVideo` with fields `chat_id`, `caption`, `supports_streaming=true`, `reply_parameters={"message_id":5}`, and `reply_markup` JSON `{"inline_keyboard":[[{"text":"🔍 Analyze","callback_data":"an:s1"}]]}`. It parses `result.message_id`.
- An `{"ok":false,"error_code":429,"description":"Too Many Requests","parameters":{"retry_after":7}}` response throws `TelegramException(code=429, retryAfterSec=7)`, and `exception.message` does not contain the token.
- `getUpdates` sends `offset`, `timeout` and `allowed_updates` as a JSON array, and parses a `callback_query` whose `message.date == 0` without failing.
- `downloadFile` calls `getFile`, then `GET /file/bot<token>/<file_path>`, writes the bytes to `dest`, and throws when `file_size > maxBytes`.

- [ ] **Step 2: Run** `--tests "com.qualityhoarder.telegram.*"`. Expected: the tests fail.
- [ ] **Step 3: Implement.**
  - Requests are `multipart/form-data` (for files) or form-encoded.
  - Responses decode `{"ok":…,"result":…}`.
  - Long polls use a separate `OkHttpClient` with a 70 s read timeout.
- [ ] **Step 4: Run.** Expected: the tests pass.
- [ ] **Step 5: Commit** with the message "Add Telegram Bot API client and text helpers".

### Task 4: Secrets, settings, Instagram session

**Files:**
- Create: `core/SecretStore.kt`, `core/AppSettings.kt`, `core/InstagramSession.kt`
- Test: `core/InstagramSessionTest.kt`

**Interfaces:**
- Produces:
  - `enum class SecretKey { BOT_TOKEN, OPENAI_KEY, INSTAGRAM_COOKIES }`
  - `interface SecretStore { fun get(key: SecretKey): String?; fun put(key: SecretKey, value: String?) }`
  - `class KeystoreSecretStore(context: Context) : SecretStore`: an AES-256-GCM key `qh_secrets` in AndroidKeyStore. The IV and ciphertext are stored Base64-encoded in the private SharedPreferences `qh_secrets`.
- Produces: `class AppSettings(context: Context)` (DataStore `qh_settings`):
  - Flows and suspend setters for: `channelId: Long?`, `channelTitle: String?`, `ownerUserId: Long?`, `botUsername: String?`, `updateOffset: Long?`, `commentLimit: Int` (default 50), `totalCostMicros: Long` (default 0), `backupMessageId: Long?`, `lastBackupAt: Long?`, `ytDlpUpdatedAt: Long?`
  - `suspend fun snapshot(): SettingsSnapshot`, a data class with all of the above
- Produces: `data class InstagramSession(val cookies: Map<String, String>)` with:
  - `isLoggedIn` (`sessionid` present)
  - `csrfToken` (`csrftoken`)
  - `userId` (`ds_user_id`)
  - `cookieHeader(): String`
  - `toNetscape(): String`
  - `toJson(): String`
  - `companion fun fromCookieString(raw: String): InstagramSession` (the `CookieManager` format `a=b; c=d`)
  - `companion fun fromJson(s: String): InstagramSession`

- [ ] **Step 1: Write the failing tests.**

```kotlin
@Test fun parsesCookieManagerString() { val s = InstagramSession.fromCookieString("csrftoken=abc; sessionid=s%3A1; ds_user_id=42")
    assertTrue(s.isLoggedIn); assertEquals("abc", s.csrfToken); assertEquals("42", s.userId) }
@Test fun netscapeFormat() { val lines = InstagramSession(mapOf("sessionid" to "v")).toNetscape().lines()
    assertEquals("# Netscape HTTP Cookie File", lines[0])
    assertTrue(lines.any { it.split('\t') == listOf(".instagram.com","TRUE","/","TRUE","0","sessionid","v") }) }
@Test fun jsonRoundTrip() { val s = InstagramSession(mapOf("a" to "1")); assertEquals(s, InstagramSession.fromJson(s.toJson())) }
```

- [ ] **Step 2: Run** `--tests "com.qualityhoarder.core.*"`. Expected: the tests fail.
- [ ] **Step 3: Implement.** `KeystoreSecretStore` and `AppSettings` aren't unit-tested (they need a device). They're covered by the device checklist in Task 15.
- [ ] **Step 4: Run.** Expected: the tests pass.
- [ ] **Step 5: Commit** with the message "Add encrypted secrets, settings and Instagram session".

### Task 5: Data layer, JSON document, caption

**Files:**
- Create: `data/SaveRecord.kt`, `data/BotMessageLink.kt`, `data/AppDatabase.kt`, `data/SaveRepository.kt`, `save/SaveDocument.kt`, `save/CaptionFormatter.kt`
- Test: `save/SaveDocumentTest.kt`, `save/CaptionFormatterTest.kt`, `data/FakeSaveRepository.kt` (a test helper, also used in Tasks 8, 10, 11 and 13)

**Interfaces:**
- Produces: `@Serializable @Entity(tableName = "saves") data class SaveRecord`. All fields after `savedAt` are nullable, defaulting to null, unless a default is shown:
  - `@PrimaryKey id: String`
  - `url: String`, `platform: String` (`"instagram"` or the host), `shortcode: String?`, `note: String?`, `savedAt: Long`
  - `status: SaveStatus = QUEUED`, `error: String?`, `attempts: Int = 0`
  - `uploader`, `caption`, `postedAt: Long?`, `durationSec: Int?`, `likeCount: Long?`, `viewCount: Long?`
  - `commentsJson: String?` (a serialized `List<CommentDoc>`), `commentsStatus: String?`
  - `width`, `height`, `sizeBytes`
  - `localVideoPath`, `thumbnailPath`, `tooBigToFetchBack: Boolean = false`, `noVideo: Boolean = false`
  - `jsonMessageId: Long?`, `jsonFileId`, `videoMessageId: Long?`, `videoFileId`
  - `openAiFileId`, `openAiFileUsedAt: Long?`
- Produces:
  - `enum class SaveStatus { QUEUED, DOWNLOADING, COLLECTING, UPLOADING, IN_CHANNEL, FAILED }`
  - `@Serializable @Entity(tableName = "bot_messages") data class BotMessageLink(@PrimaryKey messageId: Long, saveId: String?, kind: LinkKind, openAiResponseId: String? = null, createdAt: Long, answered: Boolean = false)`
  - `enum class LinkKind { JSON, VIDEO, PROMPT, ANALYSIS, BACKUP, OTHER }`
- Produces: `interface SaveRepository`:
  - `suspend fun create(url: String, platform: String, shortcode: String?, note: String?, now: Long): SaveRecord` (id = a random UUID string)
  - `suspend fun get(id: String): SaveRecord?`
  - `suspend fun findByUrl(url: String): SaveRecord?`
  - `suspend fun update(record: SaveRecord)`
  - `fun observeAll(): Flow<List<SaveRecord>>` (newest first)
  - `suspend fun all(): List<SaveRecord>`
  - `suspend fun putLink(link: BotMessageLink)`
  - `suspend fun link(messageId: Long): BotMessageLink?`
  - `suspend fun allLinks(): List<BotMessageLink>`
  - `suspend fun pendingPrompt(saveId: String, since: Long): BotMessageLink?` (kind PROMPT, `answered == false`, `createdAt >= since`)
  - `suspend fun replaceAll(saves: List<SaveRecord>, links: List<BotMessageLink>)`
- Produces: `RoomSaveRepository(db: AppDatabase)`, and `AppDatabase.get(context)` (a singleton named `qh.db`, version 1).
- Produces:
  - `@Serializable data class CommentDoc(username: String?, text: String, @SerialName("like_count") likeCount: Long?, @SerialName("posted_at") postedAt: String?)`
  - `@Serializable data class SaveDocument(...)`, matching spec §7.6 exactly, including `kind`
  - `fun SaveRecord.toDocument(zone: ZoneId = ZoneId.systemDefault()): SaveDocument`
  - `object SaveDocumentJson { fun encode(doc: SaveDocument): String; fun decode(s: String): SaveDocument }` (pretty-printed, `explicitNulls = true`)
- Produces: `object CaptionFormatter { fun build(note: String?, uploader: String?, caption: String?, url: String, max: Int = 1024): String }`

- [ ] **Step 1: Write the failing tests.**

```kotlin
@Test fun documentHasSpecKeys() { val json = SaveDocumentJson.encode(record(note = null).toDocument(ZoneOffset.UTC))
    listOf("\"schema\": \"qualityhoarder.save/v1\"", "\"kind\": \"video\"", "\"my_note\": null",
           "\"comments_status\"", "\"source\"", "\"shortcode\"", "\"duration_sec\"").forEach { assertTrue(it, json.contains(it)) } }
@Test fun documentRoundTrips() { val d = record().toDocument(ZoneOffset.UTC); assertEquals(d, SaveDocumentJson.decode(SaveDocumentJson.encode(d))) }
@Test fun captionOmitsEmptyLines() = assertEquals("👤 @someone\n🔗 https://x/y",
    CaptionFormatter.build(note = null, uploader = "someone", caption = "", url = "https://x/y"))
@Test fun captionTrimsReelCaptionFirst() { val c = CaptionFormatter.build("my note", "u", "z".repeat(5000), "https://x/y")
    assertTrue(c.length <= 1024); assertTrue(c.startsWith("💡 my note\n👤 @u\n📝 ")); assertTrue(c.endsWith("🔗 https://x/y")) }
```

(`record()` is a test factory in `SaveDocumentTest` that fills every field.)

- [ ] **Step 2: Run** `--tests "com.qualityhoarder.save.*"`. Expected: the tests fail.
- [ ] **Step 3: Implement.**
  - The caption's line order is 💡 note, 👤 @uploader, 📝 caption, 🔗 url.
  - Only the 📝 line is trimmed (with `TgText.trim`). The other lines are kept whole.
  - `FakeSaveRepository` is an in-memory implementation that uses a `MutableStateFlow`.
- [ ] **Step 4: Run.** Expected: the tests pass, and `assembleDebug` passes (KSP generates the DAO).
- [ ] **Step 5: Commit** with the message "Add save storage, JSON document and caption formatter".

### Task 6: Media probe, format choice, download

**Files:**
- Create: `media/MediaInfo.kt`, `media/YtDlpInfoParser.kt`, `media/FormatSelector.kt`, `media/MediaFetcher.kt`
- Test: `media/YtDlpInfoParserTest.kt`, `media/FormatSelectorTest.kt`
- Fixtures: `fixtures/ytdlp_instagram_reel.json` and `fixtures/ytdlp_youtube_short.json` (trimmed, realistic `--dump-single-json` output with `formats`, `comments`, `timestamp`, `like_count`), and `fixtures/ytdlp_image_post.json` (no video formats)

**Interfaces:**
- Produces:
  - `data class MediaFormat(id: String, ext: String?, hasVideo: Boolean, hasAudio: Boolean, height: Int?, estBytes: Long?)`
  - `data class MediaInfo(description: String?, uploader: String?, timestampSec: Long?, durationSec: Int?, likeCount: Long?, viewCount: Long?, width: Int?, height: Int?, isVideo: Boolean, formats: List<MediaFormat>, comments: List<CommentDoc>)`
- Produces: `object YtDlpInfoParser { fun parse(json: String, commentLimit: Int = 50): MediaInfo }`
  - `estBytes` = `filesize ?: filesize_approx ?: (tbr kbit/s × duration / 8 × 1000)`.
  - `hasVideo` = `vcodec != "none"`, and `hasAudio` = `acodec != "none"`.
  - `isVideo` = at least one format with video.
  - Comments keep only those with `parent == "root"` (or no `parent`), take the first `commentLimit`, map `author` → `username` and `timestamp` → ISO-8601 UTC, and drop `author_is_uploader` duplicates.
- Produces:
  - `sealed interface FormatChoice { data class Pick(val spec: String, val estBytes: Long, val tooBigToFetchBack: Boolean) : FormatChoice; data object None : FormatChoice }`
  - `object FormatSelector { fun choose(formats: List<MediaFormat>, under20: Long = 20L shl 20, under50: Long = 50L shl 20): FormatChoice }`
- Produces: `interface MediaFetcher`:
  - `suspend fun probe(url: String, cookiesFile: File?, wantComments: Boolean): MediaInfo`
  - `suspend fun download(url: String, spec: String, cookiesFile: File?, outDir: File): File`
- Produces: `class YtDlpMediaFetcher(context: Context) : MediaFetcher`.

- [ ] **Step 1: Write the failing tests.**

```kotlin
@Test fun parsesReel() { val i = YtDlpInfoParser.parse(fixture("ytdlp_instagram_reel.json"))
    assertTrue(i.isVideo); assertNotNull(i.uploader); assertTrue(i.formats.isNotEmpty()) }
@Test fun imagePostIsNotVideo() = assertFalse(YtDlpInfoParser.parse(fixture("ytdlp_image_post.json")).isVideo)
@Test fun shortsCommentsCappedTopLevel() { val i = YtDlpInfoParser.parse(fixture("ytdlp_youtube_short.json"), commentLimit = 3)
    assertEquals(3, i.comments.size) }
@Test fun picksBestUnder20() { val f = listOf(fmt("a", 1080, 30), fmt("b", 720, 12), fmt("c", 480, 6))
    assertEquals(FormatChoice.Pick("b", 12L shl 20, false), FormatSelector.choose(f)) }
@Test fun combinesVideoOnlyAndAudioOnly() { val f = listOf(vOnly("v1", 720, 14), aOnly("a1", 3), fmt("p", 360, 4))
    assertEquals("v1+a1", (FormatSelector.choose(f) as FormatChoice.Pick).spec) }
@Test fun fallsBackUnder50() { val c = FormatSelector.choose(listOf(fmt("big", 1080, 35)))
    assertEquals(FormatChoice.Pick("big", 35L shl 20, true), c) }
@Test fun noneWhenAllTooBig() = assertEquals(FormatChoice.None, FormatSelector.choose(listOf(fmt("huge", 1080, 80))))
@Test fun unknownSizeIsLastResort() { val c = FormatSelector.choose(listOf(fmt("unk", 1080, null), fmt("s", 360, 5)))
    assertEquals("s", (c as FormatChoice.Pick).spec) }
```

(`fmt(id, height, mb)` builds a muxed MP4 format; `vOnly` and `aOnly` build single-stream formats. A null size means unknown.)

- [ ] **Step 2: Run** `--tests "com.qualityhoarder.media.*"`. Expected: the tests fail.
- [ ] **Step 3: Implement the selector.**
  - Candidates are muxed formats, plus the pair of the best video-only format at each height with the smallest audio-only format. A pair's estimated size is the sum of both.
  - Rank by height descending, then MP4 first, then size ascending.
  - A format with an unknown size can be picked only when no candidate of known size fits. It then gets `tooBigToFetchBack = true`.
- [ ] **Step 4: Implement `YtDlpMediaFetcher`.**
  - **`probe`:** runs `--dump-single-json --no-warnings --no-playlist`. It adds `--cookies <file>` when there is a cookies file. When `wantComments` is set, it adds `--write-comments --extractor-args "youtube:max_comments=50,all,0"`.
  - **`download`:** runs `-f <spec> --merge-output-format mp4 --no-playlist -o <outDir>/video.%(ext)s` and returns the `.mp4` it writes.
  - Run it on `Dispatchers.IO`. A process failure throws `IOException` with yt-dlp's stderr, with cookie paths removed from the text.
- [ ] **Step 5: Run.** Expected: the tests pass, and `assembleDebug` passes.
- [ ] **Step 6: Commit** with the message "Add yt-dlp probe, download and format selection".

### Task 7: Instagram comments

**Files:**
- Create: `instagram/InstagramComments.kt`
- Test: `instagram/InstagramCommentsTest.kt`
- Fixtures: `fixtures/ig_comments_page1.json` (with `next_min_id`, `has_more_headload_comments` or `has_more_comments: true`, and 30 comments) and `fixtures/ig_comments_page2.json` (25 comments, no `next_min_id`)

**Interfaces:**
- Consumes: `InstagramSession` (Task 4), `CommentDoc` (Task 5)
- Produces:
  - `enum class CommentsStatus { OK, PARTIAL, UNAVAILABLE }`, serialized as `"ok"`, `"partial"` and `"unavailable"` in the JSON
  - `data class CommentsResult(comments: List<CommentDoc>, status: CommentsStatus, reason: String?, sessionExpired: Boolean)`
  - `object InstagramCommentsParser { fun parse(json: String): Pair<List<CommentDoc>, String?> }` (the comments and the next cursor)
- Produces: `class InstagramCommentsClient(client: OkHttpClient, session: InstagramSession, baseUrl: HttpUrl = "https://www.instagram.com".toHttpUrl(), pageDelay: suspend () -> Unit = { delay(1500) })` with `suspend fun fetch(pk: String, limit: Int): CommentsResult`.

- [ ] **Step 1: Write the failing tests** (MockWebServer).
  - `fetchesTwoPagesUpTo50`: queue page 1 and page 2, then call `fetch("123", 50)`. Expected:
    - 50 comments, status `OK`
    - the 2nd request's path contains `min_id=<page1 next_min_id>`
    - both requests have `X-IG-App-ID: 936619743392459`, `X-CSRFToken` equal to the csrftoken, and a `Cookie` header containing `sessionid=`
  - `stopsWhenNoMorePages`: page 2 only, `limit 50`. Expected: 25 comments, `OK`.
  - `partialOnSecondPageError`: page 1, then a 500. Expected: 30 comments, `PARTIAL`.
  - `unavailableOnFirstPageError`: a 500. Expected: 0 comments, `UNAVAILABLE`.
  - `loginRedirectMeansExpired`: a 302 to `/accounts/login/`. Expected: `UNAVAILABLE` and `sessionExpired == true`.
  - `zeroCommentsIsOk`: `{"comments":[],"status":"ok"}`. Expected: an empty list, `OK`.
- [ ] **Step 2: Run** `--tests "com.qualityhoarder.instagram.*"`. Expected: the tests fail.
- [ ] **Step 3: Implement.**
  - The request is `GET /api/v1/media/{pk}/comments/?can_support_threading=true&permalink_enabled=false`, with `&min_id=<cursor>` on later pages.
  - The client is built with redirects disabled.
  - Parse `comments[]` with `user.username`, `text`, `comment_like_count` and `created_at` (epoch seconds → ISO UTC). Ignore child comments.
- [ ] **Step 4: Run.** Expected: the tests pass.
- [ ] **Step 5: Commit** with the message "Add paginated Instagram comments client".

### Task 8: Save pipeline and save job

**Files:**
- Create: `save/ChannelPoster.kt`, `save/SavePipeline.kt`, `save/SaveWorker.kt`, `notify/Notifications.kt`
- Test: `save/SavePipelineTest.kt` (with fakes for `MediaFetcher`, `CommentsSource`, `ChannelPoster` and `Thumbnailer`)

**Interfaces:**
- Consumes: Tasks 2–7.
- Produces:
  - `interface CommentsSource { suspend fun fetch(record: SaveRecord, limit: Int): CommentsResult }`. The Instagram implementation wraps `InstagramCommentsClient` with `LinkParser.shortcodeToPk`. For other platforms, comments come from probe data.
  - `interface Thumbnailer { fun make(video: File, out: File): File? }`. The Android implementation uses `MediaMetadataRetriever.getFrameAtTime(1_000_000)`, scaled to 320 px wide, JPEG at quality 80.
  - `interface ChannelPoster`:
    - `suspend fun postJson(file: File, fileName: String): Posted`
    - `suspend fun postVideo(file: File, caption: String, replyTo: Long, saveId: String, width: Int?, height: Int?, durationSec: Int?): Posted`
    - `suspend fun postTextWithButton(text: String, replyTo: Long, saveId: String): Posted`
  - `data class Posted(messageId: Long, fileId: String?)`
  - `TelegramChannelPoster(api, channelId)` implements it. The button is `InlineButton("🔍 Analyze", "an:$saveId")`.
- Produces:
  - `class SavePipeline(repo: SaveRepository, media: MediaFetcher, comments: CommentsSource, poster: ChannelPoster, thumbs: Thumbnailer, workDir: (String) -> File, cookiesFile: () -> File?, commentLimit: Int, clock: () -> Long, onSaved: suspend () -> Unit)`
  - `suspend fun run(saveId: String): PipelineResult`
  - `var lastSessionExpired: Boolean` (set when the Instagram comments or the download reported an expired session)
  - `sealed interface PipelineResult { data object Done; data class Retry(val reason: String); data class Failed(val userMessage: String, val sessionExpired: Boolean = false) }`
- Produces:
  - `class SaveWorker : CoroutineWorker`. Its input data key is `"saveId"`, and its unique work name is `"save-<saveId>"`.
  - `object SaveScheduler { fun enqueue(context: Context, saveId: String) }`: expedited work, needs a connected network, `ExistingWorkPolicy.KEEP`.
- Produces: `object Notifications`. Channels: `saves` (default), `listener` (min), `alerts` (high). It has `progress(…)`, `saved(…)` (text `Saved to your channel`), `failed(…)` (with a Retry action that calls `SaveScheduler.enqueue`) and `listener(…)` (text `Listening for Telegram`).

- [ ] **Step 1: Write the failing tests.**

```kotlin
@Test fun happyPathPostsJsonThenVideoThenDeletes() = runTest {
    val r = pipeline.run(id)
    assertEquals(PipelineResult.Done, r)
    assertEquals(listOf("json", "video"), poster.calls.map { it.kind })
    assertEquals(poster.jsonMessageId, poster.calls[1].replyTo)
    val rec = repo.get(id)!!; assertEquals(SaveStatus.IN_CHANNEL, rec.status); assertNull(rec.localVideoPath)
    assertFalse(workDir(id).resolve("video.mp4").exists()); assertNotNull(rec.thumbnailPath) }
@Test fun resumeAfterVideoUploadFailureDoesNotRepostJson() = runTest {
    poster.failVideoOnce = IOException("net"); assertTrue(pipeline.run(id) is PipelineResult.Retry)
    assertTrue(workDir(id).resolve("video.mp4").exists())       // not deleted before the video post exists
    assertEquals(PipelineResult.Done, pipeline.run(id)); assertEquals(1, poster.calls.count { it.kind == "json" }) }
@Test fun notAVideoFails() = runTest { media.info = info(isVideo = false)
    assertEquals(PipelineResult.Failed("Not a video, not saved"), pipeline.run(id)); assertTrue(poster.calls.isEmpty()) }
@Test fun tooBigPostsTextWithButton() = runTest { media.info = info(formats = listOf(fmt("huge", 1080, 80)))
    pipeline.run(id); assertEquals(listOf("json", "text"), poster.calls.map { it.kind }); assertTrue(repo.get(id)!!.noVideo) }
@Test fun commentsFailureStillSaves() = runTest { comments.result = CommentsResult(emptyList(), CommentsStatus.UNAVAILABLE, "500", false)
    assertEquals(PipelineResult.Done, pipeline.run(id)); assertEquals("unavailable", repo.get(id)!!.commentsStatus) }
@Test fun expiredInstagramSessionIsReported() = runTest { comments.result = CommentsResult(emptyList(), CommentsStatus.UNAVAILABLE, "login", true)
    pipeline.run(id); assertTrue(pipeline.lastSessionExpired) }
@Test fun telegram400FailsWithoutRetry() = runTest { poster.failJson = TelegramException(400, "Bad Request: chat not found", null)
    assertTrue(pipeline.run(id) is PipelineResult.Failed) }
```

- [ ] **Step 2: Run** `--tests "com.qualityhoarder.save.SavePipelineTest"`. Expected: the tests fail.
- [ ] **Step 3: Implement `run`.** Each step is skipped when its result is already stored on the record. After each step, the record is updated and the status set: DOWNLOADING, then COLLECTING, then UPLOADING, then IN_CHANNEL.
  1. Probe. Instagram links get the cookies file and no comments. Other links get `wantComments = true`. If the result isn't a video, fail with `Not a video, not saved`.
  2. Choose the format, then download into `workDir(id)`, then make the thumbnail.
  3. Fetch the comments.
  4. Write `reel_<shortcode or id>.json` with `SaveDocumentJson`, call `postJson`, and store the message id and file id. Add a `BotMessageLink(JSON)`.
  5. Call `postVideo`, or `postTextWithButton` (text = the caption plus a line `⚠️ Video too large to upload; not kept.`), replying to the JSON post. Add a `BotMessageLink(VIDEO)`.
  6. Delete `workDir(id)`, except the thumbnail, which lives in `filesDir/thumbs`. Clear `localVideoPath` and call `onSaved()`, which schedules the backup in Task 10.

  Errors map to results like this:

  | Error | Result |
  |---|---|
  | `IOException`, or `TelegramException` with code 429 or ≥500 | `Retry` |
  | `TelegramException` 4xx (other than 429) | `Failed` with Telegram's description |
  | yt-dlp error containing `login` or `Restricted` | `Failed("Instagram login needed…", sessionExpired = true)` |
  | Any other yt-dlp error | `Retry`, until `attempts ≥ 5`, then `Failed` |
- [ ] **Step 4: Implement `SaveWorker`.**
  - Call `setForeground` with the progress notification, using type dataSync on API 34+.
  - Build the real dependencies from `AppSettings`, `KeystoreSecretStore` and `AppDatabase`.
  - Write the Netscape cookies file into `noBackupFilesDir` and delete it at the end.
  - Map `Retry` → `Result.retry()`, `Failed` → the failed notification and `Result.success()`, and `Done` → the saved notification.
  - When `lastSessionExpired` is set, also post an `alerts` notification: `Instagram login expired. Open QualityHoarder to log in again.`
- [ ] **Step 5: Run.** Expected: the tests pass, and `assembleDebug` passes.
- [ ] **Step 6: Commit** with the message "Add resumable save pipeline and save worker".

### Task 9: Share sheet

**Files:**
- Create: `share/ShareIntake.kt`, `share/ShareActivity.kt`
- Modify: `AndroidManifest.xml` (the share activity with `ACTION_SEND` and `text/plain`, a translucent theme, and `excludeFromRecents`)
- Test: `share/ShareIntakeTest.kt`

**Interfaces:**
- Consumes: `LinkParser`, `LinkResolver`, `SaveRepository`, `SaveScheduler`
- Produces:
  - `sealed interface Intake { data object NoUrl; data class AlreadySaved(val record: SaveRecord); data class Ready(val link: SourceLink) }`
  - `class ShareIntake(resolver: LinkResolver, repo: SaveRepository)`:
    - `suspend fun inspect(sharedText: String?): Intake`
    - `suspend fun save(link: SourceLink, note: String?, now: Long): SaveRecord` (creates the record; the caller enqueues the job)

- [ ] **Step 1: Write the failing tests.**

```kotlin
@Test fun noUrl() = runTest { assertEquals(Intake.NoUrl, intake.inspect("hello")) }
@Test fun alreadySavedDetected() = runTest { repo.create("https://www.instagram.com/reel/ABC/", "instagram", "ABC", null, 1)
    assertTrue(intake.inspect("https://instagram.com/reel/ABC/?igsh=1") is Intake.AlreadySaved) }
@Test fun doubleShareCreatesOneRecord() = runTest { val l = (intake.inspect(url) as Intake.Ready).link
    intake.save(l, null, 1); assertTrue(intake.inspect(url) is Intake.AlreadySaved); assertEquals(1, repo.all().size) }
```

- [ ] **Step 2: Run** `--tests "com.qualityhoarder.share.*"`. Expected: the tests fail.
- [ ] **Step 3: Implement.**
  - **Layout:** `ShareActivity` shows a Compose `ModalBottomSheet` laid out like spec §7.2, with the field label `What caught your eye? (optional)` and the buttons **Skip**, **Save** and **✕**.
  - **Buttons:**
    - **Save** and **Skip** call `save`, then `SaveScheduler.enqueue`, then `finish()`.
    - **✕** finishes without saving.
    - The back button acts like **Skip**.
  - **Already saved:** shows `Saved on <d MMM>` with **Save again**, which creates a new record.
  - **No URL:** shows a toast, `No link found to save`, and finishes.
- [ ] **Step 4: Run.** Expected: the tests pass, and `assembleDebug` passes.
- [ ] **Step 5: Commit** with the message "Add share sheet intake".

### Task 10: Pinned backup

**Files:**
- Create: `backup/BackupCodec.kt`, `backup/BackupManager.kt`, `backup/BackupWorker.kt`
- Test: `backup/BackupCodecTest.kt`, `backup/BackupManagerTest.kt` (with a fake `BackupTransport`)

**Interfaces:**
- Produces:
  - `@Serializable data class BackupSnapshot(version: Int = 1, createdAt: Long, saves: List<SaveRecord>, links: List<BotMessageLink>)`
  - `object BackupCodec { fun encode(s: BackupSnapshot): String; fun decode(json: String): BackupSnapshot }`
  - `interface BackupTransport`:
    - `suspend fun send(file: File): Long`
    - `suspend fun replace(messageId: Long, file: File)`
    - `suspend fun pin(messageId: Long)`
    - `suspend fun pinnedDocumentFileId(): String?`
    - `suspend fun download(fileId: String, dest: File)`
  - The Telegram implementation of `BackupTransport` uses `sendDocument(silent = true)`, `editMessageDocument`, `pinChatMessage` and `getChat().pinnedMessage?.document`, and accepts only the file name `qualityhoarder-backup.json`.
  - `class BackupManager(repo: SaveRepository, transport: BackupTransport, settings: BackupState, tmpDir: File, clock: () -> Long)`:
    - `suspend fun publish()`
    - `suspend fun restore(): Int?` (the number of saves restored, or null when there's no backup)
    - `interface BackupState { suspend fun messageId(): Long?; suspend fun setMessageId(id: Long) }`
  - `object BackupScheduler { fun schedule(context: Context) }`: unique work `backup`, `ExistingWorkPolicy.KEEP`, a 60 s initial delay, network required.

- [ ] **Step 1: Write the failing tests.**

```kotlin
@Test fun roundTrip() { val s = BackupSnapshot(createdAt = 1, saves = listOf(rec()), links = listOf(link()))
    assertEquals(s, BackupCodec.decode(BackupCodec.encode(s))) }
@Test fun firstPublishSendsAndPins() = runTest { mgr.publish(); assertEquals(1, transport.sent); assertEquals(transport.lastSentId, transport.pinned) }
@Test fun laterPublishReplacesSameMessage() = runTest { mgr.publish(); mgr.publish(); assertEquals(1, transport.sent); assertEquals(1, transport.replaced) }
@Test fun restoreLoadsSavesAndLinks() = runTest { transport.pinnedFile = BackupCodec.encode(snapshotWith(3))
    assertEquals(3, mgr.restore()); assertEquals(3, repo.all().size) }
@Test fun restoreNullWhenNothingPinned() = runTest { assertNull(mgr.restore()) }
```

- [ ] **Step 2: Run** `--tests "com.qualityhoarder.backup.*"`. Expected: the tests fail.
- [ ] **Step 3: Implement.**
  - **`publish`:** builds the file from `repo.all()` and `repo.allLinks()`. If there's a stored message id, it replaces that message. Otherwise it sends the file, pins it, and stores the id.
  - **If the replace fails** because the message is missing (400 `message to edit not found`), it sends and pins a new one.
  - **Wiring:** `SavePipeline.onSaved` and every link-writing action in Task 13 call `BackupScheduler.schedule`.
- [ ] **Step 4: Run.** Expected: the tests pass.
- [ ] **Step 5: Commit** with the message "Add pinned channel backup and restore".

### Task 11: Update router

**Files:**
- Create: `bot/UpdateRouter.kt`
- Test: `bot/UpdateRouterTest.kt`

**Interfaces:**
- Consumes: Telegram models (Task 3), `BotMessageLink` and `LinkKind` (Task 5)
- Produces: `data class RouterContext(channelId: Long?, ownerUserId: Long?, linkOf: (Long) -> BotMessageLink?)`
- Produces: `sealed interface BotAction`:
  - `data class ChannelLinked(val chatId: Long, val title: String?, val ownerUserId: Long)`
  - `data class AnalyzeTapped(val callbackId: String, val saveId: String, val tapped: TgMessage?)`
  - `data class IdeaChosen(val callbackId: String, val saveId: String, val useNote: Boolean, val promptMessageId: Long)`
  - `data class IdeaReplied(val saveId: String, val promptMessageId: Long, val replyMessageId: Long, val idea: String)`
  - `data class RefineReplied(val saveId: String?, val analysisMessageId: Long, val replyMessageId: Long, val instruction: String, val previousResponseId: String?, val repliedText: String)`
  - `data class LostTrack(val replyMessageId: Long)`
  - `data class IgnoredCallback(val callbackId: String)`
  - `data class Ignore(val reason: String)`
- Produces: `object UpdateRouter { fun route(u: TgUpdate, ctx: RouterContext): BotAction }`

- [ ] **Step 1: Write the failing tests.** One test per rule:
  1. `my_chat_member`, channel, `new_chat_member.status == "administrator"`, and `ctx.channelId == null` → `ChannelLinked(chat.id, chat.title, from.id)`. With the same update and a different existing channel → `Ignore`.
  2. A `callback_query` with data `an:s1` from the owner, on a message in the channel → `AnalyzeTapped("cb", "s1", msg)`. With `message.date == 0` → still `AnalyzeTapped`, with `tapped` set to that inaccessible message.
  3. A `callback_query` from a non-owner → `IgnoredCallback("cb")`. A `callback_query` whose message is in another chat → `IgnoredCallback`.
  4. `idea:s1:note` → `IdeaChosen(…, useNote = true, promptMessageId = message.message_id)`. `idea:s1:none` → `useNote = false`.
  5. A `channel_post` replying to a PROMPT link → `IdeaReplied`. Replying to an ANALYSIS link → `RefineReplied` with the link's `openAiResponseId` and `repliedText = reply_to.text`.
  6. A `channel_post` with no `reply_to_message` → `Ignore("owner note")`. Replying to a JSON or VIDEO link → `Ignore`. A post whose own `message_id` has a link (the bot's own post) → `Ignore("own post")`.
  7. A `channel_post` replying to an unknown message whose text starts with `💭` → `LostTrack`. One whose text starts with `🔍` or `✏️` → `RefineReplied(saveId = null, previousResponseId = null, …)`.
  8. A `channel_post` from another chat → `Ignore`. Callback data that is malformed or too long → `IgnoredCallback`.
- [ ] **Step 2: Run** `--tests "com.qualityhoarder.bot.UpdateRouterTest"`. Expected: the tests fail.
- [ ] **Step 3: Implement `route`** as a `when` over the update kinds, following the rules above.
- [ ] **Step 4: Run.** Expected: the tests pass.
- [ ] **Step 5: Commit** with the message "Add Telegram update router".

### Task 12: Listener service, setup and screens

**Files:**
- Create:
  - `bot/ListenerService.kt`, `bot/ListenerWatchdogWorker.kt`, `bot/BootReceiver.kt`
  - `ui/setup/SetupScreen.kt`, `ui/setup/SetupViewModel.kt`, `ui/setup/InstagramLoginActivity.kt`, `ui/setup/OemBackgroundSettings.kt`
  - `ui/home/HomeScreen.kt`, `ui/home/HomeViewModel.kt`, `ui/settings/SettingsScreen.kt`
- Modify: `ui/MainActivity.kt`, `QualityHoarderApp.kt`, `AndroidManifest.xml`
  - the service with `foregroundServiceType="specialUse"` and a `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="Long-polls the owner's Telegram bot to answer Analyze taps"/>`
  - the boot receiver
  - the login activity
- Test: `ui/setup/OemBackgroundSettingsTest.kt`

**Interfaces:**
- Consumes: `TelegramApi`, `UpdateRouter`, `AppSettings`, `SecretStore`, `BackupManager.restore`, and `BotController` (Task 13). Until Task 13 lands, `ListenerService` uses an `ActionHandler` interface with a no-op implementation.
- Produces:
  - `interface ActionHandler { suspend fun handle(action: BotAction) }`
  - `object ListenerControl { fun start(context: Context); val running: StateFlow<Boolean> }`
- Produces:
  - `data class SettingsScreenTarget(val pkg: String, val cls: String)`
  - `object OemBackgroundSettings { fun needsHelp(manufacturer: String): Boolean; fun targets(manufacturer: String): List<SettingsScreenTarget> }`

- [ ] **Step 1: Write the failing tests.**

```kotlin
@Test fun xiaomiNeedsAutostart() { assertTrue(OemBackgroundSettings.needsHelp("Xiaomi"))
    assertEquals(SettingsScreenTarget("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                 OemBackgroundSettings.targets("xiaomi").first()) }
@Test fun pixelNeedsNothing() = assertFalse(OemBackgroundSettings.needsHelp("Google"))
@Test fun coversMajorMakers() = listOf("OPPO","realme","vivo","OnePlus","HUAWEI","samsung","Redmi","POCO")
    .forEach { assertTrue(it, OemBackgroundSettings.needsHelp(it)) }
```

Targets, matched by lowercase maker:

| Maker | Target |
|---|---|
| xiaomi, redmi, poco | `com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity` |
| oppo, realme | `com.coloros.safecenter/com.coloros.safecenter.permission.startup.StartupAppListActivity`, then `com.coloros.safecenter/.startupapp.StartupAppListActivity` |
| vivo | `com.vivo.permissionmanager/.activity.BgStartUpManagerActivity` |
| oneplus | `com.oneplus.security/.chainlaunch.view.ChainLaunchAppListActivity` |
| huawei, honor | `com.huawei.systemmanager/.startupmgr.ui.StartupNormalAppListActivity` |
| samsung | `com.samsung.android.lool/com.samsung.android.sm.battery.ui.BatteryActivity` |

- [ ] **Step 2: Run** `--tests "com.qualityhoarder.ui.setup.*"`. Expected: the tests fail.
- [ ] **Step 3: Implement `ListenerService`.**
  - It runs `startForeground` with the `listener` notification, typed `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` on API 34+.
  - Its loop is `getUpdates(offset, 50, ["channel_post","callback_query","my_chat_member"])`. For each update, it routes the update, calls `handler.handle`, then persists `offset = update_id + 1`.
  - For an `IgnoredCallback`, it calls `answerCallbackQuery` with no text.
  - On `IOException`, it backs off for 2, 4, 8 … up to 60 s. On a 409 Conflict, it waits 30 s.
  - It is `START_STICKY`.
  - `ListenerWatchdogWorker` is periodic (15 min) and calls `ListenerControl.start` when the listener isn't running. `BootReceiver` does the same.
- [ ] **Step 4: Implement setup (spec §7.1), driven by `SetupViewModel`.**
  1. **Token:** validated with `getMe`, then stored in `SecretStore` along with `botUsername`.
  2. **Channel:** shows the instructions and an "Open @bot" button (`https://t.me/<username>`). The ViewModel polls `getUpdates` for `my_chat_member` until it routes to `ChannelLinked`, then stores the channel, the title and the owner. It then calls `BackupManager.restore()`, offering restore when a backup exists.
  3. **Instagram:** `InstagramLoginActivity` is a WebView on `https://www.instagram.com/accounts/login/` with JavaScript and cookies enabled.
     - It checks `CookieManager.getCookie("https://www.instagram.com")` on each page finish. Once `isLoggedIn`, it stores `toJson()` and finishes.
     - The username comes from `GET /api/v1/users/{ds_user_id}/info/` with the session headers. That call is best effort; on failure the screen shows "Logged in".
  4. **OpenAI key:** validated with `GET https://api.openai.com/v1/models` and `Authorization: Bearer`.
  5. **Permissions:**
     - `POST_NOTIFICATIONS` on API 33+.
     - `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`.
     - If `needsHelp(Build.MANUFACTURER)`, a screen explaining the setting and a button that tries each target, falling back to `ACTION_APPLICATION_DETAILS_SETTINGS`.
     - Then `ListenerControl.start`.
- [ ] **Step 5: Implement Home and Settings (spec §7.7).**
  - **Home:** a listener status row with Start, and a saves list (thumbnail, @uploader, date, status). Tapping a FAILED item re-enqueues it. Long-pressing a FAILED item offers **Discard**, which deletes its work folder and the record.
  - **Settings:** redo each step, update the downloader, the comment limit (10–200), and the total cost (shown as `totalCostMicros / 1e6`, formatted `$%.2f`).
  - `MainActivity` shows Setup until all five steps are done, and Home after that.
- [ ] **Step 6: Run.** Expected: the tests pass, and `assembleDebug` passes.
- [ ] **Step 7: Commit** with the message "Add listener service, setup flow, home and settings".

### Task 13: Analysis with GPT-6.3 Astra

**Files:**
- Create:
  - `analysis/AnalysisPrompt.kt`, `analysis/Cost.kt`, `analysis/VideoAnalyzer.kt`, `analysis/OpenAiVideoAnalyzer.kt`
  - `analysis/VideoSource.kt`, `analysis/AnalysisService.kt`, `analysis/OpenAiFileJanitorWorker.kt`
  - `bot/BotController.kt`
- Modify: `bot/ListenerService.kt` (use `BotController` as the `ActionHandler`), `core/AppSettings.kt` (implement `CostLedger`), and `app/build.gradle.kts` (add openai-java)
- Test: `analysis/AnalysisPromptTest.kt`, `analysis/CostTest.kt`, `bot/BotControllerTest.kt`

**Interfaces:**
- Consumes: Tasks 3, 5, 6, 10 and 11.
- Produces:
  - `data class Usage(val inputTokens: Long, val cachedInputTokens: Long, val outputTokens: Long)`
  - `data class AnalysisResult(val text: String, val responseId: String, val usage: Usage)`
  - `object Cost { fun micros(u: Usage): Long }`
- Produces: `interface VideoAnalyzer`:
  - `suspend fun upload(file: File): String`
  - `suspend fun analyze(fileId: String?, prompt: String): AnalysisResult`
  - `suspend fun refine(previousResponseId: String, instruction: String): AnalysisResult`
  - `suspend fun refineFromText(previousText: String, instruction: String): AnalysisResult`
  - `suspend fun deleteFile(fileId: String)`
- Produces:
  - `object AnalysisPrompt { fun build(doc: SaveDocument, idea: String?): String; const val REFINE_PREFIX: String }`
  - `class VideoSource(telegram: TelegramApi, media: MediaFetcher, cookiesFile: () -> File?, tmpDir: File) { suspend fun obtain(record: SaveRecord): File? }`
  - `interface AnalysisRunner { suspend fun analyze(saveId: String, idea: String?): AnalysisResult; suspend fun refine(previousResponseId: String?, repliedText: String, instruction: String): AnalysisResult }`
  - `class AnalysisService(repo: SaveRepository, analyzer: VideoAnalyzer, source: VideoSource, clock: () -> Long) : AnalysisRunner`
  - `interface CostLedger { suspend fun add(micros: Long) }`. `AppSettings` implements it on `totalCostMicros`.
  - `class BotController(api: TelegramApi, repo: SaveRepository, ledger: CostLedger, analysis: AnalysisRunner, backup: () -> Unit, restore: suspend () -> Int?, clock: () -> Long) : ActionHandler`

- [ ] **Step 1: Spike the SDK.**
  - Add the latest `com.openai:openai-java`. Write `OpenAiVideoAnalyzer` against the documented Java types:
    - `FileCreateParams` with `FilePurpose.USER_DATA`
    - `ResponseCreateParams` with model `gpt-6.3-astra`, `.addVideoReadTool(ResponseVideoReadTool.Execution.SERVER)`, a `ResponseHostedVideoReference(fileId)` input part and the text part
    - `previousResponseId` for refine
  - Run `assembleDebug`.
  - **If it doesn't compile** (missing types, or the Kotlin metadata is too new) **or doesn't run on the phone**, delete the dependency and implement `OpenAiVideoAnalyzer` with OkHttp instead:
    - `POST /v1/files` (multipart, `purpose=user_data`)
    - `POST /v1/responses`, with JSON exactly as in Global Constraints
    - `DELETE /v1/files/{id}`
    - Parse `id`, `output_text` (or concatenate the `output[].content[].text` of type `output_text`), `usage.input_tokens`, `usage.input_tokens_details.cached_tokens` and `usage.output_tokens`.
  - Record which path was taken in a comment at the top of the file.
- [ ] **Step 2: Write the failing tests.**

```kotlin
@Test fun costMath() = assertEquals(8_000_000L + 400_000L + 40_000_000L,  // micros: 1M fresh in, 1M cached, 1M out
    Cost.micros(Usage(inputTokens = 2_000_000, cachedInputTokens = 1_000_000, outputTokens = 1_000_000)))
@Test fun promptCarriesDataAndSections() { val p = AnalysisPrompt.build(doc(note = "the 0:04 cut"), idea = "for my coffee page")
    listOf("the 0:04 cut", "for my coffee page", "@a_user", "What happens", "Why it works", "What people react to", "Your version")
        .forEach { assertTrue(it, p.contains(it)) }
    assertTrue(p.contains("Telegram HTML")) }
@Test fun promptWithoutIdeaAsksForThreeDirections() = assertTrue(AnalysisPrompt.build(doc(), null).contains("3 short directions"))
```

`BotControllerTest`, with a `FakeTelegramApi` (which records calls and returns incrementing message ids), a fake `AnalysisRunner` and a fake `CostLedger`:
- **`AnalyzeTapped`:** answers the callback. It posts the prompt `💭 How should I analyze this video? Reply to this post with your own idea, or pick one below. The video, caption and comments are always included.` replying to the video, with buttons `Video + my note` (only when the note isn't null) and `Video only, suggest ideas`. It stores a PROMPT link.
- **A second `AnalyzeTapped`** within 1 h while the prompt is unanswered → posts nothing, and answers the callback with `Already waiting for your idea above.`
- **`AnalyzeTapped` for an unknown save** → calls `restore()` first. If the save is still unknown and `tapped` has a `replyToMessage` document, it rebuilds the record from the downloaded JSON (`SaveDocumentJson.decode`). Otherwise it posts `I lost track of this one. Tap 🔍 Analyze again.`
- **`IdeaReplied`:**
  - posts `⏳ Analyzing…` replying to the idea, then edits it into chunk 1 of the result (sanitized HTML)
  - posts further chunks as replies
  - marks the prompt answered
  - stores ANALYSIS links with the response id
  - adds the cost to `totalCostMicros`
  - calls `backup()`
- **If the edit fails with 400 `can't parse entities`**, it re-edits with `TgText.escape(result.text)` and `html = false`.
- **`RefineReplied`** → posts `⏳ Revising…`, then calls `analysis.refine(previousResponseId, repliedText, instruction)` and edits the placeholder into the result, prefixed `✏️ `.
  - `AnalysisService.refine` uses `analyzer.refine` when there is a response id, and `refineFromText` when there is none.
  - If `analyzer.refine` returns 404, it falls back to `refineFromText`.
- **`LostTrack`** → posts `I lost track of this one. Tap 🔍 Analyze again.`
- **An analysis that throws** → edits the placeholder to `⚠️ Analysis failed: <short reason>. Reply here with your idea to try again.` This message is linked as a PROMPT, so a reply retries it.

- [ ] **Step 3: Run** `--tests "com.qualityhoarder.analysis.*" --tests "com.qualityhoarder.bot.BotControllerTest"`. Expected: the tests fail.
- [ ] **Step 4: Implement.**
  - **`AnalysisPrompt`:** asks for the four sections of spec §7.5, in Telegram HTML using only `<b>`, `<i>`, `<u>`, `<s>`, `<code>`, `<blockquote>`, `<a>`, with no Markdown. It includes the caption, up to 50 comments as `@user (likes): text`, the duration, the note and the idea.
  - **Analysis results:** the first analysis is prefixed `🔍 `.
  - **`VideoSource.obtain`:**
    - If `!tooBigToFetchBack && videoFileId != null`, call `telegram.downloadFile`.
    - Otherwise use `media.probe` + `FormatSelector` + `media.download`.
    - Return null on failure; the analysis then runs on text alone, and the prompt says so.
  - **`AnalysisService.analyze`:**
    - Reuse `record.openAiFileId` if it's set. Otherwise obtain the video, upload it, delete the local file, and store the file id with `openAiFileUsedAt`.
    - If the reused file id comes back as 404, upload again once.
  - **`OpenAiFileJanitorWorker`:** daily. It deletes files where `openAiFileUsedAt < now - 7 days` and clears the id.
- [ ] **Step 5: Run.** Expected: the tests pass, and `assembleDebug` passes.
- [ ] **Step 6: Commit** with the message "Add GPT-6.3 Astra analysis and bot controller".

### Task 14: Downloader updates and periodic jobs

**Files:**
- Create: `media/YtDlpUpdateWorker.kt`
- Modify: `QualityHoarderApp.kt` (enqueue unique periodic work: `yt-dlp-update` every 7 days, `openai-janitor` every 1 day, `listener-watchdog` every 15 min, all `ExistingPeriodicWorkPolicy.KEEP`), and `ui/settings/SettingsScreen.kt` (the "Update downloader" button runs the worker once and shows the result)

**Interfaces:**
- Consumes: `YoutubeDL.updateYoutubeDL(context, UpdateChannel.STABLE)`, `AppSettings.ytDlpUpdatedAt`

- [ ] **Step 1: Implement.** The worker runs the update on `Dispatchers.IO`, stores `ytDlpUpdatedAt`, and returns success for both `DONE` and `ALREADY_UP_TO_DATE`. On `YoutubeDLException`, it returns retry.
- [ ] **Step 2: Build.** `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest`. Expected: `BUILD SUCCESSFUL`.
- [ ] **Step 3: Commit** with the message "Schedule yt-dlp updates and maintenance jobs".

### Task 15: Release build, install, device checklist

**Files:**
- Create: `docs/device-checklist.md`, `keystore.properties` (gitignored), `release.jks` (gitignored)
- Modify: `app/build.gradle.kts` (a `signingConfigs.release` read from `keystore.properties`; `release` uses it with `isMinifyEnabled = false`)

- [ ] **Step 1: Make the release key.**
  - Generate a random 24-character password.
  - Run `keytool -genkeypair -v -keystore release.jks -alias qualityhoarder -keyalg RSA -keysize 4096 -validity 36500 -storepass <pw> -keypass <pw> -dname "CN=QualityHoarder"`.
  - Write `storeFile`, `storePassword`, `keyAlias` and `keyPassword` to `keystore.properties`.
  - Tell the owner to back up both files. Never print the password in chat.
- [ ] **Step 2: Build.**
  - Run `.\gradlew.bat :app:testDebugUnitTest :app:assembleRelease`.
  - Expected: `BUILD SUCCESSFUL`, and `app/build/outputs/apk/release/app-release.apk` exists.
  - Run `apksigner verify --print-certs` (from `C:\android_sdk\build-tools\35.0.0`) on the APK. Expected: `Signer #1 certificate DN: CN=QualityHoarder`.
- [ ] **Step 3: Write `docs/device-checklist.md`.** It covers spec §8 risks 1–7 and Review Focus 1–5, as steps with the expected results:
  1. Share a reel from Instagram (download under 20 MB, 50 comments, JSON then video in the channel, the video gone from the phone).
  2. Share a Short.
  3. Share a photo post.
  4. Turn on airplane mode in the middle of a save.
  5. Double-share.
  6. Tap Analyze twice.
  7. Reply with an idea.
  8. Refine.
  9. Wipe the app data and tap Analyze on an old reel (restore).
  10. Leave the phone overnight with the screen off, then tap Analyze.
  11. Check the cost shown in Settings.
- [ ] **Step 4: Install.**
  - Once the phone is plugged in with USB debugging on, run `adb shell getprop ro.product.cpu.abilist`. If `arm64-v8a` is missing, add `armeabi-v7a` to `abiFilters` and rebuild.
  - Run `adb install -r app\build\outputs\apk\release\app-release.apk`. Expected: `Success`.
- [ ] **Step 5: Commit** with the message "Add release signing and device checklist" (don't commit `keystore.properties` or `*.jks`).
