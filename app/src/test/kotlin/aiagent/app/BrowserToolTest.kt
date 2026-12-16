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
        assertTrue(reply.contains("Example Domain"))
        assertFalse(reply.contains("http://localhost:8080/approvals"))
        assertEquals(listOf("https://example.com"), fetched)
        assertTrue(browser.opens.isEmpty())
        assertTrue(browser.clicks.isEmpty())
        assertTrue(board.list().isEmpty())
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
        assertTrue(opened.contains("Example Domain"))
        assertFalse(opened.contains("http://localhost:8080/approvals"))
        assertEquals(listOf("https://example.com"), browser.opens)
        assertTrue(board.list().isEmpty())

        val clicked = runBlocking { agent.reply("Kliknij w przeglądarce: Example Domain") }
        assertEquals(listOf("Example Domain"), browser.clicks)
        assertEquals(listOf("https://example.com"), browser.opens)
        assertTrue(board.list().isEmpty())
    }

    @Test
    fun missingBrowserDoesNotCreateAnApproval() {
        val board = InMemoryTaskBoard()
        val tabs = PendingBrowser(null, board.asBrowserApprovalSink())
        val reply = runBlocking { tabs.handle("Otwórz w przeglądarce: https://example.com") }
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
