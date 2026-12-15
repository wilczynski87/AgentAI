package aiagent.app

import ai.koog.agents.core.tools.ToolRegistry
import aiagent.agent.MainAgent
import aiagent.agent.filesystem.FileOutcome
import aiagent.agent.filesystem.FilesystemTools
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.filesystem.allowedFilesRoot
import aiagent.core.permission.PermissionLevel
import aiagent.core.task.TaskState
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FilesystemToolTest {
    @Test
    fun readInsideNeedsNoApprovalAndOutsideIsRefused() {
        withRoot { root, files, board ->
            Files.writeString(root.resolve("README.md"), "Agent AI — etap 1\n")
            val read = files.read("README.md")
            assertTrue(read is FileOutcome.Read)
            assertEquals("Agent AI — etap 1\n", (read as FileOutcome.Read).text)
            assertTrue(board.list().isEmpty())

            val outside = Files.createTempDirectory("outside-files")
            try {
                Files.writeString(outside.resolve("secret.txt"), "poza-katalogiem")
                val escaped = files.read(outside.resolve("secret.txt").toString())
                assertTrue(escaped is FileOutcome.Refused)
                assertFalse((escaped as FileOutcome.Refused).message.contains("poza-katalogiem"))
                val parent = files.read("../secret.txt")
                assertTrue(parent is FileOutcome.Refused)
                assertTrue(board.list().isEmpty())
            } finally {
                deleteTree(outside)
            }
        }
    }

    @Test
    fun symlinkAndSiblingPrefixStayOutside() {
        withRoot { root, files, board ->
            val outside = Files.createTempDirectory("symlink-outside")
            val parent = root.parent
            val sibling = Files.createDirectory(parent.resolve(root.fileName.toString() + "-evil"))
            try {
                Files.writeString(outside.resolve("secret.txt"), "poza-katalogiem")
                Files.createSymbolicLink(root.resolve("link.txt"), outside.resolve("secret.txt"))
                val linked = files.read("link.txt")
                assertTrue(linked is FileOutcome.Refused)
                assertFalse((linked as FileOutcome.Refused).message.contains("poza-katalogiem"))

                Files.writeString(sibling.resolve("x.txt"), "obok")
                val neighbor = files.read(sibling.resolve("x.txt").toString())
                assertTrue(neighbor is FileOutcome.Refused)
                assertTrue(board.list().isEmpty())
                assertFalse(Files.exists(outside.resolve("written.txt")))
                val staged = files.stageWrite("link.txt", "nie-zapisuj")
                assertTrue(staged is FileOutcome.Refused)
                assertTrue(board.list().isEmpty())
            } finally {
                deleteTree(outside)
                deleteTree(sibling)
            }
        }
    }

    @Test
    fun writeWaitsForApprovalAndThenReplacesTheFile() = testApplication {
        val root = Files.createTempDirectory("approval-files")
        try {
            val target = root.resolve("note.txt")
            Files.writeString(target, "stara")
            val board = InMemoryTaskBoard()
            val files = filesystem(root, board)
            application { module(agent = MainAgent { "nieużyte" }, board = board, files = files) }

            val staged = files.stageWrite("note.txt", "nowa")
            assertTrue(staged is FileOutcome.PendingWrite)
            assertTrue((staged as FileOutcome.PendingWrite).message.contains("http://localhost:8080/approvals"))
            assertEquals("stara", Files.readString(target))

            val pending = board.list().single()
            assertEquals(TaskState.PENDING_APPROVAL, pending.state)
            assertEquals(PermissionLevel.WRITE, pending.requiredPermission)
            val page = client.get("/approvals").bodyAsText()
            val waiting = page.substringBefore("<h2>Rozstrzygnięte</h2>")
            assertTrue(waiting.contains("Zapis pliku note.txt"))

            val approved = client.post("/api/approvals/${pending.id}/approve")
            assertEquals(HttpStatusCode.OK, approved.status)
            assertTrue(approved.bodyAsText().contains("APPROVED"))
            assertEquals("nowa", Files.readString(target))
        } finally {
            deleteTree(root)
        }
    }

    @Test
    fun deniedWriteLeavesTheFileUntouched() = testApplication {
        val root = Files.createTempDirectory("denied-files")
        try {
            val target = root.resolve("note.txt")
            Files.writeString(target, "stara")
            val board = InMemoryTaskBoard()
            val files = filesystem(root, board)
            application { module(agent = MainAgent { "nieużyte" }, board = board, files = files) }
            files.stageWrite("note.txt", "nowa")
            val id = board.list().single().id
            val denied = client.post("/approvals/$id/deny")
            assertEquals(HttpStatusCode.Found, denied.status)
            assertEquals("stara", Files.readString(target))
        } finally {
            deleteTree(root)
        }
    }

    @Test
    fun allowedRootComesFromTheEnvironment() {
        val fallback = Path.of("/tmp/agent-fallback")
        assertEquals(fallback.toAbsolutePath(), allowedFilesRoot({ null }, fallback))
        assertEquals(
            Path.of("/tmp/agent-override").toAbsolutePath(),
            allowedFilesRoot({ name -> if (name == "ALLOWED_FILES_DIR") "/tmp/agent-override" else null }, fallback),
        )
    }

    @Test
    fun registryExposesReadAndWrite() {
        val root = Files.createTempDirectory("tool-names")
        try {
            val tools = FilesystemTools(filesystem(root, InMemoryTaskBoard()))
            val registry = ToolRegistry { tools(tools) }
            assertEquals("read_file", registry.getTool("read_file").name)
            assertEquals("write_file", registry.getTool("write_file").name)
        } finally {
            deleteTree(root)
        }
    }

    private fun withRoot(block: (Path, LocalFilesystem, InMemoryTaskBoard) -> Unit) {
        val root = Files.createTempDirectory("allowed-files")
        try {
            val board = InMemoryTaskBoard()
            block(root, filesystem(root, board), board)
        } finally {
            deleteTree(root)
        }
    }

    private fun filesystem(root: Path, board: InMemoryTaskBoard): LocalFilesystem =
        LocalFilesystem(root, board.asWriteApprovalSink())

    private fun deleteTree(root: Path) {
        if (!Files.exists(root)) return
        Files.walk(root).use { stream ->
            stream.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }
}
