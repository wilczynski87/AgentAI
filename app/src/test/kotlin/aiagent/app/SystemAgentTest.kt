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
    fun echoStaysPendingUntilTheNextTurnReturnsOk() = testApplication {
        var calls = 0
        val board = InMemoryTaskBoard()
        val commands = PendingShellCommands(
            runner = ShellCommandRunner {
                calls += 1
                "ok"
            },
            approvals = board.asCommandApprovalSink(),
            onOutput = { id, output -> board.recordOutput(id, output) },
        )
        val agent = agent(
            system = KoogSystemAgent(UnusedRouter(), commands),
            commands = commands,
            results = board.asOperationResults(),
        )
        application { module(agent = agent, board = board, commands = commands) }

        val first = runBlocking { agent.reply("Uruchom w terminalu: echo ok") }
        assertTrue(first.contains("http://localhost:8080/approvals"))
        assertFalse(first.contains("Wynik"))
        assertEquals(0, calls)
        val pending = board.list().single()
        assertEquals("Polecenie: echo ok", pending.operation)
        assertEquals(TaskState.PENDING_APPROVAL, pending.state)
        assertEquals(PermissionLevel.EXECUTE, pending.requiredPermission)
        assertNull(pending.output)

        val approved = client.post("/api/approvals/${pending.id}/approve")
        assertEquals(HttpStatusCode.OK, approved.status)
        assertEquals(1, calls)

        val second = runBlocking { agent.reply("Podaj wynik.") }
        assertTrue(second.contains("ok"))
        assertEquals(1, calls)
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
