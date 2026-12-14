package aiagent.agent.router

/**
 * Wybór dostawcy. Ustawione `MODEL_PROVIDER` obowiązuje każde wywołanie.
 * Pusta wartość zostawia Ollamę, a [taskNeedsCloudModel] może wskazać chmurę.
 * Pusty klucz chmurowy zostawia Ollamę.
 */
enum class ModelProviderKind {
    OLLAMA,
    OPENAI,
    ANTHROPIC,
}

class ModelSelection(
    val provider: ModelProviderKind,
    val modelId: String,
    val ollamaBaseUrl: String,
    val apiKey: String?,
    val missingKeyFor: ModelProviderKind?,
) {
    val providerName: String
        get() = when (provider) {
            ModelProviderKind.OLLAMA -> "ollama"
            ModelProviderKind.OPENAI -> "openai"
            ModelProviderKind.ANTHROPIC -> "anthropic"
        }

    val startupNote: String?
        get() = when (missingKeyFor) {
            ModelProviderKind.OPENAI -> "MODEL_PROVIDER=openai, ale OPENAI_API_KEY jest puste. Zostaje Ollama."
            ModelProviderKind.ANTHROPIC -> "MODEL_PROVIDER=anthropic, ale ANTHROPIC_API_KEY jest puste. Zostaje Ollama."
            ModelProviderKind.OLLAMA, null -> null
        }
}

fun selectModel(env: (String) -> String?): ModelSelection {
    val ollamaBaseUrl = env("OLLAMA_BASE_URL").orNonBlank(DEFAULT_OLLAMA_BASE_URL)
    val ollamaModel = env("OLLAMA_MODEL").orNonBlank(DEFAULT_OLLAMA_MODEL)
    val requested = parseProvider(env("MODEL_PROVIDER"))
    return when (requested) {
        ModelProviderKind.OPENAI -> cloudOrOllama(
            key = env("OPENAI_API_KEY"),
            model = env("OPENAI_MODEL").orNonBlank(DEFAULT_OPENAI_MODEL),
            provider = ModelProviderKind.OPENAI,
            ollamaBaseUrl = ollamaBaseUrl,
            ollamaModel = ollamaModel,
        )
        ModelProviderKind.ANTHROPIC -> cloudOrOllama(
            key = env("ANTHROPIC_API_KEY"),
            model = env("ANTHROPIC_MODEL").orNonBlank(DEFAULT_ANTHROPIC_MODEL),
            provider = ModelProviderKind.ANTHROPIC,
            ollamaBaseUrl = ollamaBaseUrl,
            ollamaModel = ollamaModel,
        )
        ModelProviderKind.OLLAMA -> ModelSelection(
            provider = ModelProviderKind.OLLAMA,
            modelId = ollamaModel,
            ollamaBaseUrl = ollamaBaseUrl,
            apiKey = null,
            missingKeyFor = null,
        )
    }
}

/**
 * Puste `MODEL_PROVIDER` zostawia Ollamę. Trudne zadanie idzie do OpenAI,
 * a gdy brakuje jego klucza — do Anthropic. Jawne `MODEL_PROVIDER` wygrywa.
 */
fun selectModelForTurn(env: (String) -> String?, userTurn: String): ModelSelection {
    if (!env("MODEL_PROVIDER").isNullOrBlank()) return selectModel(env)
    val local = selectModel(env)
    if (!taskNeedsCloudModel(userTurn)) return local
    return cloudForHardTask(env) ?: local
}

internal fun parseProvider(raw: String?): ModelProviderKind = when (raw?.trim()?.lowercase()) {
    "openai" -> ModelProviderKind.OPENAI
    "anthropic" -> ModelProviderKind.ANTHROPIC
    else -> ModelProviderKind.OLLAMA
}

internal fun cloudForHardTask(env: (String) -> String?): ModelSelection? {
    val ollamaBaseUrl = env("OLLAMA_BASE_URL").orNonBlank(DEFAULT_OLLAMA_BASE_URL)
    val openAiKey = env("OPENAI_API_KEY")?.trim()?.takeIf { it.isNotEmpty() }
    if (openAiKey != null) {
        return ModelSelection(
            provider = ModelProviderKind.OPENAI,
            modelId = env("OPENAI_MODEL").orNonBlank(DEFAULT_OPENAI_MODEL),
            ollamaBaseUrl = ollamaBaseUrl,
            apiKey = openAiKey,
            missingKeyFor = null,
        )
    }
    val anthropicKey = env("ANTHROPIC_API_KEY")?.trim()?.takeIf { it.isNotEmpty() }
    if (anthropicKey != null) {
        return ModelSelection(
            provider = ModelProviderKind.ANTHROPIC,
            modelId = env("ANTHROPIC_MODEL").orNonBlank(DEFAULT_ANTHROPIC_MODEL),
            ollamaBaseUrl = ollamaBaseUrl,
            apiKey = anthropicKey,
            missingKeyFor = null,
        )
    }
    return null
}

private fun cloudOrOllama(
    key: String?,
    model: String,
    provider: ModelProviderKind,
    ollamaBaseUrl: String,
    ollamaModel: String,
): ModelSelection {
    val present = key?.trim()?.takeIf { it.isNotEmpty() }
    if (present == null) {
        return ModelSelection(
            provider = ModelProviderKind.OLLAMA,
            modelId = ollamaModel,
            ollamaBaseUrl = ollamaBaseUrl,
            apiKey = null,
            missingKeyFor = provider,
        )
    }
    return ModelSelection(
        provider = provider,
        modelId = model,
        ollamaBaseUrl = ollamaBaseUrl,
        apiKey = present,
        missingKeyFor = null,
    )
}

private fun String?.orNonBlank(fallback: String): String = this?.trim()?.takeIf { it.isNotEmpty() } ?: fallback

const val DEFAULT_OLLAMA_BASE_URL: String = "http://localhost:11434"
const val DEFAULT_OLLAMA_MODEL: String = "llama3.2"
const val DEFAULT_OPENAI_MODEL: String = "gpt-4o-mini"
const val DEFAULT_ANTHROPIC_MODEL: String = "claude-haiku-4-5"
