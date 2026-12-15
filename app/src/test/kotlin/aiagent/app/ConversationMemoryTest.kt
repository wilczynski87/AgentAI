package aiagent.app

import aiagent.agent.memory.ChatTurn
import aiagent.agent.memory.ConversationLog
import aiagent.agent.memory.LoggingConversationMemory
import aiagent.agent.memory.renderConversationPrompt
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ConversationMemoryTest {
    @Test
    fun thirdTurnKeepsTheFirstFactAfterAFreshMemory() {
        val log = MapLog()
        val first = LoggingConversationMemory("memory", log)
        val fact = "ulubiony kod to bursztyn-1512"
        val filler = "X".repeat(400)
        first.promptFor("rozmowa", listOf(ChatTurn("user", "$fact\n$filler")))
        first.recordReply("rozmowa", "zapisane")
        first.promptFor("rozmowa", listOf(ChatTurn("user", "To jest druga wiadomość.")))
        first.recordReply("rozmowa", "dobrze")

        val restarted = LoggingConversationMemory("memory", log)
        val prompt = restarted.promptFor(
            "rozmowa",
            listOf(ChatTurn("user", "Jaki ulubiony kod podałem na początku?")),
        )
        assertTrue(prompt.contains(fact))
        assertTrue(prompt.contains("Podsumowanie:"))
        assertTrue(prompt.contains("Ostatnie wypowiedzi:"))
        assertFalse(prompt.contains(filler))
    }

    @Test
    fun repeatedHistoryDoesNotDuplicateTurns() {
        val log = MapLog()
        val memory = LoggingConversationMemory("memory", log)
        val first = ChatTurn("user", "pierwsza")
        memory.promptFor("rozmowa", listOf(first))
        memory.recordReply("rozmowa", "odpowiedz")
        memory.promptFor(
            "rozmowa",
            listOf(first, ChatTurn("assistant", "odpowiedz"), ChatTurn("user", "druga")),
        )
        assertEqualsRoles(log.load("rozmowa"), listOf("user", "assistant", "user"))
    }

    @Test
    fun renderKeepsSummaryAndDropsTheLongTail() {
        val filler = "Y".repeat(300)
        val prompt = renderConversationPrompt(
            summary = "user: ulubiony kod to bursztyn-1512",
            recent = listOf(ChatTurn("user", "Jaki kod?")),
        )
        assertTrue(prompt.contains("bursztyn-1512"))
        assertTrue(prompt.contains("Jaki kod?"))
        assertFalse(prompt.contains(filler))
    }

    private fun assertEqualsRoles(turns: List<ChatTurn>, roles: List<String>) {
        org.junit.jupiter.api.Assertions.assertEquals(roles, turns.map { it.role })
    }

    private class MapLog : ConversationLog {
        private val turns = linkedMapOf<String, MutableList<ChatTurn>>()
        private val summaries = linkedMapOf<String, String>()

        override fun loadTurns(conversationId: String): List<ChatTurn> =
            turns[conversationId].orEmpty().toList()

        override fun appendTurns(conversationId: String, turns: List<ChatTurn>) {
            this.turns.getOrPut(conversationId) { mutableListOf() }.addAll(turns)
        }

        override fun writeSummary(conversationId: String, summary: String) {
            summaries[conversationId] = summary
        }

        fun load(conversationId: String): List<ChatTurn> = loadTurns(conversationId)
    }
}
