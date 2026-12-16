package aiagent.app

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.Prompt
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import aiagent.agent.KoogMainAgent
import aiagent.agent.approval.ApprovalRecorder
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.filesystem.WriteApprovalSink
import aiagent.agent.mcp.PendingFetches
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.mcp.ShellCommandRunner
import aiagent.agent.prompt.EnglishPrompt
import aiagent.agent.prompt.ModelEnglishPrompt
import aiagent.agent.prompt.POLISH_REPLY
import aiagent.agent.router.ModelRouter
import aiagent.agent.router.PreparedTurn
import aiagent.agent.subagent.CodingAgent
import aiagent.agent.subagent.ResearchAgent
import aiagent.agent.subagent.SystemAgent
import ai.koog.prompt.executor.ollama.client.OllamaModels
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Path

class EnglishPromptTest {
    @Test
    fun modelSeesCorrectedEnglishAndTheChatReplyStaysPolish() {
        val executor = RecordingExecutor()
        val router = object : ModelRouter {
            override val providerName: String = "test"
            override val modelId: String = "test"
            override val startupNote: String? = null
            override fun executor(): PromptExecutor = executor
            override fun model(): LLModel = OllamaModels.Meta.LLAMA_3_2
        }
        val agent = KoogMainAgent(
            router = router,
            approvals = ApprovalRecorder {},
            files = LocalFilesystem(Path.of("."), WriteApprovalSink { "unused" }),
            commands = PendingShellCommands(null, WriteApprovalSink { "unused" }),
            fetches = PendingFetches(null, WriteApprovalSink { "unused" }),
            coding = object : CodingAgent {
                override suspend fun handle(task: String): String = "nie-kod"
            },
            research = object : ResearchAgent {
                override suspend fun handle(task: String): String = "nie-research"
            },
            system = object : SystemAgent {
                override suspend fun handle(task: String): String = "nie-system"
            },
            english = ModelEnglishPrompt(router),
        )
        val reply = runBlocking { agent.reply("napisz ogloszenie o koparke") }
        assertEquals("Ogłoszenie: koparka do wynajęcia.", reply)
        assertTrue(executor.translation.contains("ogloszenie"))
        assertTrue(executor.task.contains("advertisement about an excavator"))
        assertFalse(executor.task.contains("ogloszenie"))
        assertTrue(executor.taskSystem.contains(POLISH_REPLY))
    }

    @Test
    fun explicitCommandIsNotTranslatedBeforeTheApproval() {
        val executor = RecordingExecutor()
        val router = object : ModelRouter {
            override val providerName: String = "test"
            override val modelId: String = "test"
            override val startupNote: String? = null
            override fun executor(): PromptExecutor = executor
            override fun model(): LLModel = OllamaModels.Meta.LLAMA_3_2
        }
        val board = InMemoryTaskBoard()
        val commands = PendingShellCommands(
            runner = ShellCommandRunner { error("przed zgodą") },
            approvals = board.asCommandApprovalSink(),
        )
        val agent = KoogMainAgent(
            router = router,
            approvals = ApprovalRecorder {},
            files = LocalFilesystem(Path.of("."), WriteApprovalSink { "unused" }),
            commands = commands,
            fetches = PendingFetches(null, WriteApprovalSink { "unused" }),
            coding = object : CodingAgent {
                override suspend fun handle(task: String): String = "nie-kod"
            },
            research = object : ResearchAgent {
                override suspend fun handle(task: String): String = "nie-research"
            },
            system = aiagent.agent.subagent.KoogSystemAgent(router, commands),
        )
        val reply = runBlocking { agent.reply("Uruchom w terminalu: echo ok") }
        assertTrue(reply.contains("Czeka na zatwierdzenie"))
        assertTrue(executor.userTexts.isEmpty())
        assertEquals("Polecenie: echo ok", board.list().single().operation)
    }

    @Test
    fun oneRouterCallSuppliesEnglishAndTheAnswerDoesNotTranslateAgain() {
        val executor = RecordingExecutor()
        var prepares = 0
        val router = object : ModelRouter {
            override val providerName: String = "openrouter"
            override val modelId: String = "google/gemma-4-31b-it:free"
            override val startupNote: String? = null
            override suspend fun prepare(userTurn: String): PreparedTurn {
                prepares += 1
                assertEquals("napisz ogloszenie o koparke", userTurn)
                return PreparedTurn(this, "Write an advertisement about an excavator.")
            }
            override fun executor(): PromptExecutor = executor
            override fun model(): LLModel = OllamaModels.Meta.LLAMA_3_2.copy(id = modelId)
        }
        val agent = KoogMainAgent(
            router = router,
            approvals = ApprovalRecorder {},
            files = LocalFilesystem(Path.of("."), WriteApprovalSink { "unused" }),
            commands = PendingShellCommands(null, WriteApprovalSink { "unused" }),
            fetches = PendingFetches(null, WriteApprovalSink { "unused" }),
            coding = object : CodingAgent {
                override suspend fun handle(task: String): String = "nie-kod"
            },
            research = object : ResearchAgent {
                override suspend fun handle(task: String): String = "nie-research"
            },
            system = object : SystemAgent {
                override suspend fun handle(task: String): String = "nie-system"
            },
            english = EnglishPrompt { error("drugie tłumaczenie") },
        )
        val reply = runBlocking { agent.reply("napisz ogloszenie o koparke") }
        assertEquals(1, prepares)
        assertEquals("Ogłoszenie: koparka do wynajęcia.", reply)
        assertEquals(listOf("Write an advertisement about an excavator."), executor.userTexts)
        assertTrue(executor.taskSystem.contains(POLISH_REPLY))
        assertFalse(executor.userTexts.any { it.contains("ogloszenie") })
    }

    private class RecordingExecutor : PromptExecutor() {
        val userTexts = mutableListOf<String>()
        var translation: String = ""
        var task: String = ""
        var taskSystem: String = ""

        override suspend fun execute(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>,
        ): Message.Assistant {
            val user = prompt.messages.filterIsInstance<Message.User>().joinToString("\n") { it.textContent() }
            val system = prompt.messages.filterIsInstance<Message.System>().joinToString("\n") { it.textContent() }
            userTexts += user
            val reply = if (system.contains("Correct the spelling")) {
                translation = user
                "Write an advertisement about an excavator."
            } else {
                task = user
                taskSystem = system
                "Ogłoszenie: koparka do wynajęcia."
            }
            return Message.Assistant(reply, ResponseMetaInfo.Empty)
        }

        override fun executeStreaming(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>,
        ): Flow<StreamFrame> = emptyFlow()

        override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult =
            error("moderacja nie jest używana")

        override fun close() = Unit
    }
}
