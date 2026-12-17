package com.qualityhoarder.data

import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

class FakeSaveRepository : SaveRepository {
    val saves = MutableStateFlow<List<SaveRecord>>(emptyList())
    val links = mutableMapOf<Long, BotMessageLink>()

    override suspend fun create(url: String, platform: String, shortcode: String?, note: String?, now: Long): SaveRecord {
        val r = SaveRecord(id = UUID.randomUUID().toString(), url = url, platform = platform,
            shortcode = shortcode, note = note, savedAt = now)
        saves.value = saves.value + r
        return r
    }

    override suspend fun get(id: String) = saves.value.firstOrNull { it.id == id }
    override suspend fun findByUrl(url: String) = saves.value.filter { it.url == url }.maxByOrNull { it.savedAt }

    override suspend fun update(record: SaveRecord) {
        saves.value = saves.value.map { if (it.id == record.id) record else it }
    }

    override fun observeAll(): Flow<List<SaveRecord>> = saves.map { l -> l.sortedByDescending { it.savedAt } }
    override suspend fun all(): List<SaveRecord> = saves.value.sortedByDescending { it.savedAt }
    override suspend fun putLink(link: BotMessageLink) { links[link.messageId] = link }
    override suspend fun link(messageId: Long) = links[messageId]
    override suspend fun allLinks(): List<BotMessageLink> = links.values.toList()

    override suspend fun pendingPrompt(saveId: String, since: Long) = links.values
        .filter { it.saveId == saveId && it.kind == LinkKind.PROMPT && !it.answered && it.createdAt >= since }
        .maxByOrNull { it.createdAt }

    override suspend fun replaceAll(saves: List<SaveRecord>, links: List<BotMessageLink>) {
        this.saves.value = saves
        this.links.clear()
        links.forEach { this.links[it.messageId] = it }
    }

    /** Like Room's IGNORE inserts: only missing ids go in, the first of any duplicate wins. */
    override suspend fun mergeAll(saves: List<SaveRecord>, links: List<BotMessageLink>): Int {
        val have = this.saves.value.map { it.id }.toSet()
        val added = saves.filter { it.id !in have }.distinctBy { it.id }
        this.saves.value = this.saves.value + added
        links.forEach { this.links.putIfAbsent(it.messageId, it) }
        return added.size
    }

    override suspend fun delete(id: String) {
        saves.value = saves.value.filterNot { it.id == id }
    }
}
