package aiagent.agent.mcp

/**
 * Klient oficjalnego `@playwright/mcp` (narzędzia `browser_navigate` i `browser_click`).
 * To nie jest serwer z tego repozytorium. Adres w Compose wskazuje osobny kontener.
 * Zwykły odczyt tekstu strony zostaje przy `fetch_url`.
 */
class McpBrowserClient(
    override val endpoint: String,
) : McpServerEndpoint, BrowserSession {
    override suspend fun open(url: String): String = call("browser_navigate", mapOf("url" to url))

    override suspend fun click(target: String): String = call(
        "browser_click",
        mapOf("element" to target, "target" to target),
    )

    private suspend fun call(tool: String, arguments: Map<String, Any?>): String = try {
        callMcpTool(endpoint, tool, arguments, timeoutMillis = 90_000)
    } catch (_: McpCallFailed) {
        throw BrowserFailed()
    }
}

/** Pusty adres oznacza brak przeglądarki. Nie otwieramy jej z procesu agenta. */
fun browserSession(env: (String) -> String?): BrowserSession? {
    val endpoint = env("MCP_PLAYWRIGHT_URL")?.trim().orEmpty()
    if (endpoint.isEmpty()) return null
    return McpBrowserClient(endpoint)
}
