package aiagent.app

import aiagent.agent.MainAgent
import aiagent.agent.approval.CurrentRequest
import aiagent.agent.approval.INTERNET_ALREADY
import aiagent.agent.approval.REPEATED_STEP
import aiagent.agent.approval.RequestPermit
import aiagent.agent.approval.TERMINAL_ALREADY
import aiagent.agent.filesystem.FileOutcome
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.mcp.PageFetcher
import aiagent.agent.mcp.PendingFetches
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.mcp.ShellCommandRunner
import aiagent.core.task.TaskState
import io.ktor.client.request.post
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OneRequestApprovalTest {
    @Test
    fun oneInternetApprovalCoversLaterPagesAndARepeatStops() = testApplication {
        val ran = mutableListOf<String>()
        val board = InMemoryTaskBoard()
        val permit = RequestPermit()
        val fetches = PendingFetches(
            fetcher = PageFetcher { url ->
                ran += url
                "t:$url"
            },
            approvals = board.asFetchApprovalSink(),
            onOutput = { id, output -> board.recordOutput(id, output) },
            permit = permit,
        )
        application { module(agent = MainAgent { "nieużyte" }, board = board, fetches = fetches) }

        runBlocking {
            withContext(CurrentRequest("req-net")) {
                val first = fetches.resolve("https://example.com/a")
                val second = fetches.resolve("https://example.com/b")
                val again = fetches.resolve("https://example.com/a")
                assertTrue(first.contains("Czeka na zatwierdzenie"))
                assertEquals(INTERNET_ALREADY, second)
                assertEquals(REPEATED_STEP, again)
            }
        }
        assertTrue(ran.isEmpty())
        assertEquals(1, board.list().size)

        val approved = client.post("/api/approvals/${board.list().single().id}/approve")
        assertEquals(HttpStatusCode.OK, approved.status)
        assertEquals(listOf("https://example.com/a", "https://example.com/b"), ran)
        val output = board.list().single().output.orEmpty()
        assertTrue(output.contains("t:https://example.com/a"))
        assertTrue(output.contains("t:https://example.com/b"))
        assertEquals(TaskState.APPROVED, board.list().single().state)

        runBlocking {
            withContext(CurrentRequest("req-net")) {
                val later = fetches.resolve("https://example.com/c")
                assertEquals("t:https://example.com/c", later)
                val repeated = fetches.resolve("https://example.com/c")
                assertEquals(REPEATED_STEP, repeated)
            }
        }
        assertEquals(listOf("https://example.com/a", "https://example.com/b", "https://example.com/c"), ran)
        assertEquals(1, board.list().size)
    }

    @Test
    fun oneTerminalApprovalCoversLaterCommandsButAChangeStillAsks() = testApplication {
        val ran = mutableListOf<String>()
        val board = InMemoryTaskBoard()
        val permit = RequestPermit()
        val commands = PendingShellCommands(
            runner = ShellCommandRunner { command ->
                ran += command
                "ok:$command"
            },
            approvals = board.asCommandApprovalSink(),
            onOutput = { id, output -> board.recordOutput(id, output) },
            permit = permit,
        )
        application { module(agent = MainAgent { "nieużyte" }, board = board, commands = commands) }

        runBlocking {
            withContext(CurrentRequest("req-sh")) {
                val first = commands.resolve("echo ok")
                val second = commands.resolve("echo next")
                val again = commands.resolve("echo ok")
                val install = commands.resolve("apt-get install curl")
                val write = commands.resolve("echo ok > notes.txt")
                assertTrue(first.contains("Czeka na zatwierdzenie"))
                assertEquals(TERMINAL_ALREADY, second)
                assertEquals(REPEATED_STEP, again)
                assertTrue(install.contains("Czeka na zatwierdzenie"))
                assertTrue(write.contains("Czeka na zatwierdzenie"))
            }
        }
        assertTrue(ran.isEmpty())
        assertEquals(3, board.list().size)
        val echo = board.list().single { it.operation == "Polecenie: echo ok" }
        val approved = client.post("/api/approvals/${echo.id}/approve")
        assertEquals(HttpStatusCode.OK, approved.status)
        assertEquals(listOf("echo ok", "echo next"), ran)
        assertTrue(board.list().single { it.id == echo.id }.output.orEmpty().contains("ok:echo next"))
        assertEquals(
            TaskState.PENDING_APPROVAL,
            board.list().single { it.operation.contains("apt-get install") }.state,
        )
        assertEquals(
            TaskState.PENDING_APPROVAL,
            board.list().single { it.operation.contains("notes.txt") }.state,
        )

        runBlocking {
            withContext(CurrentRequest("req-sh")) {
                val later = commands.resolve("echo later")
                assertEquals("ok:echo later", later)
            }
        }
        assertEquals(listOf("echo ok", "echo next", "echo later"), ran)
        assertEquals(3, board.list().size)
    }

    @Test
    fun repeatedFileWriteStopsAndADifferentFileStillAsks() {
        val root = Files.createTempDirectory("one-request-write")
        val board = InMemoryTaskBoard()
        val files = LocalFilesystem(
            root,
            board.asWriteApprovalSink(),
            permit = RequestPermit(),
        )
        runBlocking {
            withContext(CurrentRequest("req-write")) {
                val first = files.stageWrite("notes.txt", "a")
                val again = files.stageWrite("notes.txt", "b")
                val other = files.stageWrite("other.txt", "c")
                assertTrue(first is FileOutcome.PendingWrite)
                assertTrue(again is FileOutcome.Refused)
                assertEquals(REPEATED_STEP, (again as FileOutcome.Refused).message)
                assertTrue(other is FileOutcome.PendingWrite)
            }
        }
        assertEquals(2, board.list().size)
        assertTrue(board.list().all { it.state == TaskState.PENDING_APPROVAL })
    }

    @Test
    fun theSameApprovalTitleStops() {
        val board = InMemoryTaskBoard()
        val tools = aiagent.agent.approval.RequestApprovalTools(board.asApprovalRecorder(), "Prośba z czatu")
        val first = tools.requestApproval("Odczyt notatek")
        val again = tools.requestApproval("Odczyt notatek")
        assertTrue(first.contains("http://localhost:8080/approvals"))
        assertEquals("To samo zatwierdzenie się powtarza. Zatrzymuję się.", again)
        assertEquals(1, board.list().size)
    }
}
