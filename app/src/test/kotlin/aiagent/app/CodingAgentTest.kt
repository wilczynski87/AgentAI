package aiagent.app

import aiagent.agent.KoogMainAgent
import aiagent.agent.approval.ApprovalRecorder
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.mcp.PendingFetches
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.router.ModelRouter
import aiagent.agent.subagent.CodingAgent
import aiagent.agent.subagent.KoogCodingAgent
import aiagent.agent.subagent.ResearchAgent
import aiagent.agent.subagent.SystemAgent
import aiagent.agent.subagent.isCodingTask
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
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CodingAgentTest {
    @Test
    fun mainAgentDelegatesAProgrammingTask() {
        val seen = mutableListOf<String>()
        val coding = object : CodingAgent {
            override suspend fun handle(task: String): String {
                seen += task
                return "oddane-kodowi"
            }
        }
        val agent = KoogMainAgent(
            router = UnusedRouter(),
            approvals = ApprovalRecorder {},
            files = LocalFilesystem(Path.of("."), unusedSink),
            commands = PendingShellCommands(null, unusedSink),
            fetches = PendingFetches(null, unusedSink),
            coding = coding,
            research = idleResearch,
            system = idleSystem,
        )
        val task = "Ostatnie wypowiedzi:\nuser: Dodaj funkcję w pliku Hello.kt"
        val reply = runBlocking { agent.reply(task) }
        assertEquals("oddane-kodowi", reply)
        assertEquals(listOf(task), seen)
        assertTrue(isCodingTask(task))
        assertFalse(isCodingTask("Podsumowanie:\nuser: Cześć"))
    }

    @Test
    fun codingWriteStaysPendingUntilApproved() = testApplication {
        val root = Files.createTempDirectory("coding-write")
        try {
            val target = root.resolve("note.txt")
            Files.writeString(target, "stara")
            val board = InMemoryTaskBoard()
            val files = LocalFilesystem(root, board.asWriteApprovalSink())
            val coding = KoogCodingAgent(
                router = UnusedRouter(),
                files = files,
                commands = PendingShellCommands(null, board.asCommandApprovalSink()),
            )
            application { module(agent = KoogMainAgent(
                router = UnusedRouter(),
                approvals = board.asApprovalRecorder(),
                files = files,
                commands = PendingShellCommands(null, board.asCommandApprovalSink()),
                fetches = PendingFetches(null, board.asFetchApprovalSink()),
                coding = coding,
                research = idleResearch,
                system = idleSystem,
            ), board = board, files = files) }

            val reply = runBlocking { coding.handle("Zapisz plik note.txt z treścią: nowa") }
            assertTrue(reply.contains("http://localhost:8080/approvals"))
            assertEquals("stara", Files.readString(target))
            val pending = board.list().single()
            assertEquals(TaskState.PENDING_APPROVAL, pending.state)
            assertEquals(PermissionLevel.WRITE, pending.requiredPermission)
            val page = client.get("/approvals").bodyAsText()
            assertTrue(page.substringBefore("<h2>Rozstrzygnięte</h2>").contains("Zapis pliku note.txt"))

            val approved = client.post("/api/approvals/${pending.id}/approve")
            assertEquals(HttpStatusCode.OK, approved.status)
            assertEquals("nowa", Files.readString(target))
        } finally {
            deleteTree(root)
        }
    }

    private fun deleteTree(root: Path) {
        if (!Files.exists(root)) return
        Files.walk(root).use { stream ->
            stream.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    private val unusedSink = aiagent.agent.filesystem.WriteApprovalSink { "unused" }

    private val idleResearch = object : ResearchAgent {
        override suspend fun handle(task: String): String = "nie-research"
    }

    private val idleSystem = object : SystemAgent {
        override suspend fun handle(task: String): String = "nie-system"
    }

    private class UnusedRouter : ModelRouter {
        override val providerName: String = "unused"
        override val modelId: String = "unused"
        override val startupNote: String? = null
        override fun executor(): ai.koog.prompt.executor.model.PromptExecutor = error("model nie jest wołany")
        override fun model(): ai.koog.prompt.llm.LLModel = error("model nie jest wołany")
    }
}
