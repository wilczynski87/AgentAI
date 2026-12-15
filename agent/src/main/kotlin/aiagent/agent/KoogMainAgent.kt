package aiagent.agent

import ai.koog.agents.core.agent.AIAgent
import ai.koog.utils.io.use
import aiagent.agent.router.ModelRouter
import aiagent.agent.router.modelRouter
import org.slf4j.LoggerFactory

/**
 * Główny agent. Jawne `MODEL_PROVIDER` idzie do jednego klienta.
 * Pusta wartość zostawia Ollamę i woła chmurę tylko dla trudnego zadania.
 *
 * Stabilne API Kooga 1.4.0 to [ai.koog.prompt.executor.llms.MultiLLMPromptExecutor]
 * oraz `OllamaClient`, `OpenAILLMClient` i `AnthropicLLMClient`.
 * Funkcje `simpleOllamaAIExecutor`, `simpleOpenAIExecutor` i `simpleAnthropicExecutor`
 * są tylko w artefakcie beta `prompt-executor-llms-all`, więc etap 1 ich nie używa.
 */
class KoogMainAgent(
    private val router: ModelRouter,
) : MainAgent {
    val providerName: String = router.providerName
    val modelId: String = router.modelId
    val startupNote: String? = router.startupNote

    override suspend fun reply(userTurn: String): String {
        val chosen = router.forTurn(userTurn)
        log.info("Wybrany dostawca: {}", chosen.providerName)
        val agent = AIAgent(
            promptExecutor = chosen.executor(),
            llmModel = chosen.model(),
            systemPrompt = SYSTEM_PROMPT,
            id = "main",
        )
        return agent.use { it.run(userTurn) }
    }

    companion object {
        private val log = LoggerFactory.getLogger(KoogMainAgent::class.java)

        private const val SYSTEM_PROMPT: String =
            "Jesteś głównym agentem. Odpowiadaj zwięźle w języku użytkownika."

        fun fromEnvironment(env: (String) -> String? = { name -> System.getenv(name) }): KoogMainAgent =
            KoogMainAgent(modelRouter(env))
    }
}
