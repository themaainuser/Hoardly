package com.qualityhoarder.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import java.util.UUID
import kotlinx.coroutines.flow.Flow

interface SaveRepository {
    suspend fun create(url: String, platform: String, shortcode: String?, note: String?, now: Long): SaveRecord
    suspend fun get(id: String): SaveRecord?
    suspend fun findByUrl(url: String): SaveRecord?
    suspend fun update(record: SaveRecord)
    /** Newest first. */
    fun observeAll(): Flow<List<SaveRecord>>
    suspend fun all(): List<SaveRecord>
    suspend fun putLink(link: BotMessageLink)
    suspend fun link(messageId: Long): BotMessageLink?
    suspend fun allLinks(): List<BotMessageLink>
    /** A PROMPT link for [saveId] that is unanswered and created at or after [since]. */
    suspend fun pendingPrompt(saveId: String, since: Long): BotMessageLink?
    /** Replaces every save and link in one transaction. */
    suspend fun replaceAll(saves: List<SaveRecord>, links: List<BotMessageLink>)
    /** Removes one save. Its message links stay: they only point at posts in the channel. */
    suspend fun delete(id: String)
}

@Dao
abstract class SaveDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun upsert(record: SaveRecord)
    @Query("SELECT * FROM saves WHERE id = :id") abstract suspend fun get(id: String): SaveRecord?
    @Query("SELECT * FROM saves WHERE url = :url ORDER BY savedAt DESC LIMIT 1")
    abstract suspend fun findByUrl(url: String): SaveRecord?
    @Query("SELECT * FROM saves ORDER BY savedAt DESC") abstract fun observeAll(): Flow<List<SaveRecord>>
    @Query("SELECT * FROM saves ORDER BY savedAt DESC") abstract suspend fun all(): List<SaveRecord>

    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun upsertLink(link: BotMessageLink)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun upsertSaves(saves: List<SaveRecord>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun upsertLinks(links: List<BotMessageLink>)
    @Query("SELECT * FROM bot_messages WHERE messageId = :id") abstract suspend fun link(id: Long): BotMessageLink?
    @Query("SELECT * FROM bot_messages") abstract suspend fun allLinks(): List<BotMessageLink>

    @Query(
        "SELECT * FROM bot_messages WHERE saveId = :saveId AND kind = 'PROMPT' AND answered = 0 " +
            "AND createdAt >= :since ORDER BY createdAt DESC LIMIT 1"
    )
    abstract suspend fun pendingPrompt(saveId: String, since: Long): BotMessageLink?

    @Query("DELETE FROM saves WHERE id = :id") abstract suspend fun delete(id: String)
    @Query("DELETE FROM saves") abstract suspend fun clearSaves()
    @Query("DELETE FROM bot_messages") abstract suspend fun clearLinks()

    @Transaction
    open suspend fun replaceAll(saves: List<SaveRecord>, links: List<BotMessageLink>) {
        clearSaves(); clearLinks(); upsertSaves(saves); upsertLinks(links)
    }
}

class RoomSaveRepository(db: AppDatabase) : SaveRepository {
    private val dao = db.saveDao()

    override suspend fun create(url: String, platform: String, shortcode: String?, note: String?, now: Long): SaveRecord {
        val r = SaveRecord(id = UUID.randomUUID().toString(), url = url, platform = platform,
            shortcode = shortcode, note = note, savedAt = now)
        dao.upsert(r)
        return r
    }

    override suspend fun get(id: String) = dao.get(id)
    override suspend fun findByUrl(url: String) = dao.findByUrl(url)
    override suspend fun update(record: SaveRecord) = dao.upsert(record)
    override fun observeAll(): Flow<List<SaveRecord>> = dao.observeAll()
    override suspend fun all() = dao.all()
    override suspend fun putLink(link: BotMessageLink) = dao.upsertLink(link)
    override suspend fun link(messageId: Long) = dao.link(messageId)
    override suspend fun allLinks() = dao.allLinks()
    override suspend fun pendingPrompt(saveId: String, since: Long) = dao.pendingPrompt(saveId, since)
    override suspend fun replaceAll(saves: List<SaveRecord>, links: List<BotMessageLink>) = dao.replaceAll(saves, links)
    override suspend fun delete(id: String) = dao.delete(id)
}
