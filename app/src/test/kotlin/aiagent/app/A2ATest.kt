package aiagent.app

import aiagent.agent.KoogMainAgent
import aiagent.agent.MainAgent
import aiagent.agent.a2a.A2A_PEER_URL
import aiagent.agent.a2a.AgentPeer
import aiagent.agent.a2a.LoopbackExchange
import aiagent.agent.a2a.LoopbackPeer
import aiagent.agent.a2a.PeerLink
import aiagent.agent.a2a.PeerTask
import aiagent.agent.a2a.REMOTE_PEER
import aiagent.agent.a2a.agentExchange
import aiagent.agent.a2a.peerLink
import aiagent.agent.approval.ApprovalRecorder
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.filesystem.WriteApprovalSink
import aiagent.agent.mcp.PendingFetches
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.router.ModelRouter
import aiagent.agent.subagent.CodingAgent
import aiagent.agent.subagent.ResearchAgent
import aiagent.agent.subagent.SystemAgent
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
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

    @Test
    fun mainAgentSendsTheTypedTaskToAFakeRemote() {
        val seen = mutableListOf<Pair<String, PeerTask>>()
        val exchange = agentExchange(
            env = { name -> if (name == A2A_PEER_URL) "http://peer.test:8080/" else null },
            remote = { base, task ->
                seen += base to task
                aiagent.agent.a2a.PeerReply(task.id, task.peer, "Wynik z drugiego komputera: ${task.text}")
            },
        )
        val agent = agent(exchange)
        val reply = runBlocking {
            agent.reply("Ostatnie wypowiedzi:\nuser: Wyślij do peera: latarnia-zdalna\n")
        }
        assertEquals("Wynik z drugiego komputera: latarnia-zdalna", reply)
        val (base, task) = seen.single()
        assertEquals("http://peer.test:8080", base)
        assertEquals("main", task.sender)
        assertEquals(REMOTE_PEER, task.peer)
        assertEquals("latarnia-zdalna", task.text)
        assertEquals(PeerLink.REMOTE, peerLink { name -> if (name == A2A_PEER_URL) "http://peer.test:8080" else null })
    }

    @Test
    fun emptyPeerUrlStaysOnLoopbackAndABadUrlRefuses() {
        val loopback = runBlocking {
            agentExchange(env = { _ -> null }).send(aiagent.agent.a2a.peerTask("latarnia"))
        }
        assertEquals("Odpowiedź peera: latarnia", loopback.text)
        assertEquals(LoopbackPeer.LOOPBACK, loopback.peer)
        assertEquals(PeerLink.LOOPBACK, peerLink { _ -> null })

        var called = false
        val refused = runBlocking {
            agentExchange(
                env = { _ -> "notaurl" },
                remote = { _, _ ->
                    called = true
                    error("sieć nie jest wołana")
                },
            ).send(aiagent.agent.a2a.peerTask("latarnia"))
        }
        assertTrue(refused.text.startsWith("Odmowa:"))
        assertEquals(false, called)
        assertEquals(PeerLink.INVALID, peerLink { _ -> "notaurl" })
    }

    @Test
    fun theSameProcessAcceptsARemoteTaskWithoutAnotherMachine() = testApplication {
        var calls = 0
        application {
            module(agent = MainAgent { turn ->
                calls += 1
                "Wynik: $turn"
            })
        }
        val response = client.post("/a2a/tasks") {
            contentType(ContentType.Application.Json)
            setBody("""{"id":"z-1","sender":"main","peer":"remote","text":"latarnia-zdalna"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        assertTrue(body.contains("z-1"))
        assertTrue(body.contains("Wynik: latarnia-zdalna"))
        assertEquals(1, calls)

        val blank = client.post("/a2a/tasks") {
            contentType(ContentType.Application.Json)
            setBody("""{"id":"z-2","sender":"main","peer":"remote","text":"  "}""")
        }
        assertEquals(HttpStatusCode.BadRequest, blank.status)
        assertEquals(1, calls)
    }

    private fun agent(peers: aiagent.agent.a2a.AgentExchange) = KoogMainAgent(
        router = UnusedRouter(),
        approvals = ApprovalRecorder {},
        files = LocalFilesystem(Path.of("."), WriteApprovalSink { "unused" }),
        commands = PendingShellCommands(null, WriteApprovalSink { "unused" }),
        fetches = PendingFetches(null, WriteApprovalSink { "unused" }),
        coding = idleCoding(),
        research = idleResearch(),
        system = idleSystem(),
        peers = peers,
    )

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
