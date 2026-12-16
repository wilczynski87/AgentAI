package aiagent.app

import ai.koog.agents.core.tools.ToolRegistry
import aiagent.agent.MainAgent
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.mcp.ShellCommandFailed
import aiagent.agent.mcp.ShellCommandRunner
import aiagent.agent.mcp.ShellTools
import aiagent.core.permission.PermissionLevel
import aiagent.core.task.TaskState
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShellCommandTest {
    @Test
    fun commandStaysPendingUntilApprovedAndThenReturnsOk() = testApplication {
        var calls = 0
        val board = InMemoryTaskBoard()
        val commands = commands(board, ShellCommandRunner {
            calls += 1
            "ok"
        })
        application { module(agent = MainAgent { "nieużyte" }, board = board, commands = commands) }

        val staged = commands.stage("rm notes.txt")
        assertTrue(staged.contains("http://localhost:8080/approvals"))
        assertEquals(0, calls)

        val pending = board.list().single()
        assertEquals("Polecenie: rm notes.txt", pending.operation)
        assertEquals(TaskState.PENDING_APPROVAL, pending.state)
        assertEquals(PermissionLevel.EXECUTE, pending.requiredPermission)
        assertNull(pending.output)
        val waiting = client.get("/approvals").bodyAsText().substringBefore("<h2>Rozstrzygnięte</h2>")
        assertTrue(waiting.contains("Polecenie: rm notes.txt"))

        val approved = client.post("/api/approvals/${pending.id}/approve")
        assertEquals(HttpStatusCode.OK, approved.status)
        assertEquals(1, calls)
        val done = board.list().single()
        assertEquals(TaskState.APPROVED, done.state)
        assertEquals("ok", done.output)
        assertTrue(approved.bodyAsText().contains("\"output\":\"ok\""))
        val page = client.get("/approvals").bodyAsText()
        assertFalse(page.substringBefore("<h2>Rozstrzygnięte</h2>").contains("Polecenie: rm notes.txt"))
        val decided = page.substringAfter("<h2>Rozstrzygnięte</h2>")
        assertTrue(decided.contains("Polecenie: rm notes.txt"))
        assertTrue(decided.contains(">ok<"))
    }

    @Test
    fun denyDoesNotRunTheCommand() = testApplication {
        var calls = 0
        val board = InMemoryTaskBoard()
        val commands = commands(board, ShellCommandRunner {
            calls += 1
            "ok"
        })
        application { module(agent = MainAgent { "nieużyte" }, board = board, commands = commands) }
        commands.stage("rm notes.txt")
        val id = board.list().single().id
        val denied = client.post("/api/approvals/$id/deny")
        assertEquals(HttpStatusCode.OK, denied.status)
        assertEquals(0, calls)
        assertEquals(TaskState.DENIED, board.list().single().state)
        assertNull(board.list().single().output)
    }

    @Test
    fun failedRunLeavesTheApprovalPending() = testApplication {
        var calls = 0
        val board = InMemoryTaskBoard()
        val commands = commands(board, ShellCommandRunner {
            calls += 1
            throw ShellCommandFailed()
        })
        application { module(agent = MainAgent { "nieużyte" }, board = board, commands = commands) }
        commands.stage("rm notes.txt")
        val id = board.list().single().id
        val failed = client.post("/api/approvals/$id/approve")
        assertEquals(HttpStatusCode.InternalServerError, failed.status)
        val body = failed.bodyAsText()
        assertTrue(body.contains("Nie udało się wykonać polecenia."))
        assertFalse(body.contains("rm notes.txt"))
        assertEquals(1, calls)
        assertEquals(TaskState.PENDING_APPROVAL, board.list().single().state)
        assertNull(board.list().single().output)
    }

    @Test
    fun aHarmlessCommandRunsOnceAndCreatesNoApproval() {
        var calls = 0
        val board = InMemoryTaskBoard()
        val commands = commands(board, ShellCommandRunner {
            calls += 1
            "ok"
        })
        val text = kotlinx.coroutines.runBlocking { commands.resolve("echo ok") }
        assertEquals("ok", text)
        assertEquals(1, calls)
        assertTrue(board.list().isEmpty())
    }

    @Test
    fun blankCommandAndMissingServerCreateNoApproval() {
        val board = InMemoryTaskBoard()
        var calls = 0
        val commands = commands(board, ShellCommandRunner {
            calls += 1
            "ok"
        })
        val blank = commands.stage("  ")
        assertTrue(blank.startsWith("Odmowa:"))
        assertTrue(board.list().isEmpty())
        assertEquals(0, calls)

        val missing = PendingShellCommands(runner = null, approvals = board.asCommandApprovalSink())
        val refused = missing.stage("echo ok")
        assertTrue(refused.startsWith("Odmowa:"))
        assertTrue(board.list().isEmpty())
    }

    @Test
    fun registryKeepsFilesystemToolsAndAddsRunCommand() {
        val commands = PendingShellCommands(runner = null, approvals = InMemoryTaskBoard().asCommandApprovalSink())
        val registry = ToolRegistry { tools(ShellTools(commands)) }
        assertEquals("run_command", registry.getTool("run_command").name)
    }

    private fun commands(board: InMemoryTaskBoard, runner: ShellCommandRunner): PendingShellCommands =
        PendingShellCommands(
            runner = runner,
            approvals = board.asCommandApprovalSink(),
            onOutput = { id, output -> board.recordOutput(id, output) },
        )
}
