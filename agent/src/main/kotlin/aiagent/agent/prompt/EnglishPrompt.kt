package aiagent.agent.prompt

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.utils.io.use
import aiagent.agent.router.ModelRouter
import aiagent.agent.trace.AgentTraces
import org.slf4j.LoggerFactory

/** Poprawia pisownię i oddaje tekst po angielsku, zanim trafi do modelu. */
fun interface EnglishPrompt {
    suspend fun prepare(text: String): String
}

/** Model poprawia pisownię i tłumaczy. Do odpowiedzi czatu ten tekst nie wraca. */
class ModelEnglishPrompt(
    private val router: ModelRouter,
) : EnglishPrompt {
    override suspend fun prepare(text: String): String {
        val source = text.trim()
        if (source.isEmpty()) return source
        val chosen = router.forTurn(source)
        val agent = AIAgent(
            promptExecutor = chosen.executor(),
            llmModel = chosen.model(),
            toolRegistry = ToolRegistry {},
            systemPrompt = TRANSLATE,
            id = "english",
        )
        val english = AgentTraces.model {
            agent.use { it.run(source.take(LIMIT)) }
        }.trim().trim('"')
        log.info("Prompt użytkownika idzie do modelu po angielsku")
        return english.ifEmpty { source }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(ModelEnglishPrompt::class.java)
        private const val LIMIT: Int = 6000
        private const val TRANSLATE: String =
            "Correct the spelling of the user message and translate it to English. " +
                "Keep URLs, file paths, shell commands, and code unchanged. " +
                "Return only the corrected English text."
    }
}

const val POLISH_REPLY: String = "Odpowiadaj po polsku."

/** Ostatnia linia promptu odpowiedzi. Zadanie jest po angielsku, czat ma zostać po polsku. */
const val POLISH_ANSWER_INSTRUCTION: String =
    "Answer in Polish only. The chat reply must be Polish."
