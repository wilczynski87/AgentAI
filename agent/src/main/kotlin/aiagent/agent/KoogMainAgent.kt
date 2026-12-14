package aiagent.agent

import ai.koog.agents.core.agent.AIAgent
import ai.koog.utils.io.use
import aiagent.agent.router.ChosenModelRouter
import aiagent.agent.router.ModelRouter
import aiagent.agent.router.selectModel

/**
 * Główny agent. Jedno wywołanie Kooga idzie do dostawcy wybranego przy starcie.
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
        val agent = AIAgent(
            promptExecutor = router.executor(),
            llmModel = router.model(),
            systemPrompt = SYSTEM_PROMPT,
            id = "main",
        )
        return agent.use { it.run(userTurn) }
    }

    companion object {
        private const val SYSTEM_PROMPT: String =
            "Jesteś głównym agentem. Odpowiadaj zwięźle w języku użytkownika."

        fun fromEnvironment(env: (String) -> String? = { name -> System.getenv(name) }): KoogMainAgent =
            KoogMainAgent(ChosenModelRouter(selectModel(env)))
    }
}
