package aiagent.app

import aiagent.agent.memory.ChatTurn
import aiagent.agent.memory.ConversationHead
import aiagent.agent.memory.ConversationLog
import aiagent.agent.memory.ConversationMemory
import aiagent.agent.memory.FACT_DIMENSION
import aiagent.agent.memory.FACT_DUPLICATE_DISTANCE
import aiagent.agent.memory.FACT_MATCH_DISTANCE
import aiagent.agent.memory.LastingFacts
import aiagent.agent.memory.ProjectMemory
import aiagent.agent.memory.LoggingConversationMemory
import aiagent.agent.memory.MAX_FACTS
import aiagent.agent.memory.NoConversationMemory
import aiagent.agent.memory.embedFact
import java.util.Locale
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.slf4j.LoggerFactory
import java.security.MessageDigest

/**
 * Rozmowy w PostgreSQL. Hasło nie wchodzi do adresu JDBC i nie jest logowane.
 */
fun conversationMemory(env: (String) -> String?): ConversationMemory {
    val url = env("DATABASE_URL")?.trim().orEmpty()
    if (url.isEmpty()) return NoConversationMemory
    val user = env("DATABASE_USER")?.trim().orEmpty().ifEmpty { "aiagent" }
    val password = env("DATABASE_PASSWORD").orEmpty()
    val database = PostgresConversationLog(url, user, password)
    return LoggingConversationMemory(
        storeId = "postgres",
        log = database,
        facts = PostgresLastingFacts(database.pool),
        projects = PostgresProjectMemory(database.pool),
    )
}

internal fun conversationKey(header: String?, turns: List<ChatTurn>): String {
    val explicit = header?.trim().orEmpty()
    if (explicit.isNotEmpty() && explicit.length <= 80 && explicit.all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
        return explicit
    }
    val first = turns.firstOrNull { it.role.equals("user", ignoreCase = true) }?.content?.trim().orEmpty()
    if (first.isEmpty()) return "default"
    val digest = MessageDigest.getInstance("SHA-256").digest(first.toByteArray(Charsets.UTF_8))
    return digest.joinToString(separator = "") { byte -> "%02x".format(byte) }.take(32)
}

class PostgresConversationLog(
    jdbcUrl: String,
    username: String,
    password: String,
) : ConversationLog {
    internal val pool: HikariDataSource = HikariDataSource(
        HikariConfig().apply {
            this.jdbcUrl = jdbcUrl
            this.username = username
            this.password = password
            maximumPoolSize = 4
            connectionTimeout = 5_000
        },
    )

    init {
        var ready = false
        var attempt = 0
        var last: Exception? = null
        while (attempt < CONNECT_ATTEMPTS && !ready) {
            try {
                migrate()
                ready = true
            } catch (error: Exception) {
                last = error
                attempt += 1
                if (attempt < CONNECT_ATTEMPTS) Thread.sleep(2_000)
            }
        }
        if (!ready) {
            log.error("Pamięć rozmów nie wstała ({})", last?.javaClass?.simpleName)
            pool.close()
            throw IllegalStateException("Pamięć rozmów nie wstała")
        }
        log.info("Pamięć rozmów jest włączona")
    }

    override fun loadTurns(conversationId: String): List<ChatTurn> = pool.connection.use { connection ->
        connection.prepareStatement(
            "SELECT role, content FROM chat_turn WHERE conversation_id = ? ORDER BY position",
        ).use { statement ->
            statement.setString(1, conversationId)
            statement.executeQuery().use { rows ->
                val turns = mutableListOf<ChatTurn>()
                while (rows.next()) {
                    turns += ChatTurn(rows.getString(1), rows.getString(2))
                }
                turns
            }
        }
    }

    override fun appendTurns(conversationId: String, turns: List<ChatTurn>) {
        if (turns.isEmpty()) return
        pool.connection.use { connection ->
            connection.autoCommit = false
            try {
                connection.prepareStatement(
                    "INSERT INTO conversation (id) VALUES (?) ON CONFLICT (id) DO NOTHING",
                ).use { insert ->
                    insert.setString(1, conversationId)
                    insert.executeUpdate()
                }
                connection.prepareStatement(
                    "SELECT id FROM conversation WHERE id = ? FOR UPDATE",
                ).use { lock ->
                    lock.setString(1, conversationId)
                    lock.executeQuery().use { it.next() }
                }
                val next = connection.prepareStatement(
                    "SELECT COALESCE(MAX(position), 0) FROM chat_turn WHERE conversation_id = ?",
                ).use { max ->
                    max.setString(1, conversationId)
                    max.executeQuery().use { rows ->
                        rows.next()
                        rows.getInt(1)
                    }
                }
                connection.prepareStatement(
                    "INSERT INTO chat_turn (conversation_id, position, role, content) VALUES (?, ?, ?, ?)",
                ).use { insert ->
                    turns.forEachIndexed { index, turn ->
                        insert.setString(1, conversationId)
                        insert.setInt(2, next + index + 1)
                        insert.setString(3, turn.role)
                        insert.setString(4, turn.content)
                        insert.addBatch()
                    }
                    insert.executeBatch()
                }
                connection.prepareStatement(
                    "UPDATE conversation SET updated_at = now() WHERE id = ?",
                ).use { touch ->
                    touch.setString(1, conversationId)
                    touch.executeUpdate()
                }
                connection.commit()
            } catch (error: Exception) {
                connection.rollback()
                throw error
            }
        }
    }

    override fun listHeads(): List<ConversationHead> = pool.connection.use { connection ->
        connection.prepareStatement(
            """
            SELECT c.id, c.summary,
                   COALESCE((
                     SELECT t.content FROM chat_turn t
                     WHERE t.conversation_id = c.id AND lower(t.role) = 'user'
                     ORDER BY t.position
                     LIMIT 1
                   ), '')
            FROM conversation c
            ORDER BY c.updated_at DESC, c.id
            """.trimIndent(),
        ).use { statement ->
            statement.executeQuery().use { rows ->
                val heads = mutableListOf<ConversationHead>()
                while (rows.next()) {
                    heads += ConversationHead(
                        rows.getString(1),
                        rows.getString(2).orEmpty(),
                        rows.getString(3).orEmpty(),
                    )
                }
                heads
            }
        }
    }

    override fun writeSummary(conversationId: String, summary: String) {
        pool.connection.use { connection ->
            connection.prepareStatement(
                """
                INSERT INTO conversation (id, summary) VALUES (?, ?)
                ON CONFLICT (id) DO UPDATE SET summary = EXCLUDED.summary, updated_at = now()
                """.trimIndent(),
            ).use { statement ->
                statement.setString(1, conversationId)
                statement.setString(2, summary)
                statement.executeUpdate()
            }
        }
    }

    private fun migrate() {
        pool.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("CREATE EXTENSION IF NOT EXISTS vector")
                statement.execute(
                    """
                    CREATE TABLE IF NOT EXISTS conversation (
                        id TEXT PRIMARY KEY,
                        summary TEXT NOT NULL DEFAULT '',
                        updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
                    )
                    """.trimIndent(),
                )
                statement.execute(
                    """
                    CREATE TABLE IF NOT EXISTS chat_turn (
                        conversation_id TEXT NOT NULL REFERENCES conversation (id),
                        position INTEGER NOT NULL,
                        role TEXT NOT NULL,
                        content TEXT NOT NULL,
                        PRIMARY KEY (conversation_id, position)
                    )
                    """.trimIndent(),
                )
                statement.execute(
                    """
                    CREATE TABLE IF NOT EXISTS lasting_fact (
                        id BIGSERIAL PRIMARY KEY,
                        body TEXT NOT NULL,
                        embedding vector($FACT_DIMENSION) NOT NULL,
                        created_at TIMESTAMPTZ NOT NULL DEFAULT now()
                    )
                    """.trimIndent(),
                )
                statement.execute(
                    """
                    CREATE INDEX IF NOT EXISTS lasting_fact_embedding_hnsw
                    ON lasting_fact USING hnsw (embedding vector_cosine_ops)
                    """.trimIndent(),
                )
                statement.execute(
                    """
                    CREATE TABLE IF NOT EXISTS project_fact (
                        project TEXT NOT NULL,
                        body TEXT NOT NULL,
                        created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                        PRIMARY KEY (project, body)
                    )
                    """.trimIndent(),
                )
            }
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(PostgresConversationLog::class.java)
        private const val CONNECT_ATTEMPTS: Int = 15
    }
}

/** Fakty jednego projektu. Osobna tabela, bez rozmowy i bez trwałej wiedzy ogólnej. */
class PostgresProjectMemory(
    private val pool: HikariDataSource,
) : ProjectMemory {
    override fun remember(project: String, fact: String) {
        pool.connection.use { connection ->
            connection.prepareStatement(
                """
                INSERT INTO project_fact (project, body) VALUES (?, ?)
                ON CONFLICT (project, body) DO NOTHING
                """.trimIndent(),
            ).use { statement ->
                statement.setString(1, project)
                statement.setString(2, fact)
                statement.executeUpdate()
            }
        }
    }

    override fun factsFor(project: String): List<String> = pool.connection.use { connection ->
        connection.prepareStatement(
            "SELECT body FROM project_fact WHERE project = ? ORDER BY created_at, body",
        ).use { statement ->
            statement.setString(1, project)
            statement.executeQuery().use { rows ->
                val facts = mutableListOf<String>()
                while (rows.next()) facts += rows.getString(1)
                facts
            }
        }
    }
}

class PostgresLastingFacts(
    private val pool: HikariDataSource,
) : LastingFacts {
    override fun remember(fact: String) {
        val literal = embedFact(fact).toVectorLiteral()
        pool.connection.use { connection ->
            connection.autoCommit = false
            try {
                val duplicate = connection.prepareStatement(
                    """
                    SELECT (embedding <=> CAST(? AS vector)) AS distance
                    FROM lasting_fact
                    ORDER BY embedding <=> CAST(? AS vector)
                    LIMIT 1
                    """.trimIndent(),
                ).use { statement ->
                    statement.setString(1, literal)
                    statement.setString(2, literal)
                    statement.executeQuery().use { rows ->
                        rows.next() && rows.getFloat(1) <= FACT_DUPLICATE_DISTANCE
                    }
                }
                if (!duplicate) {
                    connection.prepareStatement(
                        "INSERT INTO lasting_fact (body, embedding) VALUES (?, CAST(? AS vector))",
                    ).use { statement ->
                        statement.setString(1, fact)
                        statement.setString(2, literal)
                        statement.executeUpdate()
                    }
                }
                connection.commit()
            } catch (error: Exception) {
                connection.rollback()
                throw error
            }
        }
    }

    override fun matching(query: String): List<String> {
        if (query.isBlank()) return emptyList()
        val literal = embedFact(query).toVectorLiteral()
        return pool.connection.use { connection ->
            connection.prepareStatement(
                """
                SELECT body
                FROM lasting_fact
                WHERE (embedding <=> CAST(? AS vector)) <= ?
                ORDER BY embedding <=> CAST(? AS vector)
                LIMIT ?
                """.trimIndent(),
            ).use { statement ->
                statement.setString(1, literal)
                statement.setFloat(2, FACT_MATCH_DISTANCE)
                statement.setString(3, literal)
                statement.setInt(4, MAX_FACTS)
                statement.executeQuery().use { rows ->
                    val facts = mutableListOf<String>()
                    while (rows.next()) facts += rows.getString(1)
                    facts
                }
            }
        }
    }
}

private fun FloatArray.toVectorLiteral(): String =
    joinToString(prefix = "[", postfix = "]", separator = ",") { value ->
        String.format(Locale.US, "%.6f", value)
    }
