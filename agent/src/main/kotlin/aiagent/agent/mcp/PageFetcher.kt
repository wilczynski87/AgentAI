package aiagent.agent.mcp

/** Jedno pobranie strony. Wołane, gdy narzędzie już dostało adres. */
fun interface PageFetcher {
    suspend fun fetch(url: String): String
}

/** Pobranie nie wykonało się. Treść wyjątku zostaje pusta, żeby nie wypisać adresu ani strony. */
class FetchFailed : Exception()
