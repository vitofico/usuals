package io.theficos.usuals.data.local

import io.theficos.usuals.model.HistorySnapshot

/**
 * One shopping collector, one cached list. Room invalidation is asynchronous. A change counter
 * on the transaction's SQLite writer covers direct DAO writes and cascades, and rolls back with
 * them. No persisted cache or revision survives closing this single-process database.
 */
internal class PurchaseHistoryReader(private val database: UsualsDatabase) {
    private var list: String? = null
    private var revision = -1L
    private var cached = HistorySnapshot()

    suspend fun read(scope: String): HistorySnapshot {
        check(database.inTransaction())
        val db = database.openHelper.writableDatabase
        if (list == null) {
            db.execSQL("CREATE TEMP TABLE IF NOT EXISTS shopping_revision (id INTEGER PRIMARY KEY, rev INTEGER NOT NULL)")
            db.execSQL("INSERT OR IGNORE INTO shopping_revision VALUES (1, 0)")
            for (table in listOf("trip", "purchase")) {
                for (event in listOf("INSERT", "UPDATE", "DELETE")) {
                    db.execSQL("""CREATE TEMP TRIGGER IF NOT EXISTS shopping_${table}_$event
                        AFTER $event ON $table BEGIN UPDATE shopping_revision SET rev = rev + 1; END""")
                }
            }
        }
        val current = db.query("SELECT rev FROM shopping_revision").use {
            check(it.moveToFirst())
            it.getLong(0)
        }
        val dao = database.historyDao()
        if (list != scope || revision != current) {
            cached = HistorySnapshot(
                dao.trips(scope).map { it.domain() },
                dao.purchases(scope).map { it.domain() },
            )
            list = scope
            revision = current
        }
        return cached.copy(
            preferences = dao.preferences(scope).map { it.domain() },
            aliases = dao.aliases(scope).map { it.domain() },
        )
    }
}
