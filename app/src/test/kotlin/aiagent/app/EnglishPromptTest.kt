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
import aiagent.agent.prompt.POLISH_ANSWER_INSTRUCTION
import aiagent.agent.prompt.POLISH_REPLY
import aiagent.agent.prompt.replyNeedsPolishRewrite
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
        val ran = mutableListOf<String>()
        val board = InMemoryTaskBoard()
        val commands = PendingShellCommands(
            runner = ShellCommandRunner { command ->
                ran += command
                "ok"
            },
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
        assertTrue(reply.contains("ok"))
        assertFalse(reply.contains("Czeka na zatwierdzenie"))
        assertTrue(executor.userTexts.isEmpty())
        assertEquals(listOf("echo ok"), ran)
        assertTrue(board.list().isEmpty())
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
        assertTrue(executor.userTexts.single().startsWith("Write an advertisement about an excavator."))
        assertTrue(executor.taskSystem.contains(POLISH_REPLY))
        assertTrue(executor.taskSystem.contains(POLISH_ANSWER_INSTRUCTION))
        assertFalse(executor.taskSystem.contains("The user message is English"))
        assertTrue(executor.userTexts.single().contains(POLISH_ANSWER_INSTRUCTION))
        assertFalse(executor.userTexts.any { it.contains("ogloszenie") })
    }

    @Test
    fun englishFreeModelReplyIsRewrittenToPolishByTheSameFreeModel() {
        val english = "I'll prepare a comprehensive, multi-step development plan for a public library " +
            "covering departments, staffing, a 5-year budget, and risk management. " +
            "Let me write this extensively."
        val executor = RecordingExecutor(englishAnswer = english)
        val freeId = "nvidia/nemotron-3-ultra-550b-a55b:free"
        val router = object : ModelRouter {
            override val providerName: String = "openrouter"
            override val modelId: String = freeId
            override val startupNote: String? = null
            override suspend fun prepare(userTurn: String): PreparedTurn =
                PreparedTurn(this, "Prepare a long plan for a public library.")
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
        val reply = runBlocking {
            agent.reply("Przygotuj długie opracowanie o bibliotece publicznej, działach i budżecie.")
        }
        assertEquals("Opracowanie biblioteki: działy, personel, budżet i ryzyko.", reply)
        assertFalse(replyNeedsPolishRewrite(reply))
        assertTrue(executor.userTexts.first().contains(POLISH_ANSWER_INSTRUCTION))
        assertTrue(executor.userTexts.last().contains("public library"))
        assertEquals(listOf(freeId, freeId), executor.modelIds)
        assertTrue(executor.systems.last().contains("Rewrite it into Polish"))
    }

    private class RecordingExecutor(
        private val englishAnswer: String? = null,
    ) : PromptExecutor() {
        val userTexts = mutableListOf<String>()
        val modelIds = mutableListOf<String>()
        val systems = mutableListOf<String>()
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
            modelIds += model.id
            systems += system
            val reply = when {
                system.contains("Correct the spelling") -> {
                    translation = user
                    "Write an advertisement about an excavator."
                }
                system.contains("Rewrite it into Polish") ->
                    "Opracowanie biblioteki: działy, personel, budżet i ryzyko."
                englishAnswer != null -> {
                    task = user
                    taskSystem = system
                    englishAnswer
                }
                else -> {
                    task = user
                    taskSystem = system
                    "Ogłoszenie: koparka do wynajęcia."
                }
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
