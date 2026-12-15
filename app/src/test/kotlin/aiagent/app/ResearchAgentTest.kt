package aiagent.app

import aiagent.agent.KoogMainAgent
import aiagent.agent.approval.ApprovalRecorder
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.mcp.PageFetcher
import aiagent.agent.mcp.PendingFetches
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.router.ModelRouter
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

class ResearchAgentTest {
    @Test
    fun mainAgentDelegatesAnInformationLookup() {
        val seen = mutableListOf<String>()
        val research = object : ResearchAgent {
            override suspend fun handle(task: String): String {
                seen += task
                return "oddane-research"
            }
        }
        val agent = agent(research = research, fetches = PendingFetches(null, unusedSink))
        val task = "Ostatnie wypowiedzi:\nuser: Co jest na stronie https://example.com?"
        val reply = runBlocking { agent.reply(task) }
        assertEquals("oddane-research", reply)
        assertEquals(listOf(task), seen)
        assertTrue(isResearchTask(task))
        assertFalse(isResearchTask("Podsumowanie:\nuser: Cześć"))
        assertFalse(isResearchTask("user: Dodaj funkcję w pliku Hello.kt"))
    }

    @Test
    fun researchFetchStaysPendingUntilTheNextTurnReturnsThePage() = testApplication {
        val ran = mutableListOf<String>()
        val board = InMemoryTaskBoard()
        val fetches = PendingFetches(
            fetcher = PageFetcher { url ->
                ran += url
                "Example Domain"
            },
            approvals = board.asFetchApprovalSink(),
            onOutput = { id, output -> board.recordOutput(id, output) },
        )
        val agent = agent(
            research = KoogResearchAgent(UnusedRouter(), fetches),
            fetches = fetches,
            results = board.asOperationResults(),
        )
        application { module(agent = agent, board = board, fetches = fetches) }

        val first = runBlocking { agent.reply("Co jest na stronie https://example.com?") }
        assertTrue(first.contains("http://localhost:8080/approvals"))
        assertFalse(first.contains("Example Domain"))
        assertTrue(ran.isEmpty())
        val pending = board.list().single()
        assertEquals(TaskState.PENDING_APPROVAL, pending.state)
        assertEquals(PermissionLevel.READ, pending.requiredPermission)
        assertEquals("Pobranie: https://example.com", pending.operation)
        assertNull(pending.output)

        val approved = client.post("/api/approvals/${pending.id}/approve")
        assertEquals(HttpStatusCode.OK, approved.status)
        assertEquals(listOf("https://example.com"), ran)

        val second = runBlocking { agent.reply("Podaj wynik.") }
        assertTrue(second.contains("Example Domain"))
        assertEquals(listOf("https://example.com"), ran)
    }

    private fun agent(
        research: ResearchAgent,
        fetches: PendingFetches,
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
    )

    private val unusedSink = aiagent.agent.filesystem.WriteApprovalSink { "unused" }

    private class UnusedRouter : ModelRouter {
        override val providerName: String = "unused"
        override val modelId: String = "unused"
        override val startupNote: String? = null
        override fun executor(): ai.koog.prompt.executor.model.PromptExecutor = error("model nie jest wołany")
        override fun model(): ai.koog.prompt.llm.LLModel = error("model nie jest wołany")
    }
}
