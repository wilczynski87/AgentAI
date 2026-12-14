package aiagent.agent.router

/**
 * Jednorazowy wybór dostawcy. To nie jest polityka routingu: jedna wartość
 * `MODEL_PROVIDER` na start procesu. Pusty klucz chmurowy zostawia Ollamę.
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

internal fun parseProvider(raw: String?): ModelProviderKind = when (raw?.trim()?.lowercase()) {
    "openai" -> ModelProviderKind.OPENAI
    "anthropic" -> ModelProviderKind.ANTHROPIC
    else -> ModelProviderKind.OLLAMA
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
