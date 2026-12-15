package aiagent.agent.mcp

/** Jedna akcja przeglądarki. Wołana dopiero po zatwierdzeniu. */
interface BrowserSession {
    suspend fun open(url: String): String

    suspend fun click(target: String): String
}
