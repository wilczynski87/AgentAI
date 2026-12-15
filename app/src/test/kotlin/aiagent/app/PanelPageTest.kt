package aiagent.app

import aiagent.agent.MainAgent
import aiagent.agent.schedule.ReminderScheduler
import aiagent.core.permission.PermissionLevel
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PanelPageTest {
    @Test
    fun panelListsTheThreeAgents() = testApplication {
        val now = Instant.parse("2026-12-15T12:00:00Z")
        val scheduler = ReminderScheduler(clock = { now })
        scheduler.stage("rozmowa-panel", 2, "latarnia-panel")
        val board = InMemoryTaskBoard()
        board.submit("Zapis pliku notatka.txt", PermissionLevel.WRITE, "agent.main")
        application {
            module(
                agent = MainAgent { "nieużyte" },
                board = board,
                reminders = scheduler,
            )
        }

        val response = client.get("/panel")
        assertEquals(HttpStatusCode.OK, response.status)
        val page = response.bodyAsText()
        assertTrue(page.contains("Agent kodu"))
        assertTrue(page.contains("coding"))
        assertTrue(page.contains("Agent informacji"))
        assertTrue(page.contains("research"))
        assertTrue(page.contains("Agent systemu"))
        assertTrue(page.contains("system"))
        assertTrue(page.contains("Zapis pliku notatka.txt"))
        assertTrue(page.contains("zapis"))
        assertTrue(page.contains("latarnia-panel"))
        assertTrue(page.contains("Czeka."))
        assertTrue(page.contains("Open WebUI"))
        assertFalse(page.contains("Brak przypomnienia."))
    }
}
