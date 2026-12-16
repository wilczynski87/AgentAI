package aiagent.app

import aiagent.agent.KoogMainAgent
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.mcp.PageFetcher
import aiagent.agent.mcp.PendingBrowser
import aiagent.agent.mcp.PendingFetches
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.mcp.ShellCommandRunner
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.nio.file.Files
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ApprovedResultChatTest {
    @Test
    fun nextChatTurnReturnsTheApprovedCommand() = testApplication {
        var calls = 0
        val root = Files.createTempDirectory("result-chat")
        try {
            val board = InMemoryTaskBoard()
            val files = LocalFilesystem(root, board.asWriteApprovalSink())
            val commands = PendingShellCommands(
                runner = ShellCommandRunner {
                    calls += 1
                    "ok"
                },
                approvals = board.asCommandApprovalSink(),
                onOutput = { id, output -> board.recordOutput(id, output) },
            )
            val fetches = PendingFetches(fetcher = null, approvals = board.asFetchApprovalSink())
            val agent = agent(board, files, commands, fetches)
            application {
                module(agent = agent, board = board, files = files, commands = commands, fetches = fetches)
            }

            commands.stage("rm notes.txt")
            assertEquals(0, calls)
            val id = board.list().single { it.operation == "Polecenie: rm notes.txt" }.id
            assertTrue(board.listUnreportedResults().isEmpty())

            val approved = client.post("/api/approvals/$id/approve")
            assertEquals(HttpStatusCode.OK, approved.status)
            assertEquals(1, calls)
            assertEquals(1, board.listUnreportedResults().size)

            val followUp = client.post("/v1/chat/completions") {
                contentType(ContentType.Application.Json)
                setBody("""{"model":"agent.main","messages":[{"role":"user","content":"Jaki jest wynik?"}]}""")
            }
            assertEquals(HttpStatusCode.OK, followUp.status)
            val text = followUp.bodyAsText()
            assertTrue(text.contains("Wynik (Polecenie: rm notes.txt):"))
            assertTrue(text.contains("ok"))
            assertEquals(1, calls)
            assertTrue(board.list().single { it.id == id }.reported)
            assertTrue(board.listUnreportedResults().isEmpty())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun aFetchedPageDoesNotWaitForTheNextChatTurn() {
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
        val first = kotlinx.coroutines.runBlocking { fetches.resolve("https://example.com") }
        val second = kotlinx.coroutines.runBlocking { fetches.resolve("https://example.org") }
        assertEquals("Example Domain", first)
        assertEquals("Example Domain", second)
        assertEquals(listOf("https://example.com", "https://example.org"), ran)
        assertTrue(board.list().isEmpty())
        assertTrue(board.listUnreportedResults().isEmpty())
    }

    private fun agent(
        board: InMemoryTaskBoard,
        files: LocalFilesystem,
        commands: PendingShellCommands,
        fetches: PendingFetches,
    ): KoogMainAgent = KoogMainAgent.fromEnvironment(
        env = { null },
        approvals = board.asApprovalRecorder(),
        files = files,
        commands = commands,
        fetches = fetches,
        browser = PendingBrowser(null, board.asBrowserApprovalSink()),
        results = board.asOperationResults(),
    )
}
