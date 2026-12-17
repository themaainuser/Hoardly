package com.qualityhoarder.data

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
