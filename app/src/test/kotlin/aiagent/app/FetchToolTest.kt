package aiagent.app

import ai.koog.agents.core.tools.ToolRegistry
import aiagent.agent.mcp.FetchFailed
import aiagent.agent.mcp.FetchTools
import aiagent.agent.mcp.PageFetcher
import aiagent.agent.mcp.PendingFetches
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FetchToolTest {
    @Test
    fun aPageIsFetchedWithoutAnApproval() {
        val ran = mutableListOf<String>()
        val board = InMemoryTaskBoard()
        val fetches = fetches(board, PageFetcher { url ->
            ran += url
            "Example Domain"
        })
        val first = runBlocking { fetches.resolve("https://example.com") }
        val second = runBlocking { fetches.resolve("https://example.org") }
        assertEquals("Example Domain", first)
        assertEquals("Example Domain", second)
        assertEquals(listOf("https://example.com", "https://example.org"), ran)
        assertTrue(board.list().isEmpty())
    }

    @Test
    fun failedFetchReturnsTheFailureAndCreatesNoApproval() {
        var calls = 0
        val board = InMemoryTaskBoard()
        val fetches = fetches(board, PageFetcher {
            calls += 1
            throw FetchFailed()
        })
        val text = runBlocking { fetches.resolve("https://example.com") }
        assertEquals("Nie udało się pobrać strony.", text)
        assertEquals(1, calls)
        assertTrue(board.list().isEmpty())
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
