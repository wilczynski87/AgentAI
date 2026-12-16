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
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
    fun researchFetchReturnsThePageWithoutAnApproval() {
        val ran = mutableListOf<String>()
        val board = InMemoryTaskBoard()
        val fetches = PendingFetches(
            fetcher = PageFetcher { url ->
                ran += url
                "Example Domain"
            },
            approvals = board.asFetchApprovalSink(),
        )
        val agent = agent(
            research = KoogResearchAgent(UnusedRouter(), fetches),
            fetches = fetches,
        )
        val reply = runBlocking { agent.reply("Co jest na stronie https://example.com?") }
        assertTrue(reply.contains("Example Domain"))
        assertFalse(reply.contains("http://localhost:8080/approvals"))
        assertEquals(listOf("https://example.com"), ran)
        assertTrue(board.list().isEmpty())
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
