package aiagent.agent.router

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.tools.ToolRegistry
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
import ai.koog.utils.io.use
import aiagent.agent.trace.AgentTraces
import java.util.concurrent.ConcurrentHashMap
import org.slf4j.LoggerFactory

/**
 * Szew dostawcy modelu. Jawne `MODEL_PROVIDER` buduje jednego klienta.
 * Pusta wartość pyta darmowy model online, kto ma odpowiedzieć.
 */
interface ModelRouter {
    val providerName: String
    val modelId: String
    val startupNote: String?

    fun forTurn(userTurn: String): ModelRouter = this

    /**
     * Jedna decyzja dla tej wypowiedzi.
     * `english` ustawione oznacza, że tłumaczenie już jest i drugie wywołanie nie jest potrzebne.
     */
    suspend fun prepare(userTurn: String): PreparedTurn = PreparedTurn(forTurn(userTurn), null)

    fun executor(): PromptExecutor

    fun model(): LLModel
}

class PreparedTurn(
    val router: ModelRouter,
    val english: String?,
)

fun modelRouter(
    env: (String) -> String?,
    classify: (suspend (String) -> String)? = null,
): ModelRouter {
    if (!env("MODEL_PROVIDER").isNullOrBlank()) return ChosenModelRouter(selectModel(env))
    val key = env("OPENROUTER_API_KEY")?.trim()?.takeIf { it.isNotEmpty() }
    if (key == null) {
        return ChosenModelRouter(
            selectModel { name -> if (name == "MODEL_PROVIDER") "ollama" else env(name) },
            note = "Brak OPENROUTER_API_KEY. Zostaje Ollama. Reguły słów kluczowych nie wybierają modelu.",
        )
    }
    return FreeOnlineModelRouter(env, classify ?: { text -> askFreeRouter(env, text) })
}

class FreeOnlineModelRouter(
    private val env: (String) -> String?,
    private val classify: suspend (String) -> String,
) : ModelRouter {
    private val ollama = ChosenModelRouter(
        selectModel { name -> if (name == "MODEL_PROVIDER") "ollama" else env(name) },
    )
    private val clients = ConcurrentHashMap<String, ChosenModelRouter>()

    override val providerName: String = "openrouter"
    override val modelId: String = DEFAULT_ROUTER_MODEL
    override val startupNote: String? =
        "Jedno wywołanie darmowego modelu $DEFAULT_ROUTER_MODEL wybiera model i poprawia tekst na angielski. " +
            "Ollama dostaje zadanie tylko wtedy, gdy ten model uzna je za łatwe i szybkie. " +
            "W pozostałych przypadkach odpowiada darmowy model. Płatne modele nie są domyślne."

    override suspend fun prepare(userTurn: String): PreparedTurn {
        val raw = try {
            classify(userTurn)
        } catch (error: Exception) {
            log.warn("Router online nie wybrał modelu ({})", error.javaClass.simpleName)
            ""
        }
        val route = parseOnlineRoute(raw, userTurn, freeAnswerModel(env))
        val chosen = if (route.easyAndFast) ollama else client(route.freeModelId)
        log.info(
            "Router online: łatwe i szybkie={}, odpowiedź={} ({})",
            route.easyAndFast,
            chosen.providerName,
            chosen.modelId,
        )
        return PreparedTurn(chosen, route.english)
    }

    override fun executor(): PromptExecutor = client(modelId).executor()

    override fun model(): LLModel = client(modelId).model()

    private fun client(modelId: String): ChosenModelRouter =
        clients.computeIfAbsent(modelId) { id ->
            ChosenModelRouter(openRouterSelection(env, id))
        }

    private companion object {
        private val log = LoggerFactory.getLogger(FreeOnlineModelRouter::class.java)
    }
}

internal suspend fun askFreeRouter(env: (String) -> String?, text: String): String {
    val chosen = ChosenModelRouter(openRouterSelection(env, DEFAULT_ROUTER_MODEL))
    val agent = AIAgent(
        promptExecutor = chosen.executor(),
        llmModel = chosen.model(),
        toolRegistry = ToolRegistry {},
        systemPrompt = routerPrompt(freeAnswerModel(env)),
        id = "router",
    )
    return AgentTraces.model {
        agent.use { it.run(text.take(ROUTER_INPUT_LIMIT)) }
    }.trim()
}

class ChosenModelRouter(
    private val selection: ModelSelection,
    note: String? = selection.startupNote,
) : ModelRouter {
    override val providerName: String = selection.providerName
    override val modelId: String = selection.modelId
    override val startupNote: String? = note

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

private const val ROUTER_INPUT_LIMIT: Int = 6000
