package com.qualityhoarder.data

import com.qualityhoarder.testing.link
import com.qualityhoarder.testing.record
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class FakeSaveRepositoryTest {
    @Test fun findByUrlReturnsNewestSave() = runTest {
        val repo = FakeSaveRepository()
        val url = "https://www.instagram.com/reel/ABC/"
        repo.create(url, "instagram", "ABC", "old", now = 1000L)
        val newer = repo.create(url, "instagram", "ABC", "new", now = 2000L)
        repo.create(url, "instagram", "ABC", "older", now = 500L)
        assertEquals(newer.id, repo.findByUrl(url)?.id)
    }

    @Test fun mergeAllInsertsOnlyMissingIdsAndDeletesNothing() = runTest {
        val repo = FakeSaveRepository()
        val newerLocal = record(id = "s1", note = "edited on this phone", status = SaveStatus.IN_CHANNEL)
        repo.replaceAll(listOf(newerLocal, record(id = "s3")), listOf(link(messageId = 100L, saveId = "s1", kind = LinkKind.VIDEO)))
        val inserted = repo.mergeAll(
            listOf(record(id = "s1", note = "old backup", status = SaveStatus.FAILED), record(id = "s2")),
            listOf(link(messageId = 100L, saveId = "other", kind = LinkKind.JSON), link(messageId = 200L, saveId = "s2")),
        )
        assertEquals(1, inserted)
        assertEquals(setOf("s1", "s2", "s3"), repo.all().map { it.id }.toSet())
        assertEquals(newerLocal, repo.get("s1"))                       // the local version wins
        assertEquals(LinkKind.VIDEO, repo.link(100L)!!.kind)
        assertEquals("s1", repo.link(100L)!!.saveId)
        assertEquals("s2", repo.link(200L)!!.saveId)
        assertEquals(2, repo.allLinks().size)
    }

    @Test fun deleteRemovesOnlyThatSave() = runTest {
        val repo = FakeSaveRepository()
        val a = repo.create("https://a/", "instagram", "A", null, now = 1000L)
        val b = repo.create("https://b/", "instagram", "B", null, now = 2000L)
        repo.delete(a.id)
        assertEquals(null, repo.get(a.id))
        assertEquals(listOf(b.id), repo.all().map { it.id })
        repo.delete("missing")
        assertEquals(listOf(b.id), repo.all().map { it.id })
    }
}
