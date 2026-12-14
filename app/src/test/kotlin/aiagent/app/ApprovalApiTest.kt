package aiagent.app

import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ApprovalApiTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun pageShowsSeededExampleAndApproveRemovesItFromPending() = testApplication {
        application { module(agent = aiagent.agent.MainAgent { _ -> "nieużyte" }) }
        val before = client.get("/approvals")
        assertEquals(HttpStatusCode.OK, before.status)
        val html = before.bodyAsText()
        assertTrue(html.contains(InMemoryTaskBoard.EXAMPLE_OPERATION))
        assertTrue(html.contains("Zatwierdź"))
        assertTrue(html.contains("Odrzuć"))

        val decision = client.post("/approvals/${InMemoryTaskBoard.EXAMPLE_ID}/approve")
        assertEquals(HttpStatusCode.Found, decision.status)

        val after = client.get("/approvals").bodyAsText()
        assertTrue(after.contains("zatwierdzone"))
        assertFalse(after.contains("action=\"/approvals/${InMemoryTaskBoard.EXAMPLE_ID}/approve\""))
    }

    @Test
    fun apiRecordsPendingApprovalThatThePageLists() = testApplication {
        val board = InMemoryTaskBoard()
        application { module(agent = aiagent.agent.MainAgent { _ -> "nieużyte" }, board = board) }

        val created = client.post("/api/approvals") {
            contentType(ContentType.Application.Json)
            setBody("""{"operation":"Zapis pliku raport.txt","requiredPermission":"WRITE","requestedBy":"agent.main"}""")
        }
        assertEquals(HttpStatusCode.Created, created.status)
        val task = json.decodeFromString<ApprovalResponse>(created.bodyAsText())
        assertEquals("PENDING_APPROVAL", task.state)
        assertEquals("WRITE", task.requiredPermission)
        assertEquals("Zapis pliku raport.txt", task.operation)

        val page = client.get("/approvals").bodyAsText()
        assertTrue(page.contains("Zapis pliku raport.txt"))
        assertTrue(page.contains("/approvals/${task.id}/deny"))

        val denied = client.post("/api/approvals/${task.id}/deny")
        assertEquals(HttpStatusCode.OK, denied.status)
        assertEquals("DENIED", json.decodeFromString<ApprovalResponse>(denied.bodyAsText()).state)

        val listed = json.decodeFromString<ApprovalListResponse>(client.get("/api/approvals").bodyAsText())
        assertEquals("DENIED", listed.approvals.single().state)
    }
}
