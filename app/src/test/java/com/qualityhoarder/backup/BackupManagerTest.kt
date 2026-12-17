package com.qualityhoarder.backup

import com.qualityhoarder.data.FakeSaveRepository
import com.qualityhoarder.telegram.TelegramException
import com.qualityhoarder.testing.link
import com.qualityhoarder.testing.record
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FakeBackupTransport : BackupTransport {
    var sent = 0
    var replaced = 0
    var nextId = 500L
    var lastSentId: Long? = null
    var pinned: Long? = null
    var pinnedFile: String? = null
    var pinnedMessageId = 777L
    var replaceError: Throwable? = null
    var lastFileText: String? = null
    val seenFiles = mutableListOf<File>()

    override suspend fun send(file: File): Long {
        sent++; seenFiles += file; lastFileText = file.readText()
        lastSentId = nextId++
        return lastSentId!!
    }

    override suspend fun replace(messageId: Long, file: File) {
        replaced++; seenFiles += file
        onReplace?.invoke()
        replaceError?.let { throw it }
        lastFileText = file.readText()
    }

    var pinCalls = 0
    var pinError: Throwable? = null
    var onReplace: (() -> Unit)? = null

    override suspend fun pin(messageId: Long) {
        pinCalls++
        pinError?.let { throw it }
        pinned = messageId
    }

    override suspend fun pinnedDocument(): PinnedBackup? =
        if (pinnedFile != null) PinnedBackup(pinnedMessageId, "fid") else pinned?.let { PinnedBackup(it, "fid") }

    override suspend fun download(fileId: String, dest: File) { dest.writeText(pinnedFile!!) }
}

class FakeBackupState : BackupState {
    var id: Long? = null
    var publishedAt: Long? = null
    override suspend fun messageId() = id
    override suspend fun setMessageId(id: Long) { this.id = id }
    override suspend fun setPublishedAt(at: Long) { publishedAt = at }
}

class BackupManagerTest {
    private val repo = FakeSaveRepository()
    private val transport = FakeBackupTransport()
    private val state = FakeBackupState()
    private lateinit var tmp: File
    private lateinit var mgr: BackupManager

    @Before fun setUp() {
        tmp = kotlin.io.path.createTempDirectory("backup").toFile()
        mgr = BackupManager(repo, transport, state, tmp) { 42L }
    }

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun snapshotWith(n: Int) = BackupCodec.encode(
        BackupSnapshot(createdAt = 1, saves = (1..n).map { record(id = "s$it") }, links = listOf(link()))
    )

    @Test fun firstPublishSendsAndPins() = runTest {
        mgr.publish()
        assertEquals(1, transport.sent)
        assertEquals(transport.lastSentId, transport.pinned)
        assertEquals(transport.lastSentId, state.id)
        assertEquals(42L, state.publishedAt)
        assertTrue(tmp.listFiles().orEmpty().isEmpty())
    }

    @Test fun laterPublishReplacesSameMessage() = runTest {
        mgr.publish(); mgr.publish()
        assertEquals(1, transport.sent)
        assertEquals(1, transport.replaced)
    }

    @Test fun replaceMessageMissingSendsAndPinsNew() = runTest {
        mgr.publish()
        transport.replaceError = TelegramException(400, "Bad Request: message to edit not found", null)
        mgr.publish()
        assertEquals(2, transport.sent)
        assertEquals(transport.lastSentId, transport.pinned)
        assertEquals(transport.lastSentId, state.id)
    }

    @Test fun replaceMessageIdInvalidSendsNew() = runTest {
        mgr.publish()
        transport.replaceError = TelegramException(400, "Bad Request: MESSAGE_ID_INVALID", null)
        mgr.publish()
        assertEquals(2, transport.sent)
    }

    @Test fun messageNotModifiedCountsAsSuccess() = runTest {
        mgr.publish()
        transport.replaceError = TelegramException(400, "Bad Request: message is not modified", null)
        mgr.publish()
        assertEquals(1, transport.sent)
        assertEquals(42L, state.publishedAt)
    }

    @Test fun otherErrorsPropagateAndCleanUp() = runTest {
        mgr.publish()
        transport.replaceError = TelegramException(429, "Too Many Requests", 3)
        try { mgr.publish(); org.junit.Assert.fail() } catch (e: TelegramException) { assertEquals(429, e.code) }
        assertTrue(tmp.listFiles().orEmpty().isEmpty())
    }

    @Test fun pinFailureAfterSendStoresIdAndNextPublishPinsWithoutResending() = runTest {
        transport.pinError = java.io.IOException("net")
        try { mgr.publish(); org.junit.Assert.fail() } catch (e: java.io.IOException) { }
        assertEquals(transport.lastSentId, state.id)
        transport.pinError = null
        mgr.publish()
        assertEquals(1, transport.sent)
        assertEquals(1, transport.replaced)
        assertEquals(transport.lastSentId, transport.pinned)
    }

    @Test fun replaceWhenAlreadyPinnedMakesNoPinCall() = runTest {
        mgr.publish()
        val before = transport.pinCalls
        mgr.publish()
        assertEquals(before, transport.pinCalls)
    }

    @Test fun changeDuringPublishTriggersOneMoreReplace() = runTest {
        mgr.publish()
        var n = 0
        transport.onReplace = { if (n++ == 0) repo.saves.value = repo.saves.value + record(id = "late") }
        mgr.publish()
        assertEquals(2, transport.replaced)
        assertTrue(transport.lastFileText!!.contains("late"))
    }

    @Test fun keepsChangingStopsAfterThreePublishes() = runTest {
        var n = 0
        transport.onReplace = { repo.saves.value = repo.saves.value + record(id = "x${n++}") }
        mgr.publish() // first is a send; seed id so later ones replace
        val sentBefore = transport.sent
        transport.replaced = 0
        mgr.publish()
        assertEquals(3, transport.replaced)
        assertEquals(sentBefore, transport.sent)
    }

    @Test fun restoreLoadsSavesAndLinks() = runTest {
        transport.pinnedFile = snapshotWith(3)
        assertEquals(3, mgr.restore())
        assertEquals(3, repo.all().size)
        assertEquals(1, repo.allLinks().size)
        assertTrue(tmp.listFiles().orEmpty().isEmpty())
    }

    @Test fun restoreStoresPinnedMessageId() = runTest {
        transport.pinnedFile = snapshotWith(1)
        mgr.restore()
        assertEquals(777L, state.id)
        mgr.publish()
        assertEquals(0, transport.sent)
        assertEquals(1, transport.replaced)
    }

    @Test fun restoreNullWhenNothingPinned() = runTest {
        assertNull(mgr.restore())
    }
}
