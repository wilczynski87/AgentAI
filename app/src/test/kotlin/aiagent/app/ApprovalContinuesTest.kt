package aiagent.app

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.Prompt
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.executor.ollama.client.OllamaModels
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import aiagent.agent.KoogMainAgent
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.mcp.PageFetcher
import aiagent.agent.mcp.PendingBrowser
import aiagent.agent.mcp.PendingFetches
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.mcp.ShellCommandRunner
import aiagent.agent.memory.ChatTurn
import aiagent.agent.memory.ConversationMemory
import aiagent.agent.router.ModelRouter
import aiagent.agent.router.PreparedTurn
import aiagent.agent.subagent.CodingAgent
import aiagent.agent.subagent.KoogResearchAgent
import aiagent.agent.subagent.SystemAgent
import aiagent.core.task.TaskState
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.nio.file.Files
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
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
                    """{"model":"agent.main","messages":[{"role":"user","content":"Uruchom w terminalu: apt-get install curl"}]}""",
                )
            }
            assertEquals(HttpStatusCode.OK, first.status)
            assertEquals(0, calls)
            val pending = board.list().single { it.operation == "Polecenie: apt-get install curl" }
            assertEquals(TaskState.PENDING_APPROVAL, pending.state)
            assertEquals("echo-ok", pending.conversationId)

            val approved = client.post("/approvals/${pending.id}/approve")
            assertEquals(HttpStatusCode.Found, approved.status)
            assertEquals(1, calls)

            val stored = memory.replies.single { it.first == "echo-ok" && it.second.contains("Wynik") }
            assertTrue(stored.second.contains("Polecenie: apt-get install curl"))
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
            )
            val router = draftRouter("Szkic OLX: koparka kołowa do wynajęcia.")
            val agent = KoogMainAgent(
                router = router,
                approvals = board.asApprovalRecorder(),
                files = files,
                commands = commands,
                fetches = fetches,
                results = board.asOperationResults(),
                coding = object : CodingAgent {
                    override suspend fun handle(task: String): String = error("kod nie jest wołany")
                },
                research = KoogResearchAgent(router, fetches),
                system = object : SystemAgent {
                    override suspend fun handle(task: String): String = error("system nie jest wołany")
                },
                browser = PendingBrowser(null, board.asBrowserApprovalSink()),
            )
            application {
                module(
                    agent = agent,
                    board = board,
                    files = files,
                    commands = commands,
                    fetches = fetches,
                    memory = memory,
                )
            }

            val ask = "Na podstawie https://wypozyczalniafat.pl napisz ogłoszenie OLX o koparce"
            val first = client.post("/v1/chat/completions") {
                contentType(ContentType.Application.Json)
                header("X-Conversation-Id", "olx-draft")
                setBody("""{"model":"agent.main","messages":[{"role":"user","content":"$ask"}]}""")
            }
            assertEquals(HttpStatusCode.OK, first.status)
            assertTrue(first.bodyAsText().contains("Szkic OLX: koparka kołowa do wynajęcia."))
            assertEquals(listOf("https://wypozyczalniafat.pl"), fetched)
            assertTrue(board.list().isEmpty())
            val draft = memory.replies.single { it.first == "olx-draft" }
            assertEquals("Szkic OLX: koparka kołowa do wynajęcia.", draft.second)

            val again = fetches.stage("https://wypozyczalniafat.pl")
            assertEquals("Koparka kołowa do wynajęcia.", again)
            assertEquals(listOf("https://wypozyczalniafat.pl"), fetched)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun draftRouter(draft: String): ModelRouter {
        val executor = object : PromptExecutor() {
            override suspend fun execute(
                prompt: Prompt,
                model: LLModel,
                tools: List<ToolDescriptor>,
            ): Message.Assistant = Message.Assistant(draft, ResponseMetaInfo.Empty)

            override fun executeStreaming(
                prompt: Prompt,
                model: LLModel,
                tools: List<ToolDescriptor>,
            ): Flow<StreamFrame> = emptyFlow()

            override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult =
                error("moderacja nie jest używana")

            override fun close() = Unit
        }
        return object : ModelRouter {
            override val providerName: String = "test"
            override val modelId: String = "test"
            override val startupNote: String? = null
            override suspend fun prepare(userTurn: String): PreparedTurn =
                PreparedTurn(this, "Draft the OLX ad from the fetched page.")
            override fun executor(): PromptExecutor = executor
            override fun model(): LLModel = OllamaModels.Meta.LLAMA_3_2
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
