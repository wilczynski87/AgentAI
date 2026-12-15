package aiagent.app

import aiagent.agent.MainAgent
import aiagent.agent.schedule.ReminderScheduler
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.time.Instant
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReminderSchedulerTest {
    @Test
    fun oneReminderFiresIntoTheSameConversationOnly() {
        var now = Instant.parse("2026-12-15T12:00:00Z")
        val scheduler = ReminderScheduler(clock = { now })
        val first = scheduler.stage("rozmowa-a", 1, "latarnia-4420")
        assertTrue(first.contains("czeka"))
        assertFalse(first.contains("Przypomnienie:"))
        assertTrue(scheduler.stage("rozmowa-b", 1, "inne").startsWith("Odmowa:"))
        assertNull(scheduler.claim("rozmowa-a"))

        now = now.plusSeconds(59)
        scheduler.tick()
        assertNull(scheduler.claim("rozmowa-a"))

        now = now.plusSeconds(1)
        assertEquals("Przypomnienie: latarnia-4420", scheduler.claim("rozmowa-a"))
        assertNull(scheduler.claim("rozmowa-b"))
        assertNull(scheduler.claim("rozmowa-a"))
        assertTrue(scheduler.stage("rozmowa-a", 2, "kolejne").contains("czeka"))
    }

    @Test
    fun nextChatSeesTheReminderAfterItIsDue() = testApplication {
        var now = Instant.parse("2026-12-15T12:00:00Z")
        val scheduler = ReminderScheduler(clock = { now })
        var modelCalls = 0
        application {
            module(
                agent = MainAgent {
                    modelCalls += 1
                    "model"
                },
                board = InMemoryTaskBoard(),
                reminders = scheduler,
            )
        }

        val scheduled = client.post("/v1/chat/completions") {
            contentType(ContentType.Application.Json)
            header("X-Conversation-Id", "rozmowa-a")
            setBody(message("Przypomnij za 1 minutę: latarnia-4420"))
        }
        assertEquals(HttpStatusCode.OK, scheduled.status)
        val scheduledText = assistantText(scheduled.bodyAsText())
        assertTrue(scheduledText.contains("czeka"))
        assertFalse(scheduledText.contains("Przypomnienie:"))
        assertEquals(0, modelCalls)

        val early = client.post("/v1/chat/completions") {
            contentType(ContentType.Application.Json)
            header("X-Conversation-Id", "rozmowa-a")
            setBody(message("Czy już?"))
        }
        assertEquals("model", assistantText(early.bodyAsText()))
        assertEquals(1, modelCalls)

        now = now.plusSeconds(60)
        val other = client.post("/v1/chat/completions") {
            contentType(ContentType.Application.Json)
            header("X-Conversation-Id", "rozmowa-b")
            setBody(message("Czy już?"))
        }
        assertEquals("model", assistantText(other.bodyAsText()))
        assertFalse(assistantText(other.bodyAsText()).contains("latarnia-4420"))

        val due = client.post("/v1/chat/completions") {
            contentType(ContentType.Application.Json)
            header("X-Conversation-Id", "rozmowa-a")
            setBody(message("Czy już?"))
        }
        assertEquals(HttpStatusCode.OK, due.status)
        assertEquals("Przypomnienie: latarnia-4420", assistantText(due.bodyAsText()))
        assertEquals(2, modelCalls)
    }

    private fun message(text: String): String =
        """{"model":"agent.main","messages":[{"role":"user","content":${Json.encodeToString(text)}}]}"""

    private fun assistantText(body: String): String =
        Json.decodeFromString<ChatCompletionResponse>(body).choices.single().message.content
}
