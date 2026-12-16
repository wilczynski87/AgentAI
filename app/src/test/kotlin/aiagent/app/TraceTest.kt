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
import aiagent.agent.mcp.PendingBrowser
import aiagent.agent.mcp.PendingFetches
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.router.ModelRouter
import aiagent.agent.subagent.CodingAgent
import aiagent.agent.subagent.ResearchAgent
import aiagent.agent.subagent.SystemAgent
import aiagent.agent.trace.AgentTraces
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import java.nio.file.Files
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TraceTest {
    @Test
    fun chatCreatesModelToolAndApprovalSpans() = testApplication {
        val exporter = InMemorySpanExporter.create()
        val provider = SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(exporter))
            .build()
        AgentTraces.installTracer(provider.get("aiagent"))
        val board = InMemoryTaskBoard()
        val root = Files.createTempDirectory("trace-write")
        val files = LocalFilesystem(root, board.asWriteApprovalSink())
        val agent = KoogMainAgent(
            router = object : ModelRouter {
                override val providerName: String = "script"
                override val modelId: String = "script"
                override val startupNote: String? = null
                override fun executor(): PromptExecutor = ScriptedExecutor()
                override fun model(): LLModel = OllamaModels.Meta.LLAMA_3_2
            },
            approvals = board.asApprovalRecorder(),
            files = files,
            commands = PendingShellCommands(null, board.asCommandApprovalSink()),
            fetches = PendingFetches(null, board.asFetchApprovalSink()),
            browser = PendingBrowser(null, board.asBrowserApprovalSink()),
            results = board.asOperationResults(),
            coding = object : CodingAgent {
                override suspend fun handle(task: String): String = error("kod")
            },
            research = object : ResearchAgent {
                override suspend fun handle(task: String): String = error("research")
            },
            system = object : SystemAgent {
                override suspend fun handle(task: String): String = error("system")
            },
        )
        application { module(agent = agent, board = board, files = files) }

        val chat = client.post("/v1/chat/completions") {
            contentType(ContentType.Application.Json)
            setBody("""{"model":"agent.main","messages":[{"role":"user","content":"Poproś o zatwierdzenie: span-test"}]}""")
        }
        assertEquals(HttpStatusCode.OK, chat.status)
        val pending = board.list().single { it.state == aiagent.core.task.TaskState.PENDING_APPROVAL }
        val approved = client.post("/api/approvals/${pending.id}/approve")
        assertEquals(HttpStatusCode.OK, approved.status)

        val spans = exporter.finishedSpanItems
        assertTrue(spans.any { it.name == "model.call" })
        val tool = spans.single { it.name == "tool.call" }
        assertEquals("write_file", tool.attributes.get(AttributeKey.stringKey("tool.name")))
        val decision = spans.single { it.name == "approval.decision" }
        assertEquals("approved", decision.attributes.get(AttributeKey.stringKey("decision")))
        assertEquals("nowa", Files.readString(root.resolve("note.txt")))
        provider.close()
        root.toFile().deleteRecursively()
    }

    private class ScriptedExecutor : PromptExecutor() {
        private var step = 0

        override suspend fun execute(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>,
        ): Message.Assistant {
            step += 1
            if (step == 1) {
                return Message.Assistant(
                    MessagePartCall(
                        id = "call-1",
                        tool = "write_file",
                        args = """{"path":"note.txt","content":"nowa"}""",
                    ),
                    ResponseMetaInfo.Empty,
                    "tool_calls",
                )
            }
            return Message.Assistant("gotowe", ResponseMetaInfo.Empty, "stop")
        }

        override fun executeStreaming(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>,
        ): Flow<StreamFrame> = emptyFlow()

        override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult =
            error("nieużywane")

        override fun close() = Unit
    }
}

private typealias MessagePartCall = ai.koog.prompt.message.MessagePart.Tool.Call
