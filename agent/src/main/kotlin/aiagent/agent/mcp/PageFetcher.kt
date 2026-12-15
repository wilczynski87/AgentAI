package aiagent.agent.mcp

/** Jedno pobranie strony. Implementacja nie może iść do sieci przed zatwierdzeniem. */
fun interface PageFetcher {
    suspend fun fetch(url: String): String
}

/** Pobranie nie wykonało się. Treść wyjątku zostaje pusta, żeby nie wypisać adresu ani strony. */
class FetchFailed : Exception()
