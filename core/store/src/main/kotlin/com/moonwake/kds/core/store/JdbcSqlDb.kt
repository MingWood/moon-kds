package com.moonwake.kds.core.store

import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet

/**
 * [SqlDb] over JDBC and a SQLite driver on the classpath (xerial sqlite-jdbc). One connection,
 * all calls serialised. Opens in WAL mode with `synchronous=FULL`.
 */
class JdbcSqlDb private constructor(private val conn: Connection) : SqlDb {
    private val lock = Any()
    private var depth = 0

    override fun exec(sql: String, vararg args: Any?) = synchronized(lock) {
        conn.prepareStatement(sql).use { bind(it, args); it.execute() }
        Unit
    }

    override fun <T> query(sql: String, vararg args: Any?, map: (SqlRow) -> T): List<T> = synchronized(lock) {
        conn.prepareStatement(sql).use { st ->
            bind(st, args)
            st.executeQuery().use { rs ->
                val row = Row(rs)
                buildList { while (rs.next()) add(map(row)) }
            }
        }
    }

    override fun <T> transaction(block: () -> T): T = synchronized(lock) {
        if (depth > 0) return block()
        conn.autoCommit = false
        depth++
        try {
            val r = block()
            conn.commit()
            r
        } catch (t: Throwable) {
            runCatching { conn.rollback() }
            throw t
        } finally {
            depth--
            conn.autoCommit = true
        }
    }

    override fun close() = synchronized(lock) { conn.close() }

    private fun bind(st: PreparedStatement, args: Array<out Any?>) {
        args.forEachIndexed { i, a ->
            when (a) {
                null -> st.setObject(i + 1, null)
                is Long -> st.setLong(i + 1, a)
                is Int -> st.setLong(i + 1, a.toLong())
                is String -> st.setString(i + 1, a)
                else -> throw IllegalArgumentException("unsupported SQL arg ${a::class.simpleName}")
            }
        }
    }

    private class Row(private val rs: ResultSet) : SqlRow {
        override fun long(col: Int) = rs.getLong(col + 1)
        override fun string(col: Int): String = rs.getString(col + 1) ?: error("column $col is null")
        override fun stringOrNull(col: Int): String? = rs.getString(col + 1)
    }

    companion object {
        /** Opens (creating if needed) the database file at [path]. */
        fun open(path: String): JdbcSqlDb {
            val c = DriverManager.getConnection("jdbc:sqlite:$path")
            c.createStatement().use { st ->
                st.executeQuery("PRAGMA journal_mode=WAL").use { rs ->
                    check(rs.next() && rs.getString(1).equals("wal", ignoreCase = true)) { "SQLite refused WAL mode" }
                }
                st.execute("PRAGMA synchronous=FULL")
                st.execute("PRAGMA busy_timeout=5000")
            }
            return JdbcSqlDb(c)
        }
    }
}
