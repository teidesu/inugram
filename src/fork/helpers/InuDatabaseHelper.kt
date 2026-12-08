package desu.inugram.helpers

import android.util.Log
import org.telegram.SQLite.SQLiteDatabase
import org.telegram.messenger.MessagesStorage

object InuDatabaseHelper {
    private const val VERSION = 3

    @JvmStatic
    fun migrate(messagesStorage: MessagesStorage) {
        val db = messagesStorage.database;

        db.executeFast("CREATE TABLE IF NOT EXISTS inu_kv(key TEXT PRIMARY KEY, value TEXT)")
            .stepThis().dispose();
        var version = readKv(db, "version")?.toInt() ?: 0;
        Log.d("InuDatabaseHelper", "migrating from version $version")
        if (version < VERSION) messagesStorage.inu_startDatabaseMigration()

        if (version == 0) {
            db.executeFast("CREATE TABLE IF NOT EXISTS inu_folder_meta(filter_id INTEGER PRIMARY KEY, emoticon TEXT)")
                .stepThis().dispose();
            writeKv(db, "version", "1")
            version = 1
        }

        // fixup broken holes caused by older phantom-peek-dialogs.patch
        if (version == 1) {
            for (table in listOf("messages_v2", "messages_holes", "media_v4", "media_holes_v2", "media_counts_v2")) {
                db.executeFast("DELETE FROM $table WHERE uid NOT IN (SELECT did FROM dialogs WHERE folder_id >= 0)")
                    .stepThis().dispose();
            }
            writeKv(db, "version", "2")
            version = 2
        }

        // fixup posts overwritten by scheduled messages/quick replies with the same id (stock bug)
        if (version == 2) {
            refetchMisplacedMessages(db, "uid", "messages_v2", "messages_holes", "media_v4", "media_holes_v2")
            refetchMisplacedMessages(db, "uid, topic_id", "messages_topics", "messages_holes_topics", "media_topics", "media_holes_topics")
            writeKv(db, "version", "3")
            version = 3
        }

        Log.d("InuDatabaseHelper", "migrating finished, new version = $version")
    }

    private fun refetchMisplacedMessages(
        db: SQLiteDatabase,
        key: String,
        messages: String,
        messageHoles: String,
        media: String,
        mediaHoles: String,
    ) {
        fun execute(sql: String) = db.executeFast(sql).stepThis().dispose()

        fun replaceWithHoles(table: String, holes: String, holeKey: String) {
            execute(
                """
                INSERT OR REPLACE INTO $holes
                SELECT $holeKey, CASE WHEN mid <= 2 THEN 0 ELSE mid - 1 END, mid + 1
                FROM $table WHERE ($key, mid, date) IN (SELECT $key, mid, date FROM inu_misplaced)
                AND NOT EXISTS (
                    SELECT 1 FROM $holes h
                    WHERE (${holeKey.split(", ").joinToString { "h.$it" }}) = (${holeKey.split(", ").joinToString { "$table.$it" }})
                    AND h.start < $table.mid AND h.end > $table.mid
                )
                ORDER BY mid
                """
            )
            execute("DELETE FROM $table WHERE ($key, mid, date) IN (SELECT $key, mid, date FROM inu_misplaced)")
        }

        execute("DROP TABLE IF EXISTS temp.inu_misplaced")
        // date = 0 is messageEmpty
        execute(
            """
            CREATE TEMP TABLE inu_misplaced AS
            SELECT DISTINCT $key, mid, date FROM (
                SELECT $key, mid, date, max(mid) OVER (
                    PARTITION BY $key ORDER BY date RANGE BETWEEN UNBOUNDED PRECEDING AND 60 PRECEDING
                ) AS max_older_mid
                FROM (
                    SELECT $key, mid, date FROM $messages WHERE mid > 0 AND date > 0
                    UNION ALL
                    SELECT $key, mid, date FROM $media WHERE mid > 0 AND date > 0
                )
            ) WHERE mid < max_older_mid
            """
        )
        replaceWithHoles(media, mediaHoles, "$key, type")
        replaceWithHoles(messages, messageHoles, key)
        execute("DROP TABLE temp.inu_misplaced")
    }

    fun readKv(db: SQLiteDatabase, key: String): String? {
        val cursor = db.queryFinalized("select value from inu_kv where key = ?", key);
        try {
            if (!cursor.next()) {
                return null;
            }
            return cursor.stringValue(0);
        } finally {
            cursor.dispose();
        }
    }

    fun writeKv(db: SQLiteDatabase, key: String, value: String): Unit {
        val query = db.executeFast("INSERT OR REPLACE INTO inu_kv VALUES(?, ?)");
        query.bindString(1, key)
        query.bindString(2, value)
        query.step()
        query.dispose()
    }
}