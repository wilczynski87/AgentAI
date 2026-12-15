package aiagent.agent.mcp

/**
 * Klient oficjalnego serwera `mcp-server-fetch` (narzędzie `fetch`).
 * To nie jest serwer z tego repozytorium. Adres w Compose wskazuje osobny kontener.
 */
class McpFetchClient(
    override val endpoint: String,
) : McpServerEndpoint, PageFetcher {
    override suspend fun fetch(url: String): String = try {
        callMcpTool(
            endpoint,
            "fetch",
            mapOf("url" to url, "max_length" to MAX_PAGE_CHARS),
        )
    } catch (_: McpCallFailed) {
        throw FetchFailed()
    }

    private companion object {
        private const val MAX_PAGE_CHARS: Int = 4000
    }
}

/** Pusty adres oznacza brak pobierania. Nie pobieramy strony z procesu agenta. */
fun pageFetcher(env: (String) -> String?): PageFetcher? {
    val endpoint = env("MCP_FETCH_URL")?.trim().orEmpty()
    if (endpoint.isEmpty()) return null
    return McpFetchClient(endpoint)
}
