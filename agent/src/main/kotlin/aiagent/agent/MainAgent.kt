package aiagent.agent

/** Jedno przejście rozmowy. Implementacja etapu 1 woła Kooga i Ollamę. */
fun interface MainAgent {
    suspend fun reply(userTurn: String): String
}
