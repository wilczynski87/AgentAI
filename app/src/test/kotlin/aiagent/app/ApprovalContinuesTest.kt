package aiagent.app

import aiagent.agent.KoogMainAgent
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.mcp.PageFetcher
import aiagent.agent.mcp.PendingBrowser
import aiagent.agent.mcp.PendingFetches
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.mcp.ShellCommandRunner
import aiagent.agent.memory.ChatTurn
import aiagent.agent.memory.ConversationMemory
import aiagent.core.task.TaskState
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.nio.file.Files
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ApprovalContinuesTest {
    @Test
    fun approvedEchoFinishesWithoutAnotherUserMessage() = testApplication {
        var calls = 0
        val board = InMemoryTaskBoard()
        val root = Files.createTempDirectory("echo-continue")
        val memory = RememberingMemory()
        try {
            val files = LocalFilesystem(root, board.asWriteApprovalSink())
            val commands = PendingShellCommands(
                runner = ShellCommandRunner {
                    calls += 1
                    "ok"
                },
                approvals = board.asCommandApprovalSink(),
                onOutput = { id, output -> board.recordOutput(id, output) },
            )
            val agent = KoogMainAgent.fromEnvironment(
                env = { null },
                approvals = board.asApprovalRecorder(),
                files = files,
                commands = commands,
                fetches = PendingFetches(null, board.asFetchApprovalSink()),
                browser = PendingBrowser(null, board.asBrowserApprovalSink()),
                results = board.asOperationResults(),
            )
            application {
                module(
                    agent = agent,
                    board = board,
                    files = files,
                    commands = commands,
                    memory = memory,
                )
            }

            val first = client.post("/v1/chat/completions") {
                contentType(ContentType.Application.Json)
                header("X-Conversation-Id", "echo-ok")
                setBody(
                    """{"model":"agent.main","messages":[{"role":"user","content":"Uruchom w terminalu: echo ok"}]}""",
                )
            }
            assertEquals(HttpStatusCode.OK, first.status)
            assertEquals(0, calls)
            val pending = board.list().single { it.operation == "Polecenie: echo ok" }
            assertEquals(TaskState.PENDING_APPROVAL, pending.state)
            assertEquals("echo-ok", pending.conversationId)

            val approved = client.post("/approvals/${pending.id}/approve")
            assertEquals(HttpStatusCode.Found, approved.status)
            assertEquals(1, calls)

            val stored = memory.replies.single { it.first == "echo-ok" && it.second.contains("Wynik") }
            assertTrue(stored.second.contains("Polecenie: echo ok"))
            assertTrue(stored.second.contains("ok"))
            assertTrue(board.list().single { it.id == pending.id }.reported)
            assertTrue(board.listUnreportedResults().isEmpty())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun approvedFetchContinuesTheDraftAndDoesNotAskAgain() = testApplication {
        val fetched = mutableListOf<String>()
        val board = InMemoryTaskBoard()
        val root = Files.createTempDirectory("olx-draft")
        val memory = RememberingMemory()
        var continued = 0
        try {
            val files = LocalFilesystem(root, board.asWriteApprovalSink())
            val commands = PendingShellCommands(
                runner = ShellCommandRunner { error("ogłoszenie nie jest publikowane") },
                approvals = board.asCommandApprovalSink(),
            )
            val fetches = PendingFetches(
                fetcher = PageFetcher { url ->
                    fetched += url
                    "Koparka kołowa do wynajęcia."
                },
                approvals = board.asFetchApprovalSink(),
                onOutput = { id, output -> board.recordOutput(id, output) },
            )
            val agent = KoogMainAgent.fromEnvironment(
                env = { null },
                approvals = board.asApprovalRecorder(),
                files = files,
                commands = commands,
                fetches = fetches,
                browser = PendingBrowser(null, board.asBrowserApprovalSink()),
                results = board.asOperationResults(),
            )
            application {
                module(
                    agent = agent,
                    board = board,
                    files = files,
                    commands = commands,
                    fetches = fetches,
                    memory = memory,
                    continuation = TaskContinuation { origin, material ->
                        continued += 1
                        assertTrue(origin.contains("https://wypozyczalniafat.pl"))
                        assertTrue(origin.contains("OLX"))
                        assertTrue(material.contains("Koparka"))
                        "Szkic OLX: koparka z wypożyczalni"
                    },
                )
            }

            val ask = "Na podstawie https://wypozyczalniafat.pl napisz ogłoszenie OLX o koparce"
            val first = client.post("/v1/chat/completions") {
                contentType(ContentType.Application.Json)
                header("X-Conversation-Id", "olx-draft")
                setBody("""{"model":"agent.main","messages":[{"role":"user","content":"$ask"}]}""")
            }
            assertEquals(HttpStatusCode.OK, first.status)
            assertEquals(0, continued)
            assertTrue(fetched.isEmpty())
            val pending = board.list().single { it.operation == "Pobranie: https://wypozyczalniafat.pl" }
            assertEquals(TaskState.PENDING_APPROVAL, pending.state)
            assertEquals(ask, pending.origin)

            val approved = client.post("/approvals/${pending.id}/approve")
            assertEquals(HttpStatusCode.Found, approved.status)
            assertEquals(listOf("https://wypozyczalniafat.pl"), fetched)
            assertEquals(1, continued)
            val draft = memory.replies.single { it.first == "olx-draft" && it.second.startsWith("Szkic OLX") }
            assertEquals("Szkic OLX: koparka z wypożyczalni", draft.second)
            assertTrue(board.list().none { it.state == TaskState.PENDING_APPROVAL && it.operation.contains("wypozyczalniafat.pl") })

            val again = fetches.stage("https://wypozyczalniafat.pl")
            assertEquals("Koparka kołowa do wynajęcia.", again)
            assertEquals(listOf("https://wypozyczalniafat.pl"), fetched)
            assertEquals(1, board.list().count { it.operation.contains("wypozyczalniafat.pl") })
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private class RememberingMemory : ConversationMemory {
        val replies = mutableListOf<Pair<String, String>>()
        override val storeId: String = "test"

        override fun promptFor(conversationId: String, incoming: List<ChatTurn>): String =
            incoming.joinToString(separator = "\n") { turn -> "${turn.role}: ${turn.content}" }

        override fun recordReply(conversationId: String, reply: String) {
            replies += conversationId to reply
        }
    }
}
