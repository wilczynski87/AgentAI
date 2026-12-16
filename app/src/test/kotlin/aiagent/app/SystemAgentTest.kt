package aiagent.app

import aiagent.agent.KoogMainAgent
import aiagent.agent.approval.ApprovalRecorder
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.mcp.PendingFetches
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.mcp.ShellCommandRunner
import aiagent.agent.router.ModelRouter
import aiagent.agent.subagent.CodingAgent
import aiagent.agent.subagent.KoogSystemAgent
import aiagent.agent.subagent.ResearchAgent
import aiagent.agent.subagent.SystemAgent
import aiagent.agent.subagent.isSystemTask
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SystemAgentTest {
    @Test
    fun mainAgentDelegatesATerminalQuestion() {
        val seen = mutableListOf<String>()
        val system = object : SystemAgent {
            override suspend fun handle(task: String): String {
                seen += task
                return "oddane-system"
            }
        }
        val agent = agent(system = system, commands = PendingShellCommands(null, unusedSink))
        val task = "Ostatnie wypowiedzi:\nuser: Uruchom w terminalu: echo ok"
        val reply = runBlocking { agent.reply(task) }
        assertEquals("oddane-system", reply)
        assertEquals(listOf(task), seen)
        assertTrue(isSystemTask(task))
        assertTrue(isSystemTask("user: Ile jest wolnej pamięci?"))
        assertTrue(isSystemTask("user: Co robi docker?"))
        assertFalse(isSystemTask("Podsumowanie:\nuser: Cześć"))
        assertFalse(isSystemTask("user: Dodaj funkcję w pliku Hello.kt"))
        assertFalse(isSystemTask("user: Co jest na stronie https://example.com?"))
    }

    @Test
    fun echoRunsWithoutAnApproval() {
        var calls = 0
        val board = InMemoryTaskBoard()
        val commands = PendingShellCommands(
            runner = ShellCommandRunner {
                calls += 1
                "ok"
            },
            approvals = board.asCommandApprovalSink(),
        )
        val agent = agent(
            system = KoogSystemAgent(UnusedRouter(), commands),
            commands = commands,
        )
        val reply = runBlocking { agent.reply("Uruchom w terminalu: echo ok") }
        assertTrue(reply.contains("ok"))
        assertFalse(reply.contains("http://localhost:8080/approvals"))
        assertEquals(1, calls)
        assertTrue(board.list().isEmpty())
    }

    private fun agent(
        system: SystemAgent,
        commands: PendingShellCommands,
        results: aiagent.agent.approval.OperationResults = aiagent.agent.approval.NoApprovedResults,
    ): KoogMainAgent = KoogMainAgent(
        router = UnusedRouter(),
        approvals = ApprovalRecorder {},
        files = LocalFilesystem(Path.of("."), unusedSink),
        commands = commands,
        fetches = PendingFetches(null, unusedSink),
        results = results,
        coding = object : CodingAgent {
            override suspend fun handle(task: String): String = "nie-kod"
        },
        research = object : ResearchAgent {
            override suspend fun handle(task: String): String = "nie-research"
        },
        system = system,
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
