package aiagent.app

import aiagent.agent.memory.ChatTurn
import aiagent.agent.memory.ConversationLog
import aiagent.agent.memory.InMemoryLastingFacts
import aiagent.agent.memory.InMemoryProjectMemory
import aiagent.agent.memory.LoggingConversationMemory
import aiagent.agent.memory.answersFromLastingFacts
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProjectMemoryTest {
    @Test
    fun aLaterConversationSeesOnlyThatProjectsFact() {
        val projects = InMemoryProjectMemory()
        val lasting = InMemoryLastingFacts()
        val historyA = MapLog()
        val historyB = MapLog()
        val historyLater = MapLog()
        val first = LoggingConversationMemory("memory", historyA, lasting, projects)
        first.promptFor(
            "rozmowa-latarnia",
            listOf(ChatTurn("user", "W projekcie latarnia zapamiętaj: ulubiony kolor to bursztyn-4418.")),
        )
        LoggingConversationMemory("memory", historyB, lasting, projects).promptFor(
            "rozmowa-keja",
            listOf(ChatTurn("user", "W projekcie keja zapamiętaj: ulubiony kolor to fala-2290.")),
        )

        val prompt = LoggingConversationMemory("memory", historyLater, lasting, projects).promptFor(
            "nowa-latarnia",
            listOf(ChatTurn("user", "W projekcie latarnia jaki jest ulubiony kolor?")),
        )

        assertTrue(prompt.contains("Wiedza projektu latarnia:"))
        assertTrue(prompt.contains("bursztyn-4418"))
        assertFalse(prompt.contains("fala-2290"))
        assertFalse(prompt.contains("Wiedza projektu keja:"))
        assertTrue(answersFromLastingFacts(prompt))
        assertFalse(historyLater.load("nowa-latarnia").any { turn -> turn.content.contains("bursztyn-4418") })
        assertTrue(lasting.matching("jaki jest ulubiony kolor").isEmpty())
        assertTrue(projects.factsFor("keja").single().contains("fala-2290"))
        assertFalse(projects.factsFor("latarnia").any { fact -> fact.contains("fala-2290") })
    }

    private class MapLog : ConversationLog {
        private val turns = linkedMapOf<String, MutableList<ChatTurn>>()

        override fun loadTurns(conversationId: String): List<ChatTurn> =
            turns[conversationId].orEmpty().toList()

        override fun appendTurns(conversationId: String, turns: List<ChatTurn>) {
            this.turns.getOrPut(conversationId) { mutableListOf() }.addAll(turns)
        }

        override fun writeSummary(conversationId: String, summary: String) = Unit

        fun load(conversationId: String): List<ChatTurn> = loadTurns(conversationId)
    }
}
