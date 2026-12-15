package aiagent.agent.mcp

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.sse.SSE
import io.modelcontextprotocol.kotlin.sdk.client.mcpStreamableHttp
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import aiagent.agent.trace.AgentTraces
import kotlinx.coroutines.CancellationException

/** Wywołanie narzędzia MCP nie doszło do skutku. Bez treści, żeby nie wypisać argumentów ani wyniku. */
class McpCallFailed : Exception()

/**
 * Jedno wywołanie gotowego serwera MCP przez Streamable HTTP.
 * Nie loguje argumentów ani treści odpowiedzi.
 */
internal suspend fun callMcpTool(
    endpoint: String,
    tool: String,
    arguments: Map<String, Any?>,
    timeoutMillis: Long = 45_000,
): String = AgentTraces.toolCall(tool) {
    val http = HttpClient(CIO) {
        install(SSE)
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = timeoutMillis
            socketTimeoutMillis = timeoutMillis
        }
    }
    try {
        val client = http.mcpStreamableHttp(endpoint)
        try {
            return@toolCall toolResultText(client.callTool(tool, arguments))
        } finally {
            client.close()
        }
    } catch (failed: McpCallFailed) {
        throw failed
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        throw McpCallFailed()
    } finally {
        http.close()
    }
}

/**
 * Tekst wyniku. Serwer poleceń dokłada kod wyjścia jako osobny blok przed stdout.
 * Błąd narzędzia zostawia zatwierdzenie w oczekiwaniu.
 */
internal fun toolResultText(result: CallToolResult): String {
    if (result.isError == true) throw McpCallFailed()
    val texts = result.content.filterIsInstance<TextContent>().map { it.text }
    val body = if (texts.size >= 2 && texts.first().trim().all { it.isDigit() }) {
        texts.drop(1)
    } else {
        texts
    }
    return body.joinToString(separator = "").trim()
}
