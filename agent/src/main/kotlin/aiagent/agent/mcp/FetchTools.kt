package aiagent.agent.mcp

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import ai.koog.agents.core.tools.reflect.ToolSet
import aiagent.agent.trace.AgentTraces

/** Jedno pobranie. Strona nie czeka na zgodę. Zapis, usunięcie i instalacja pytają osobno. */
class FetchTools(
    private val fetches: PendingFetches,
    private val onPending: () -> Unit = {},
) : ToolSet {
    @Tool("fetch_url")
    @LLMDescription(
        "Pobiera stronę http lub https od razu, bez zatwierdzenia. " +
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
