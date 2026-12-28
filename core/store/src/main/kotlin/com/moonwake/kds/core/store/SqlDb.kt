package com.moonwake.kds.core.store

/**
 * The smallest SQL surface the event log needs, so the same log code runs on Android
 * (android.database.sqlite) and on the JVM ([JdbcSqlDb]).
 *
 * An implementation must open the database in WAL mode with `synchronous=FULL`, so a
 * committed transaction survives power loss (NFR-REL-03). It must be safe to call from
 * several threads; calls may simply be serialised.
 */
interface SqlDb : AutoCloseable {
    /** Runs a statement that returns no rows. Args bind to `?` placeholders in order. */
    fun exec(sql: String, vararg args: Any?)

    /** Runs a query and maps each row. */
    fun <T> query(sql: String, vararg args: Any?, map: (SqlRow) -> T): List<T>

    /**
     * Runs [block] in one transaction: committed if it returns, rolled back if it throws.
     * A nested call joins the outer transaction.
     */
    fun <T> transaction(block: () -> T): T
}

/** One result row. Columns are 0-based, as in android.database.Cursor. */
interface SqlRow {
    fun long(col: Int): Long
    fun string(col: Int): String
    fun stringOrNull(col: Int): String?
}
