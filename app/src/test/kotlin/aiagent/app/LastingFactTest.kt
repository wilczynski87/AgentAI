package aiagent.app

import aiagent.agent.memory.ChatTurn
import aiagent.agent.memory.ConversationLog
import aiagent.agent.memory.InMemoryLastingFacts
import aiagent.agent.memory.LoggingConversationMemory
import aiagent.agent.memory.answersFromLastingFacts
import aiagent.agent.memory.cosineDistance
import aiagent.agent.memory.embedFact
import aiagent.agent.memory.lastingFactsFrom
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LastingFactTest {
    @Test
    fun aFactSavedInOneConversationAnswersAnother() {
        val facts = InMemoryLastingFacts()
        val historyA = MapLog()
        val historyB = MapLog()
        LoggingConversationMemory("memory", historyA, facts)
            .promptFor("rozmowa-a", listOf(ChatTurn("user", "Zapamiętaj na stałe: ulubiony metal to osm-9921.")))

        val prompt = LoggingConversationMemory("memory", historyB, facts)
            .promptFor("rozmowa-b", listOf(ChatTurn("user", "Jaki jest ulubiony metal?")))

        assertTrue(prompt.contains("osm-9921"))
        assertTrue(prompt.contains("Trwała wiedza:"))
        assertTrue(answersFromLastingFacts(prompt))
        assertFalse(historyB.load("rozmowa-b").any { turn -> turn.content.contains("osm-9921") })
        assertTrue(historyA.load("rozmowa-a").any { turn -> turn.content.contains("osm-9921") })
    }

    @Test
    fun anUnrelatedQuestionDoesNotPullTheFact() {
        val facts = InMemoryLastingFacts()
        val history = MapLog()
        val memory = LoggingConversationMemory("memory", history, facts)
        memory.promptFor("rozmowa-a", listOf(ChatTurn("user", "Zapamiętaj na stałe: ulubiony metal to osm-9921.")))
        val prompt = memory.promptFor("rozmowa-b", listOf(ChatTurn("user", "Jaka jest pogoda dzisiaj?")))
        assertFalse(prompt.contains("osm-9921"))
    }

    @Test
    fun questionsAreNotStoredAsFacts() {
        assertTrue(lastingFactsFrom(ChatTurn("user", "Jaki jest ulubiony metal?")).isEmpty())
        val saved = lastingFactsFrom(ChatTurn("user", "Zapamiętaj na stałe: ulubiony metal to osm-9921."))
        assertTrue(saved.single().contains("osm-9921"))
        assertFalse(saved.single().contains("Zapamiętaj"))
    }

    @Test
    fun matchingQuestionIsCloserThanAnUnrelatedOne() {
        val fact = embedFact("ulubiony metal to osm-9921")
        val related = cosineDistance(fact, embedFact("Jaki jest ulubiony metal?"))
        val unrelated = cosineDistance(fact, embedFact("Jaka jest pogoda dzisiaj?"))
        assertTrue(related < unrelated)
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
