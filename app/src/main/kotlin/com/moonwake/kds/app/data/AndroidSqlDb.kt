package com.moonwake.kds.app.data

import android.database.Cursor
import android.database.sqlite.SQLiteCursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteProgram
import android.os.Build
import com.moonwake.kds.core.store.SqlDb
import com.moonwake.kds.core.store.SqlRow
import java.io.File

/**
 * [SqlDb] on android.database.sqlite, the counterpart of the core's JdbcSqlDb: WAL journal,
 * `synchronous=FULL` (a committed event survives power loss, NFR-REL-03), all calls serialised.
 * Arguments are bound with their real types (Long, String, null), never as text.
 */
class AndroidSqlDb private constructor(private val db: SQLiteDatabase) : SqlDb {
    private val lock = Any()
    private var depth = 0

    override fun exec(sql: String, vararg args: Any?) = synchronized(lock) {
        db.compileStatement(sql).use { st -> bind(st, args); st.execute() }
    }

    override fun <T> query(sql: String, vararg args: Any?, map: (SqlRow) -> T): List<T> = synchronized(lock) {
        val factory = SQLiteDatabase.CursorFactory { _, driver, table, q -> bind(q, args); SQLiteCursor(driver, table, q) }
        db.rawQueryWithFactory(factory, sql, null, "").use { c ->
            val row = Row(c)
            buildList { while (c.moveToNext()) add(map(row)) }
        }
    }

    override fun <T> transaction(block: () -> T): T = synchronized(lock) {
        if (depth > 0) return block()
        db.beginTransaction()
        depth++
        try {
            val r = block()
            db.setTransactionSuccessful()
            r
        } finally {
            depth--
            db.endTransaction() // rolls back unless marked successful
        }
    }

    override fun close() = synchronized(lock) { db.close() }

    private fun bind(p: SQLiteProgram, args: Array<out Any?>) {
        args.forEachIndexed { i, a ->
            when (a) {
                null -> p.bindNull(i + 1)
                is Long -> p.bindLong(i + 1, a)
                is Int -> p.bindLong(i + 1, a.toLong())
                is String -> p.bindString(i + 1, a)
                else -> throw IllegalArgumentException("unsupported SQL arg ${a::class.simpleName}")
            }
        }
    }

    private class Row(private val c: Cursor) : SqlRow {
        override fun long(col: Int) = c.getLong(col)
        override fun string(col: Int): String = c.getString(col) ?: error("column $col is null")
        override fun stringOrNull(col: Int): String? = if (c.isNull(col)) null else c.getString(col)
    }

    companion object {
        fun open(file: File): AndroidSqlDb {
            file.parentFile?.mkdirs()
            val db = if (Build.VERSION.SDK_INT >= 28) {
                SQLiteDatabase.openDatabase(
                    file,
                    SQLiteDatabase.OpenParams.Builder()
                        .addOpenFlags(SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING)
                        .setJournalMode("WAL")
                        .setSynchronousMode("FULL")
                        .build(),
                )
            } else {
                SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING)
                    .also { it.execSQL("PRAGMA synchronous=FULL") }
            }
            db.rawQuery("PRAGMA journal_mode", null).use { c ->
                check(c.moveToFirst() && c.getString(0).equals("wal", ignoreCase = true)) { "SQLite refused WAL mode" }
            }
            // Writes run on the primary connection; read the setting there, inside a transaction.
            db.beginTransaction()
            try {
                db.rawQuery("PRAGMA synchronous", null).use { c ->
                    check(c.moveToFirst() && c.getInt(0) == 2) { "SQLite refused synchronous=FULL (got ${c.getInt(0)})" }
                }
            } finally {
                db.endTransaction()
            }
            return AndroidSqlDb(db)
        }
    }
}
