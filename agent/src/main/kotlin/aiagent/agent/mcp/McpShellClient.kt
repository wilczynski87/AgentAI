package aiagent.agent.mcp

/**
 * Klient oficjalnego Kotlin MCP SDK.
 * Serwer to gotowy `mcp-server-commands` (narzędzie `run_process`), nie kod z tego repozytorium.
 * Adres w Compose wskazuje kontener, więc polecenie nie rusza na hoście.
 */
class McpShellClient(
    override val endpoint: String,
) : McpServerEndpoint, ShellCommandRunner {
    override suspend fun run(commandLine: String): String = try {
        callMcpTool(endpoint, "run_process", mapOf("command_line" to commandLine))
    } catch (_: McpCallFailed) {
        throw ShellCommandFailed()
    }
}

/** Pusty adres oznacza brak poleceń. Nie podstawiamy powłoki hosta. */
fun shellRunner(env: (String) -> String?): ShellCommandRunner? {
    val endpoint = env("MCP_SHELL_URL")?.trim().orEmpty()
    if (endpoint.isEmpty()) return null
    return McpShellClient(endpoint)
}
