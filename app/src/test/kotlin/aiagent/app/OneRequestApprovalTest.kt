package aiagent.app

import aiagent.agent.MainAgent
import aiagent.agent.approval.CurrentRequest
import aiagent.agent.approval.REPEATED_STEP
import aiagent.agent.approval.RequestPermit
import aiagent.agent.filesystem.FileOutcome
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.mcp.BrowserSession
import aiagent.agent.mcp.PageFetcher
import aiagent.agent.mcp.PendingBrowser
import aiagent.agent.mcp.PendingFetches
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.mcp.ShellCommandRunner
import aiagent.core.permission.PermissionLevel
import aiagent.core.task.TaskState
import io.ktor.client.request.post
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OneRequestApprovalTest {
    @Test
    fun pagesRunWithoutApprovalAndARepeatStops() {
        val ran = mutableListOf<String>()
        val board = InMemoryTaskBoard()
        val fetches = PendingFetches(
            fetcher = PageFetcher { url ->
                ran += url
                "t:$url"
            },
            approvals = board.asFetchApprovalSink(),
            permit = RequestPermit(),
        )

        runBlocking {
            withContext(CurrentRequest("req-net")) {
                val first = fetches.resolve("https://example.com/a")
                val second = fetches.resolve("https://example.com/b")
                val again = fetches.resolve("https://example.com/a")
                assertEquals("t:https://example.com/a", first)
                assertEquals("t:https://example.com/b", second)
                assertEquals(REPEATED_STEP, again)
            }
        }
        assertEquals(listOf("https://example.com/a", "https://example.com/b"), ran)
        assertTrue(board.list().isEmpty())
    }

    @Test
    fun aHarmlessCommandRunsAndAComputerChangeStillAsks() = testApplication {
        val ran = mutableListOf<String>()
        val board = InMemoryTaskBoard()
        val commands = PendingShellCommands(
            runner = ShellCommandRunner { command ->
                ran += command
                "ok:$command"
            },
            approvals = board.asCommandApprovalSink(),
            onOutput = { id, output -> board.recordOutput(id, output) },
            permit = RequestPermit(),
        )
        application { module(agent = MainAgent { "nieużyte" }, board = board, commands = commands) }

        runBlocking {
            withContext(CurrentRequest("req-sh")) {
                val first = commands.resolve("echo ok")
                val second = commands.resolve("echo next")
                val again = commands.resolve("echo ok")
                val install = commands.resolve("apt-get install curl")
                val write = commands.resolve("echo ok > notes.txt")
                val remove = commands.resolve("rm notes.txt")
                assertEquals("ok:echo ok", first)
                assertEquals("ok:echo next", second)
                assertEquals(REPEATED_STEP, again)
                assertTrue(install.contains("Czeka na zatwierdzenie"))
                assertTrue(write.contains("Czeka na zatwierdzenie"))
                assertTrue(remove.contains("Czeka na zatwierdzenie"))
            }
        }
        assertEquals(listOf("echo ok", "echo next"), ran)
        assertEquals(3, board.list().size)
        assertTrue(board.list().all { it.state == TaskState.PENDING_APPROVAL })

        val install = board.list().single { it.operation.contains("apt-get install") }
        val approved = client.post("/api/approvals/${install.id}/approve")
        assertEquals(HttpStatusCode.OK, approved.status)
        assertEquals(listOf("echo ok", "echo next", "apt-get install curl"), ran)
        assertEquals(TaskState.APPROVED, board.list().single { it.id == install.id }.state)
        assertEquals(
            TaskState.PENDING_APPROVAL,
            board.list().single { it.operation == "Polecenie: echo ok > notes.txt" }.state,
        )
        assertEquals(
            TaskState.PENDING_APPROVAL,
            board.list().single { it.operation == "Polecenie: rm notes.txt" }.state,
        )

        runBlocking {
            withContext(CurrentRequest("req-sh-later")) {
                val later = commands.resolve("echo later")
                assertEquals("ok:echo later", later)
            }
        }
        assertEquals(listOf("echo ok", "echo next", "apt-get install curl", "echo later"), ran)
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
        val notes = board.list().single { it.operation.contains("notes.txt") }
        val other = board.list().single { it.operation.contains("other.txt") }
        files.commitApproved(notes.id)
        assertEquals("a", java.nio.file.Files.readString(root.resolve("notes.txt")))
        assertFalse(java.nio.file.Files.exists(root.resolve("other.txt")))
        files.commitApproved(other.id)
        assertEquals("c", java.nio.file.Files.readString(root.resolve("other.txt")))
    }

    @Test
    fun theSameApprovalTitleStops() {
        val board = InMemoryTaskBoard()
        val tools = aiagent.agent.approval.RequestApprovalTools(board.asApprovalRecorder(), "Prośba z czatu")
        val first = tools.requestApproval("Odczyt notatek")
        val again = tools.requestApproval("Odczyt notatek")
        assertTrue(first.contains("Zatwierdzenie nie jest potrzebne"))
        assertEquals("To samo zatwierdzenie się powtarza. Zatrzymuję się.", again)
        assertTrue(board.list().isEmpty())
    }

    @Test
    fun secondReadInTheSameConversationAsksZeroTimes() = testApplication {
        val root = Files.createTempDirectory("read-once")
        val outside = Files.createTempDirectory("read-once-out")
        try {
            Files.writeString(root.resolve("a.txt"), "pierwszy")
            Files.writeString(root.resolve("b.txt"), "drugi")
            Files.writeString(outside.resolve("secret.txt"), "poza")
            val board = InMemoryTaskBoard()
            val permit = RequestPermit()
            val opens = mutableListOf<String>()
            val files = LocalFilesystem(
                root,
                board.asWriteApprovalSink(),
                board.asReadApprovalSink(),
                onOutput = { id, output -> board.recordOutput(id, output) },
                permit = permit,
            )
            val browser = PendingBrowser(
                session = object : BrowserSession {
                    override suspend fun open(url: String): String {
                        opens += url
                        return "Tytul"
                    }

                    override suspend fun click(target: String): String = "klik"
                },
                approvals = board.asBrowserApprovalSink(),
                permit = permit,
            )
            application {
                module(agent = MainAgent { "nieużyte" }, board = board, files = files, browser = browser)
            }

            val first = runBlocking {
                withContext(CurrentRequest("chat-1:t1", "chat-1")) { files.read("a.txt") }
            }
            assertTrue(first is FileOutcome.PendingRead)
            assertFalse((first as FileOutcome.PendingRead).message.contains("pierwszy"))
            assertEquals(1, board.list().size)
            assertEquals(PermissionLevel.READ, board.list().single().requiredPermission)

            val again = runBlocking {
                withContext(CurrentRequest("chat-1:t2", "chat-1")) { files.read("b.txt") }
            }
            assertTrue(again is FileOutcome.PendingRead)
            assertEquals(1, board.list().size)

            val approved = client.post("/api/approvals/${board.list().single().id}/approve")
            assertEquals(HttpStatusCode.OK, approved.status)
            assertEquals("pierwszy", board.list().single().output)

            val second = runBlocking {
                withContext(CurrentRequest("chat-1:t3", "chat-1")) { files.read("b.txt") }
            }
            assertTrue(second is FileOutcome.Read)
            assertEquals("drugi", (second as FileOutcome.Read).text)
            assertEquals(1, board.list().size)

            val outsideRead = runBlocking {
                withContext(CurrentRequest("chat-1:t4", "chat-1")) {
                    files.read(outside.resolve("secret.txt").toString())
                }
            }
            assertTrue(outsideRead is FileOutcome.Read)
            assertEquals("poza", (outsideRead as FileOutcome.Read).text)
            val opened = runBlocking {
                withContext(CurrentRequest("chat-1:t5", "chat-1")) {
                    browser.handle("Otwórz w przeglądarce: https://example.com/oferta")
                }
            }
            assertEquals("Tytul", opened)
            assertEquals(listOf("https://example.com/oferta"), opens)
            assertEquals(1, board.list().size)

            val write = runBlocking {
                withContext(CurrentRequest("chat-1:t6", "chat-1")) { files.stageWrite("c.txt", "x") }
            }
            assertTrue(write is FileOutcome.PendingWrite)
            assertEquals(1, board.list().count { it.requiredPermission == PermissionLevel.READ })
            assertEquals(1, board.list().count { it.requiredPermission == PermissionLevel.WRITE })

            val otherChat = runBlocking {
                withContext(CurrentRequest("chat-2:t1", "chat-2")) { files.read("a.txt") }
            }
            assertTrue(otherChat is FileOutcome.PendingRead)
            assertEquals(2, board.list().count { it.requiredPermission == PermissionLevel.READ })
        } finally {
            root.toFile().deleteRecursively()
            outside.toFile().deleteRecursively()
        }
    }
}
