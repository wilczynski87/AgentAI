package aiagent.agent.mcp

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.sse.SSE
import io.modelcontextprotocol.kotlin.sdk.client.mcpStreamableHttp
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.CancellationException

/**
 * Klient oficjalnego Kotlin MCP SDK.
 * Serwer to gotowy `mcp-server-commands` (narzędzie `run_process`), nie kod z tego repozytorium.
 * Adres w Compose wskazuje kontener, więc polecenie nie rusza na hoście.
 */
class McpShellClient(
    override val endpoint: String,
) : McpServerEndpoint, ShellCommandRunner {
    override suspend fun run(commandLine: String): String {
        val http = HttpClient(CIO) {
            install(SSE)
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
                requestTimeoutMillis = 45_000
                socketTimeoutMillis = 45_000
            }
        }
        try {
            val client = http.mcpStreamableHttp(endpoint)
            try {
                val result = client.callTool("run_process", mapOf("command_line" to commandLine))
                return commandStdout(result)
            } finally {
                client.close()
            }
        } catch (failed: ShellCommandFailed) {
            throw failed
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw ShellCommandFailed()
        } finally {
            http.close()
        }
    }
}

/**
 * Serwer dokłada kod wyjścia jako osobny blok tekstu przed stdout.
 * Zwracamy stdout. Pusty wynik albo błąd zostawia zatwierdzenie w oczekiwaniu.
 */
internal fun commandStdout(result: CallToolResult): String {
    if (result.isError == true) throw ShellCommandFailed()
    val texts = result.content.filterIsInstance<TextContent>().map { it.text }
    val body = if (texts.size >= 2 && texts.first().trim().all { it.isDigit() }) {
        texts.drop(1)
    } else {
        texts
    }
    return body.joinToString(separator = "").trim()
}

/** Pusty adres oznacza brak poleceń. Nie podstawiamy powłoki hosta. */
fun shellRunner(env: (String) -> String?): ShellCommandRunner? {
    val endpoint = env("MCP_SHELL_URL")?.trim().orEmpty()
    if (endpoint.isEmpty()) return null
    return McpShellClient(endpoint)
}
