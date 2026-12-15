package aiagent.agent.mcp

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import ai.koog.agents.core.tools.reflect.ToolSet
import aiagent.agent.trace.AgentTraces

/** Jedno pobranie, jedno oczekujące zatwierdzenie. Samo narzędzie nie wychodzi do sieci. */
class FetchTools(
    private val fetches: PendingFetches,
    private val onPending: () -> Unit = {},
) : ToolSet {
    @Tool("fetch_url")
    @LLMDescription(
        "Prosi o pobranie strony http lub https. W jednym żądaniu użytkownika pierwsza strona " +
            "tworzy jedno zatwierdzenie. Kolejnych stron tego żądania nie pytaj drugi raz. " +
            "Gdy narzędzie powie, że krok się powtarza, zatrzymaj się.",
    )
    suspend fun fetchUrl(
        @LLMDescription("Pełny adres http albo https, na przykład https://example.com")
        url: String,
    ): String = AgentTraces.toolCall("fetch_url") {
        val message = fetches.resolve(url)
        if (message.contains("Czeka na zatwierdzenie")) onPending()
        message
    }
}
