package aiagent.app

import ai.koog.agents.core.tools.ToolRegistry
import aiagent.agent.MainAgent
import aiagent.agent.mcp.FetchFailed
import aiagent.agent.mcp.FetchTools
import aiagent.agent.mcp.PageFetcher
import aiagent.agent.mcp.PendingFetches
import aiagent.core.permission.PermissionLevel
import aiagent.core.task.TaskState
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FetchToolTest {
    @Test
    fun onlyTheApprovedFetchRunsAndReturnsPageText() = testApplication {
        val ran = mutableListOf<String>()
        val board = InMemoryTaskBoard()
        val fetches = fetches(board, PageFetcher { url ->
            ran += url
            "Example Domain"
        })
        application { module(agent = MainAgent { "nieużyte" }, board = board, fetches = fetches) }

        fetches.stage("https://example.com")
        fetches.stage("https://example.org")
        assertTrue(ran.isEmpty())

        val pending = board.list()
        val approved = pending.single { it.operation == "Pobranie: https://example.com" }
        val waiting = pending.single { it.operation == "Pobranie: https://example.org" }
        assertEquals(TaskState.PENDING_APPROVAL, approved.state)
        assertEquals(PermissionLevel.READ, approved.requiredPermission)
        assertNull(approved.output)
        assertNull(waiting.output)
        val page = client.get("/approvals").bodyAsText().substringBefore("<h2>Rozstrzygnięte</h2>")
        assertTrue(page.contains("Pobranie: https://example.com"))
        assertTrue(page.contains("Pobranie: https://example.org"))

        val response = client.post("/api/approvals/${approved.id}/approve")
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(listOf("https://example.com"), ran)
        assertEquals("Example Domain", board.list().single { it.id == approved.id }.output)
        assertTrue(response.bodyAsText().contains("Example Domain"))
        val left = board.list().single { it.id == waiting.id }
        assertEquals(TaskState.PENDING_APPROVAL, left.state)
        assertNull(left.output)
    }

    @Test
    fun denyDoesNotFetch() = testApplication {
        val ran = mutableListOf<String>()
        val board = InMemoryTaskBoard()
        val fetches = fetches(board, PageFetcher { url ->
            ran += url
            "Example Domain"
        })
        application { module(agent = MainAgent { "nieużyte" }, board = board, fetches = fetches) }
        fetches.stage("https://example.com")
        val denied = client.post("/api/approvals/${board.list().single().id}/deny")
        assertEquals(HttpStatusCode.OK, denied.status)
        assertTrue(ran.isEmpty())
        assertEquals(TaskState.DENIED, board.list().single().state)
        assertNull(board.list().single().output)
    }

    @Test
    fun failedFetchLeavesTheApprovalPending() = testApplication {
        var calls = 0
        val board = InMemoryTaskBoard()
        val fetches = fetches(board, PageFetcher {
            calls += 1
            throw FetchFailed()
        })
        application { module(agent = MainAgent { "nieużyte" }, board = board, fetches = fetches) }
        fetches.stage("https://example.com")
        val failed = client.post("/api/approvals/${board.list().single().id}/approve")
        assertEquals(HttpStatusCode.InternalServerError, failed.status)
        val body = failed.bodyAsText()
        assertTrue(body.contains("Nie udało się pobrać strony."))
        assertFalse(body.contains("example.com"))
        assertEquals(1, calls)
        assertEquals(TaskState.PENDING_APPROVAL, board.list().single().state)
        assertNull(board.list().single().output)
    }

    @Test
    fun badUrlAndMissingServerCreateNoApproval() {
        val board = InMemoryTaskBoard()
        val ran = mutableListOf<String>()
        val fetches = fetches(board, PageFetcher { url ->
            ran += url
            "x"
        })
        assertTrue(fetches.stage("notafile").startsWith("Odmowa:"))
        assertTrue(fetches.stage("  ").startsWith("Odmowa:"))
        assertTrue(fetches.stage("file:///etc/passwd").startsWith("Odmowa:"))
        assertTrue(board.list().isEmpty())
        assertTrue(ran.isEmpty())

        val missing = PendingFetches(fetcher = null, approvals = board.asFetchApprovalSink())
        assertTrue(missing.stage("https://example.com").startsWith("Odmowa:"))
        assertTrue(board.list().isEmpty())
    }

    @Test
    fun registryExposesFetchUrl() {
        val fetches = PendingFetches(fetcher = null, approvals = InMemoryTaskBoard().asFetchApprovalSink())
        val registry = ToolRegistry { tools(FetchTools(fetches)) }
        assertEquals("fetch_url", registry.getTool("fetch_url").name)
    }

    private fun fetches(board: InMemoryTaskBoard, fetcher: PageFetcher): PendingFetches =
        PendingFetches(
            fetcher = fetcher,
            approvals = board.asFetchApprovalSink(),
            onOutput = { id, output -> board.recordOutput(id, output) },
        )
}
