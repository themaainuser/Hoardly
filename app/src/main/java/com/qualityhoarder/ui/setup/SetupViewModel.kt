package com.qualityhoarder.ui.setup

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.qualityhoarder.bot.ListenerControl
import com.qualityhoarder.core.AppSettings
import com.qualityhoarder.core.InstagramSession
import com.qualityhoarder.core.KeystoreSecretStore
import com.qualityhoarder.core.SecretKey
import com.qualityhoarder.data.AppDatabase
import com.qualityhoarder.data.RoomSaveRepository
import com.qualityhoarder.telegram.HttpTelegramApi
import com.qualityhoarder.telegram.TelegramException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** First-run setup (spec §7.1) and redoing a step from Settings. */
class SetupViewModel(private val app: Application) : AndroidViewModel(app) {
    private val settings = AppSettings(app)
    private val secrets = KeystoreSecretStore(app)
    private val restore = ChannelRestore(app, settings, RoomSaveRepository(AppDatabase.get(app)))

    // No logging interceptor anywhere: Telegram URLs carry the bot token, the OpenRouter check carries the key.
    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(SetupUiState())
    val state: StateFlow<SetupUiState> = _state.asStateFlow()

    private var activeStep: SetupStep? = null
    private var holdingListener = false
    private var pollJob: Job? = null

    init {
        refresh()
    }

    /** Re-reads every step; also starts the listener when setup is complete (each app open). */
    fun refresh() {
        viewModelScope.launch { load() }
    }

    /**
     * The step on screen. The bot and channel steps stop the listener while open (Telegram allows
     * one poller per bot); the channel step polls for the admin update.
     */
    fun onActiveStep(step: SetupStep?) {
        if (step == activeStep) return
        activeStep = step
        when (step) {
            // A fresh channel step starts clean; leaving setup drops an offer that wasn't taken.
            SetupStep.CHANNEL -> _state.update { it.copy(notice = null, restoreOffer = null) }
            null -> _state.update { it.copy(restoreOffer = null) }
            else -> Unit
        }
        if (step != SetupStep.CHANNEL) stopPolling()
        if (step == SetupStep.BOT || step == SetupStep.CHANNEL) holdListener() else releaseListener()
        if (step == SetupStep.CHANNEL) startPolling()
    }

    fun retryChannel() {
        if (activeStep == SetupStep.CHANNEL) startPolling()
    }

    /**
     * The backup check after linking failed: runs it (and the restore decision) again for the
     * linked channel, without waiting for a new admin event.
     */
    fun checkChannelAgain() {
        if (!_state.value.canCheckChannelAgain) return
        _state.update { it.copy(channelPhase = ChannelPhase.RESTORING, notice = null, restoreOffer = null) }
        viewModelScope.launch {
            val token = withContext(Dispatchers.IO) { secrets.get(SecretKey.BOT_TOKEN) }
            val chatId = settings.channelId.first()
            val after = if (token.isNullOrBlank() || chatId == null) {
                ChannelRestore.AfterLink(ChannelRestore.MSG_FAILED, null)
            } else {
                restore.afterLink(HttpTelegramApi(token, http), chatId)
            }
            _state.update { it.copy(channelPhase = ChannelPhase.IDLE, notice = after.notice, restoreOffer = after.offer) }
            load()
        }
    }

    /** The owner confirmed replacing this phone's saves with the channel's backup. */
    fun confirmRestore() {
        if (_state.value.restoreOffer == null || _state.value.channelPhase == ChannelPhase.RESTORING) return
        _state.update { it.copy(restoreOffer = null, channelPhase = ChannelPhase.RESTORING) }
        viewModelScope.launch {
            val token = withContext(Dispatchers.IO) { secrets.get(SecretKey.BOT_TOKEN) }
            val chatId = settings.channelId.first()
            val notice = if (token.isNullOrBlank() || chatId == null) {
                ChannelRestore.MSG_FAILED
            } else {
                restore.restoreConfirmed(HttpTelegramApi(token, http), chatId)
            }
            _state.update { it.copy(channelPhase = ChannelPhase.IDLE, notice = notice) }
            load()
        }
    }

    fun submitToken(raw: String) {
        val token = raw.trim()
        if (token.isEmpty() || _state.value.checking) return
        _state.update { it.copy(checking = true, botError = null) }
        viewModelScope.launch {
            val error = try {
                val me = HttpTelegramApi(token, http).getMe()
                val username = me.username
                if (!me.isBot || username == null) {
                    MSG_TOKEN_REJECTED
                } else {
                    saveBot(token, username)
                    null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: TelegramException) {
                if (e.code == 401 || e.code == 404) MSG_TOKEN_REJECTED else MSG_NO_TELEGRAM
            } catch (e: Exception) {
                MSG_NO_TELEGRAM
            }
            _state.update { it.copy(checking = false, botError = error) }
            load()
        }
    }

    fun onInstagramLogin(ok: Boolean) {
        if (!ok) return
        viewModelScope.launch {
            load()
            val session = readSession() ?: return@launch
            val userId = session.userId ?: return@launch
            val name = InstagramUsernameLookup.forSession(session).username(userId)
            _state.update { it.copy(instagramUsername = name) }
        }
    }

    fun submitOpenRouterKey(raw: String) {
        val key = raw.trim()
        if (key.isEmpty() || _state.value.checking) return
        _state.update { it.copy(checking = true, keyError = null) }
        viewModelScope.launch {
            val error = when (OpenRouterKeyChecker(http).check(key)) {
                KeyCheck.VALID -> {
                    withContext(Dispatchers.IO) { secrets.put(SecretKey.OPENROUTER_KEY, key) }
                    null
                }
                KeyCheck.REJECTED -> "That key was rejected"
                KeyCheck.UNKNOWN -> "Couldn't check the key"
            }
            _state.update { it.copy(checking = false, keyError = error) }
            load()
        }
    }

    /** The OpenRouter key is optional (only Analyze needs it): the walk-through moves on to Permissions. */
    fun skipOpenRouter() {
        _state.update { it.copy(openRouterSkipped = true, keyError = null) }
    }

    /** The last step: once it's recorded, [load] starts the listener. */
    fun completePermissions() {
        viewModelScope.launch {
            settings.setPermissionsStepDone(true)
            load()
        }
    }

    override fun onCleared() {
        pollJob?.cancel()
        releaseListener()
    }

    private suspend fun load() {
        val s = settings.snapshot()
        val permissionsDone = settings.permissionsStepDone.first()
        val (token, key) = withContext(Dispatchers.IO) {
            secrets.get(SecretKey.BOT_TOKEN) to secrets.get(SecretKey.OPENROUTER_KEY)
        }
        val instagram = readSession()?.isLoggedIn == true
        _state.update {
            it.copy(
                loaded = true,
                botUsername = s.botUsername,
                botDone = !token.isNullOrBlank() && s.botUsername != null,
                channelTitle = s.channelTitle,
                channelDone = s.channelId != null && s.ownerUserId != null,
                instagramDone = instagram,
                instagramUsername = if (instagram) it.instagramUsername else null,
                openRouterDone = !key.isNullOrBlank(),
                permissionsDone = permissionsDone,
                notificationsAllowed = notificationsAllowed(),
                batteryUnrestricted = batteryUnrestricted(),
            )
        }
        if (_state.value.allDone) ListenerControl.start(app)
    }

    private suspend fun readSession(): InstagramSession? = withContext(Dispatchers.IO) {
        secrets.get(SecretKey.INSTAGRAM_COOKIES)?.let {
            try {
                InstagramSession.fromJson(it)
            } catch (e: Exception) {
                null
            }
        }
    }

    /** A different bot gets a fresh offset (offsets are per bot) and must be added to a channel. */
    private suspend fun saveBot(token: String, username: String) {
        val previous = settings.snapshot().botUsername
        if (previous != null && !previous.equals(username, ignoreCase = true)) {
            settings.setChannelId(null)
            settings.setChannelTitle(null)
            settings.setOwnerUserId(null)
            settings.setUpdateOffset(null)
            settings.setBackupMessageId(null)
            settings.setLastBackupAt(null)
        }
        withContext(Dispatchers.IO) { secrets.put(SecretKey.BOT_TOKEN, token) }
        settings.setBotUsername(username)
    }

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = viewModelScope.launch {
            _state.update { it.copy(channelPhase = ChannelPhase.WAITING) }
            ListenerControl.awaitStopped()
            val token = withContext(Dispatchers.IO) { secrets.get(SecretKey.BOT_TOKEN) }
            if (token.isNullOrBlank()) {
                _state.update { it.copy(channelPhase = ChannelPhase.IDLE) }
                return@launch
            }
            val api = HttpTelegramApi(token, http)
            val poller = ChannelLinkPoller(
                api = api,
                store = AppSettingsChannelLinkStore(settings),
                onRetrying = { retrying ->
                    _state.update {
                        it.copy(channelPhase = if (retrying) ChannelPhase.RETRYING else ChannelPhase.WAITING)
                    }
                },
            )
            when (val outcome = poller.run()) {
                LinkOutcome.Conflict -> _state.update { it.copy(channelPhase = ChannelPhase.CONFLICT) }
                is LinkOutcome.Linked -> {
                    _state.update {
                        it.copy(channelPhase = ChannelPhase.RESTORING, notice = null, restoreOffer = null)
                    }
                    val after = restore.afterLink(api, outcome.chatId)
                    _state.update {
                        it.copy(channelPhase = ChannelPhase.IDLE, notice = after.notice, restoreOffer = after.offer)
                    }
                    load()
                }
            }
        }
    }

    private fun stopPolling() {
        // A stored link is followed through: an app-open refresh can move the step on mid-restore.
        if (_state.value.channelPhase == ChannelPhase.RESTORING) return
        pollJob?.cancel()
        pollJob = null
        _state.update { it.copy(channelPhase = ChannelPhase.IDLE) }
    }


    private fun holdListener() {
        if (holdingListener) return
        holdingListener = true
        ListenerControl.hold(app)
    }

    private fun releaseListener() {
        if (!holdingListener) return
        holdingListener = false
        ListenerControl.release()
        if (_state.value.allDone) ListenerControl.start(app)
    }

    private fun notificationsAllowed(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun batteryUnrestricted(): Boolean =
        app.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(app.packageName) == true

    private companion object {
        const val MSG_TOKEN_REJECTED = "That token was rejected"
        const val MSG_NO_TELEGRAM = "Couldn't reach Telegram"
    }
}
