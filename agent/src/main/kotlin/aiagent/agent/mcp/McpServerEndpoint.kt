package aiagent.agent.mcp

/**
 * Adres gotowego serwera MCP. Klient to [McpShellClient] (Kotlin MCP SDK).
 * Serwer poleceń to pakiet `mcp-server-commands`, nie kod z tego repozytorium.
 */
interface McpServerEndpoint {
    val endpoint: String
}
