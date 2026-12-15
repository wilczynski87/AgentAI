package aiagent.agent.router

import ai.koog.prompt.executor.clients.anthropic.AnthropicLLMClient
import ai.koog.prompt.executor.clients.anthropic.AnthropicModels
import ai.koog.prompt.executor.clients.openai.OpenAIClientSettings
import ai.koog.prompt.executor.clients.openai.OpenAILLMClient
import ai.koog.prompt.executor.clients.openai.OpenAIModels
import ai.koog.prompt.executor.llms.MultiLLMPromptExecutor
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.executor.ollama.client.OllamaClient
import ai.koog.prompt.executor.ollama.client.OllamaModels
import ai.koog.prompt.llm.LLModel

/**
 * Szew dostawcy modelu. Jawne `MODEL_PROVIDER` buduje jednego klienta.
 * Pusta wartość zostawia Ollamę i podmienia klienta tylko dla trudnego zadania.
 */
interface ModelRouter {
    val providerName: String
    val modelId: String
    val startupNote: String?

    fun forTurn(userTurn: String): ModelRouter = this

    fun executor(): PromptExecutor

    fun model(): LLModel
}

fun modelRouter(env: (String) -> String?): ModelRouter {
    if (!env("MODEL_PROVIDER").isNullOrBlank()) return ChosenModelRouter(selectModel(env))
    return DifficultyModelRouter(env)
}

class DifficultyModelRouter(
    private val env: (String) -> String?,
) : ModelRouter {
    private val local = ChosenModelRouter(selectModel(env))
    private val cloud = cloudForHardTask(env)?.let { ChosenModelRouter(it) }

    override val providerName: String = local.providerName
    override val modelId: String = local.modelId
    override val startupNote: String? = cloud?.let {
        "MODEL_PROVIDER nie jest ustawione. Krótki czat i proste pytania zostają na Ollamie. " +
            "Trudne zadanie, także poza kodem, idzie do ${it.providerName}."
    }

    override fun forTurn(userTurn: String): ModelRouter =
        if (cloud != null && taskNeedsCloudModel(userTurn)) cloud else local

    override fun executor(): PromptExecutor = local.executor()

    override fun model(): LLModel = local.model()
}

class ChosenModelRouter(
    private val selection: ModelSelection,
) : ModelRouter {
    override val providerName: String = selection.providerName
    override val modelId: String = selection.modelId
    override val startupNote: String? = selection.startupNote

    private val promptExecutor: PromptExecutor by lazy {
        when (selection.provider) {
            ModelProviderKind.OLLAMA -> MultiLLMPromptExecutor(OllamaClient(selection.ollamaBaseUrl))
            ModelProviderKind.OPENROUTER -> MultiLLMPromptExecutor(
                OpenAILLMClient(
                    apiKey = requireNotNull(selection.apiKey),
                    settings = OpenAIClientSettings(
                        baseUrl = OPENROUTER_API_BASE,
                        chatCompletionsPath = "chat/completions",
                    ),
                ),
            )
            ModelProviderKind.OPENAI -> MultiLLMPromptExecutor(
                OpenAILLMClient(apiKey = requireNotNull(selection.apiKey)),
            )
            ModelProviderKind.ANTHROPIC -> MultiLLMPromptExecutor(
                AnthropicLLMClient(apiKey = requireNotNull(selection.apiKey)),
            )
        }
    }

    override fun executor(): PromptExecutor = promptExecutor

    override fun model(): LLModel = when (selection.provider) {
        ModelProviderKind.OLLAMA -> OllamaModels.Meta.LLAMA_3_2.copy(id = selection.modelId)
        ModelProviderKind.OPENROUTER -> OpenAIModels.Chat.GPT4oMini.copy(id = selection.modelId)
        ModelProviderKind.OPENAI -> OpenAIModels.Chat.GPT4oMini.copy(id = selection.modelId)
        ModelProviderKind.ANTHROPIC -> AnthropicModels.Haiku_4_5.copy(id = selection.modelId)
    }
}
