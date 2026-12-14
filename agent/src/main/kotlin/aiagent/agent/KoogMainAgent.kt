package aiagent.agent

import ai.koog.agents.core.agent.AIAgent
import ai.koog.prompt.executor.llms.MultiLLMPromptExecutor
import ai.koog.prompt.executor.ollama.client.OllamaModels
import ai.koog.utils.io.use
import aiagent.agent.router.SingleOllamaRouter

/**
 * Główny agent. Jedno wywołanie Kooga idzie do Ollamy.
 *
 * Stabilne API Kooga 1.4.0 to [MultiLLMPromptExecutor] i `OllamaClient`.
 * `simpleOllamaAIExecutor` jest tylko w artefakcie beta `prompt-executor-llms-all`,
 * więc etap 1 go nie używa.
 */
class KoogMainAgent(
    private val router: SingleOllamaRouter,
) : MainAgent {
    override suspend fun reply(userTurn: String): String {
        val model = OllamaModels.Meta.LLAMA_3_2.copy(id = router.modelId)
        val agent = AIAgent(
            promptExecutor = MultiLLMPromptExecutor(router.ollamaClient()),
            llmModel = model,
            systemPrompt = SYSTEM_PROMPT,
            id = "main",
        )
        return agent.use { it.run(userTurn) }
    }

    companion object {
        const val DEFAULT_BASE_URL: String = "http://localhost:11434"
        const val DEFAULT_MODEL_ID: String = "llama3.2"

        private const val SYSTEM_PROMPT: String =
            "Jesteś głównym agentem. Odpowiadaj zwięźle w języku użytkownika."

        fun fromEnvironment(env: (String) -> String? = { name -> System.getenv(name) }): KoogMainAgent {
            val baseUrl = env("OLLAMA_BASE_URL").orBlankDefault(DEFAULT_BASE_URL)
            val modelId = env("OLLAMA_MODEL").orBlankDefault(DEFAULT_MODEL_ID)
            return KoogMainAgent(SingleOllamaRouter(baseUrl, modelId))
        }

        private fun String?.orBlankDefault(fallback: String): String =
            this?.takeIf { it.isNotBlank() } ?: fallback
    }
}
