package aiagent.app

import aiagent.agent.KoogMainAgent
import aiagent.agent.approval.ApprovalRecorder
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.mcp.BrowserSession
import aiagent.agent.mcp.PageFetcher
import aiagent.agent.mcp.PendingBrowser
import aiagent.agent.mcp.PendingFetches
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.mcp.isBrowserTask
import aiagent.agent.subagent.CodingAgent
import aiagent.agent.subagent.KoogResearchAgent
import aiagent.agent.subagent.ResearchAgent
import aiagent.agent.subagent.SystemAgent
import aiagent.agent.subagent.isResearchTask
import aiagent.core.permission.PermissionLevel
import aiagent.core.task.TaskState
import io.ktor.client.request.post
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BrowserToolTest {
    @Test
    fun plainExampleComReadStaysOnTheFetchTool() {
        val fetched = mutableListOf<String>()
        val browser = CountingBrowser()
        val board = InMemoryTaskBoard()
        val fetches = PendingFetches(
            fetcher = PageFetcher { url ->
                fetched += url
                "Example Domain"
            },
            approvals = board.asFetchApprovalSink(),
        )
        val tabs = PendingBrowser(browser, board.asBrowserApprovalSink())
        val task = "Co jest na stronie https://example.com?"
        val agent = agent(
            research = KoogResearchAgent(UnusedRouter(), fetches),
            fetches = fetches,
            browser = tabs,
        )
        val reply = runBlocking { agent.reply(task) }
        assertFalse(isBrowserTask(task))
        assertTrue(isResearchTask(task))
        assertTrue(reply.contains("http://localhost:8080/approvals"))
        assertFalse(reply.contains("Example Domain"))
        assertTrue(fetched.isEmpty())
        assertTrue(browser.opens.isEmpty())
        assertTrue(browser.clicks.isEmpty())
        val pending = board.list().single()
        assertEquals("Pobranie: https://example.com", pending.operation)
        assertEquals(TaskState.PENDING_APPROVAL, pending.state)
    }

    @Test
    fun approvedOpenReturnsTheTitleAndAnUnapprovedClickDoesNotRun() = testApplication {
        val browser = CountingBrowser()
        val board = InMemoryTaskBoard()
        val tabs = PendingBrowser(
            session = browser,
            approvals = board.asBrowserApprovalSink(),
            onOutput = { id, output -> board.recordOutput(id, output) },
        )
        val agent = agent(
            research = object : ResearchAgent {
                override suspend fun handle(task: String): String = error("research nie jest wołany")
            },
            fetches = PendingFetches(null, unusedSink),
            browser = tabs,
            results = board.asOperationResults(),
        )
        application { module(agent = agent, board = board, browser = tabs) }

        assertTrue(isBrowserTask("Otwórz w przeglądarce: https://example.com"))
        assertFalse(isResearchTask("Otwórz w przeglądarce: https://example.com"))
        val opened = runBlocking { agent.reply("Otwórz w przeglądarce: https://example.com") }
        assertTrue(opened.contains("http://localhost:8080/approvals"))
        assertFalse(opened.contains("Example Domain"))
        assertTrue(browser.opens.isEmpty())
        val open = board.list().single()
        assertEquals(TaskState.PENDING_APPROVAL, open.state)
        assertEquals(PermissionLevel.READ, open.requiredPermission)
        assertEquals("Przeglądarka: https://example.com", open.operation)
        assertNull(open.output)

        val clicked = runBlocking { agent.reply("Kliknij w przeglądarce: Example Domain") }
        assertTrue(clicked.contains("http://localhost:8080/approvals"))
        assertTrue(browser.clicks.isEmpty())
        assertTrue(browser.opens.isEmpty())
        val click = board.list().single { it.operation.startsWith("Kliknięcie:") }
        assertEquals(TaskState.PENDING_APPROVAL, click.state)
        assertNull(click.output)

        val approved = client.post("/api/approvals/${open.id}/approve")
        assertEquals(HttpStatusCode.OK, approved.status)
        assertEquals(listOf("https://example.com"), browser.opens)
        assertTrue(browser.clicks.isEmpty())
        assertEquals(TaskState.PENDING_APPROVAL, board.list().single { it.id == click.id }.state)

        val second = runBlocking { agent.reply("Podaj tytuł.") }
        assertTrue(second.contains("Example Domain"))
        assertEquals(listOf("https://example.com"), browser.opens)
        assertTrue(browser.clicks.isEmpty())
        assertNull(board.list().single { it.id == click.id }.output)
    }

    @Test
    fun missingBrowserDoesNotCreateAnApproval() {
        val board = InMemoryTaskBoard()
        val tabs = PendingBrowser(null, board.asBrowserApprovalSink())
        val reply = tabs.handle("Otwórz w przeglądarce: https://example.com")
        assertTrue(reply.startsWith("Odmowa:"))
        assertTrue(board.list().isEmpty())
    }

    private fun agent(
        research: ResearchAgent,
        fetches: PendingFetches,
        browser: PendingBrowser,
        results: aiagent.agent.approval.OperationResults = aiagent.agent.approval.NoApprovedResults,
    ): KoogMainAgent = KoogMainAgent(
        router = UnusedRouter(),
        approvals = ApprovalRecorder {},
        files = LocalFilesystem(Path.of("."), unusedSink),
        commands = PendingShellCommands(null, unusedSink),
        fetches = fetches,
        results = results,
        coding = object : CodingAgent {
            override suspend fun handle(task: String): String = "nie-kod"
        },
        research = research,
        system = object : SystemAgent {
            override suspend fun handle(task: String): String = "nie-system"
        },
        browser = browser,
    )

    private val unusedSink = aiagent.agent.filesystem.WriteApprovalSink { "unused" }

    private class CountingBrowser : BrowserSession {
        val opens = mutableListOf<String>()
        val clicks = mutableListOf<String>()

        override suspend fun open(url: String): String {
            opens += url
            return "- Page Title: Example Domain"
        }

        override suspend fun click(target: String): String {
            clicks += target
            return "clicked"
        }
    }

    private class UnusedRouter : aiagent.agent.router.ModelRouter {
        override val providerName: String = "unused"
        override val modelId: String = "unused"
        override val startupNote: String? = null
        override fun executor(): ai.koog.prompt.executor.model.PromptExecutor = error("model nie jest wołany")
        override fun model(): ai.koog.prompt.llm.LLModel = error("model nie jest wołany")
    }
}
