package aiagent.app

import aiagent.agent.KoogMainAgent
import aiagent.agent.a2a.AgentPeer
import aiagent.agent.a2a.LoopbackExchange
import aiagent.agent.a2a.LoopbackPeer
import aiagent.agent.a2a.PeerTask
import aiagent.agent.approval.ApprovalRecorder
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.filesystem.WriteApprovalSink
import aiagent.agent.mcp.PendingFetches
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.router.ModelRouter
import aiagent.agent.subagent.CodingAgent
import aiagent.agent.subagent.ResearchAgent
import aiagent.agent.subagent.SystemAgent
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class A2ATest {
    @Test
    fun mainAgentSendsOneTaskToTheLoopbackPeerAndGetsTheReply() {
        val seen = mutableListOf<PeerTask>()
        val peer = AgentPeer { task ->
            seen += task
            LoopbackPeer().accept(task)
        }
        val agent = KoogMainAgent(
            router = UnusedRouter(),
            approvals = ApprovalRecorder {},
            files = LocalFilesystem(Path.of("."), WriteApprovalSink { "unused" }),
            commands = PendingShellCommands(null, WriteApprovalSink { "unused" }),
            fetches = PendingFetches(null, WriteApprovalSink { "unused" }),
            coding = idleCoding(),
            research = idleResearch(),
            system = idleSystem(),
            peers = LoopbackExchange(peer),
        )

        val reply = runBlocking {
            agent.reply("Ostatnie wypowiedzi:\nuser: Wyślij do peera: latarnia-a2a\n")
        }

        assertEquals("Odpowiedź peera: latarnia-a2a", reply)
        val task = seen.single()
        assertEquals("main", task.sender)
        assertEquals(LoopbackPeer.LOOPBACK, task.peer)
        assertEquals("latarnia-a2a", task.text)
        assertEquals(task.id, runBlocking { LoopbackPeer().accept(task) }.taskId)
    }

    private fun idleCoding() = object : CodingAgent {
        override suspend fun handle(task: String): String = error("kod nie jest wołany")
    }

    private fun idleResearch() = object : ResearchAgent {
        override suspend fun handle(task: String): String = error("research nie jest wołany")
    }

    private fun idleSystem() = object : SystemAgent {
        override suspend fun handle(task: String): String = error("system nie jest wołany")
    }

    private class UnusedRouter : ModelRouter {
        override val providerName: String = "unused"
        override val modelId: String = "unused"
        override val startupNote: String? = null
        override fun executor(): ai.koog.prompt.executor.model.PromptExecutor = error("model nie jest wołany")
        override fun model(): ai.koog.prompt.llm.LLModel = error("model nie jest wołany")
    }
}
