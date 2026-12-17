package aiagent.app

import aiagent.agent.MainAgent
import aiagent.agent.memory.ChatTurn
import aiagent.agent.memory.ConversationHead
import aiagent.agent.memory.ConversationLog
import aiagent.agent.memory.LoggingConversationMemory
import aiagent.core.permission.PermissionLevel
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HistoryPageTest {
    @Test
    fun homeListsTopicAgentAndApprovalsAndOpensThatConversation() = testApplication {
        val log = MemoryLog()
        log.appendTurns(
            "rozmowa-kod",
            listOf(
                ChatTurn("user", "Dodaj funkcję w pliku Hello.kt"),
                ChatTurn("assistant", "Szkic funkcji jest gotowy."),
            ),
        )
        log.appendTurns(
            "rozmowa-pytanie",
            listOf(
                ChatTurn("user", "Jaka jest pogoda?"),
                ChatTurn("assistant", "Nie sprawdzam pogody."),
            ),
        )
        val board = InMemoryTaskBoard()
        board.submit(
            "Zapis pliku Hello.kt",
            PermissionLevel.WRITE,
            "agent.main",
            "rozmowa-kod",
        )
        application {
            module(
                agent = MainAgent { "nieużyte" },
                board = board,
                memory = LoggingConversationMemory("memory", log),
            )
        }

        val home = client.get("/")
        assertEquals(HttpStatusCode.OK, home.status)
        val html = home.bodyAsText()
        assertTrue(html.contains("Dodaj funkcję w pliku Hello.kt"))
        assertTrue(html.contains("Agent kodu"))
        assertTrue(html.contains("Zapis pliku Hello.kt"))
        assertTrue(html.contains("czeka"))
        assertTrue(html.contains("Jaka jest pogoda?"))
        assertTrue(html.contains("Agent główny"))
        assertTrue(html.contains("href=\"/conversations/rozmowa-kod\""))
        assertFalse(html.contains("Szkic funkcji jest gotowy."))

        val opened = client.get("/conversations/rozmowa-kod")
        assertEquals(HttpStatusCode.OK, opened.status)
        val detail = opened.bodyAsText()
        assertTrue(detail.contains("Szkic funkcji jest gotowy."))
        assertTrue(detail.contains("Zapis pliku Hello.kt"))
        assertFalse(detail.contains("Nie sprawdzam pogody."))

        val missing = client.get("/conversations/nie-ma")
        assertEquals(HttpStatusCode.NotFound, missing.status)
    }

    private class MemoryLog : ConversationLog {
        private val turns = linkedMapOf<String, MutableList<ChatTurn>>()

        override fun loadTurns(conversationId: String): List<ChatTurn> =
            turns[conversationId].orEmpty().toList()

        override fun appendTurns(conversationId: String, turns: List<ChatTurn>) {
            this.turns.getOrPut(conversationId) { mutableListOf() }.addAll(turns)
        }

        override fun writeSummary(conversationId: String, summary: String) = Unit

        override fun listHeads(): List<ConversationHead> = turns.map { (id, stored) ->
            ConversationHead(
                id = id,
                summary = "",
                firstUser = stored.firstOrNull { it.role == "user" }?.content.orEmpty(),
            )
        }
    }
}
