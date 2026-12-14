package aiagent.agent.router

import ai.koog.prompt.executor.ollama.client.OllamaClient

/**
 * Szew routera modeli. Etap 1 zawsze oddaje jednego klienta Ollama z Kooga.
 * Nie wybiera modelu według polityki i nie woła innych dostawców.
 */
interface ModelRouter {
    val modelId: String

    fun ollamaClient(): OllamaClient
}

class SingleOllamaRouter(
    private val baseUrl: String,
    override val modelId: String,
) : ModelRouter {
    private val client: OllamaClient by lazy { OllamaClient(baseUrl) }

    override fun ollamaClient(): OllamaClient = client
}
