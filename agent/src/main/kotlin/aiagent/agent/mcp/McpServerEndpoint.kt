package aiagent.agent.mcp

/**
 * Szew na oficjalny serwer MCP. Etap 1 nie otwiera klienta MCP
 * i nie dokłada SDK (`io.modelcontextprotocol:kotlin-sdk:0.16.0`) na classpath.
 * Gotowy serwer podepnie się tutaj później, bez przebudowy modułów.
 */
interface McpServerEndpoint {
    val endpoint: String
}
