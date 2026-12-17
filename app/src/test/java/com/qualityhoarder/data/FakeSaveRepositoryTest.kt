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
}
