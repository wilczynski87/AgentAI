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
        "Prosi o pobranie jednej strony http lub https. Nie pobiera jej. " +
            "Tworzy jedno oczekujące zatwierdzenie. Strona jest pobierana dopiero po zatwierdzeniu.",
    )
    fun fetchUrl(
        @LLMDescription("Pełny adres http albo https, na przykład https://example.com")
        url: String,
    ): String = AgentTraces.tool("fetch_url") {
        val message = fetches.stage(url)
        if (message.contains("Czeka na zatwierdzenie")) onPending()
        message
    }
}
