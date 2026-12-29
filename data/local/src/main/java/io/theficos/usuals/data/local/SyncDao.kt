package io.theficos.usuals.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

data class PendingCounts(val queued: Int, val failed: Int, val uncreated: Int) {
    val total: Int get() = queued + failed + uncreated
}

@Dao
interface SyncDao {
    @Query("""SELECT
        (SELECT COUNT(*) FROM sync_outbox o JOIN list_scope l ON l.id=o.listId
            WHERE l.synced=1 AND o.acknowledged=0 AND NOT EXISTS
                (SELECT 1 FROM conflict_dismissal d WHERE d.listId=o.listId AND d.intentId=o.intentId)) AS queued,
        (SELECT COUNT(*) FROM sync_failed f JOIN list_scope l ON l.id=f.listId WHERE l.synced=1) AS failed,
        (SELECT COUNT(*) FROM list_scope WHERE synced=1 AND (created=0 OR (archived=1 AND seq=0))) AS uncreated""")
    suspend fun pendingCounts(): PendingCounts

    /** Everything the server has yet to receive: lists to create, with the last change made to a local list, and pending intents. */
    @Query("SELECT l.id || ':' || COALESCE((SELECT MAX(ordinal) FROM sync_outbox o WHERE o.listId = l.id), 0) FROM list_scope l WHERE l.synced = 0 OR l.created = 0 OR (l.archived = 1 AND l.seq = 0) UNION ALL SELECT o.listId || ':' || o.intentId FROM sync_outbox o JOIN list_scope l ON l.id=o.listId WHERE l.synced=1 AND o.acknowledged=0 AND NOT EXISTS (SELECT 1 FROM conflict_dismissal d WHERE d.listId=o.listId AND d.intentId=o.intentId)")
    fun observeOutgoing(): Flow<List<String>>
    @Query("SELECT DISTINCT o.listId FROM sync_outbox o WHERE o.acknowledged=0 AND NOT EXISTS (SELECT 1 FROM conflict_dismissal d WHERE d.listId=o.listId AND d.intentId=o.intentId)")
    suspend fun pendingLists(): List<String>
    @Query("""SELECT (SELECT COUNT(*) FROM sync_outbox o WHERE o.listId=:listId AND o.acknowledged=0
        AND NOT EXISTS (SELECT 1 FROM conflict_dismissal d WHERE d.listId=o.listId AND d.intentId=o.intentId))
        + (SELECT COUNT(*) FROM sync_failed WHERE listId=:listId)""")
    suspend fun remoteRemovalCount(listId: String): Int
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun dismiss(conflict: ConflictDismissalEntity)
    @Query("SELECT intentId FROM conflict_dismissal WHERE listId = :listId")
    fun observeDismissals(listId: String): Flow<List<String>>
    @Query("SELECT intentId FROM conflict_dismissal WHERE listId = :listId")
    suspend fun dismissals(listId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun fail(intent: FailedIntentEntity)
    @Query("SELECT * FROM sync_failed WHERE listId = :listId ORDER BY ordinal")
    suspend fun failures(listId: String): List<FailedIntentEntity>
    @Query("SELECT * FROM sync_failed ORDER BY listId, ordinal")
    suspend fun failures(): List<FailedIntentEntity>
    @Query("DELETE FROM sync_failed WHERE listId = :listId AND intentId = :id")
    suspend fun removeFailure(listId: String, id: String)
    @Query("DELETE FROM sync_outbox WHERE listId = :listId AND intentId = :id")
    suspend fun removeIntent(listId: String, id: String)

    /** A copy's parts in order. Android re-runs a query for each cursor window it fills; the transaction keeps them on one save. */
    @Transaction
    @Query("SELECT text FROM sync_projection WHERE listId = :listId AND optimistic = :optimistic ORDER BY part")
    suspend fun projection(listId: String, optimistic: Boolean): List<String>
    @Transaction
    @Query("SELECT text FROM sync_projection WHERE listId = :listId AND optimistic = 1 ORDER BY part")
    fun observeOptimistic(listId: String): Flow<List<String>>
    @Query("SELECT EXISTS(SELECT 1 FROM sync_projection WHERE listId = :listId AND optimistic = 1)")
    suspend fun hasProjection(listId: String): Boolean
    @Query("DELETE FROM sync_projection WHERE listId = :listId AND optimistic = :optimistic AND part >= :size")
    suspend fun trimProjection(listId: String, optimistic: Boolean, size: Int)
    @Query("""INSERT OR REPLACE INTO sync_projection(listId, optimistic, part, text)
        SELECT :listId, :optimistic, :part, :text WHERE NOT EXISTS (
            SELECT 1 FROM sync_projection WHERE listId = :listId AND optimistic = :optimistic
                AND part = :part AND text = :text)""")
    suspend fun savePart(listId: String, optimistic: Boolean, part: Int, text: String)
    @Query("SELECT * FROM sync_outbox WHERE listId = :listId ORDER BY ordinal")
    suspend fun pending(listId: String): List<OutboxEntity>
    @Query("SELECT * FROM sync_outbox WHERE listId = :listId AND acknowledged = 0 ORDER BY ordinal")
    suspend fun unacknowledged(listId: String): List<OutboxEntity>
    @Query("SELECT intentId, acknowledged FROM sync_outbox WHERE listId = :listId")
    fun observeOutbox(listId: String): Flow<List<OutboxState>>
    @Query("SELECT * FROM sync_outbox WHERE listId = :listId AND intentId IN (:ids)")
    suspend fun intents(listId: String, ids: Collection<String>): List<OutboxEntity>
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun enqueue(intent: OutboxEntity)
    @Update
    suspend fun update(intent: OutboxEntity)
    @Query("UPDATE sync_outbox SET acknowledged = 1 WHERE listId = :listId AND intentId IN (:ids)")
    suspend fun acknowledge(listId: String, ids: Collection<String>)
    /** Acknowledged rows older than the newest [horizon] ordinals, except [keep]. */
    @Query("DELETE FROM sync_outbox WHERE listId = :listId AND acknowledged = 1 AND intentId NOT IN (:keep) AND ordinal <= (SELECT MAX(ordinal) FROM sync_outbox WHERE listId = :listId) - :horizon")
    suspend fun prune(listId: String, keep: Collection<String>, horizon: Int)
    @Query("SELECT MAX(COALESCE((SELECT MAX(ordinal) FROM sync_outbox WHERE listId = :listId), 0), COALESCE((SELECT MAX(ordinal) FROM sync_failed WHERE listId = :listId), 0)) + 1")
    suspend fun nextOrdinal(listId: String): Long

    @Query("SELECT * FROM sync_feed WHERE singleton = 1")
    suspend fun feed(): FeedEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveFeed(feed: FeedEntity)
}
