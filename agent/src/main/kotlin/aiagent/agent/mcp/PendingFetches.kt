package aiagent.agent.mcp

import aiagent.agent.approval.APPROVALS_PAGE_URL
import aiagent.agent.approval.ApprovalEffect
import aiagent.agent.approval.INTERNET_ALREADY
import aiagent.agent.approval.REPEATED_STEP
import aiagent.agent.approval.RequestPermit
import aiagent.agent.filesystem.WriteApprovalSink
import org.slf4j.LoggerFactory

/**
 * Adres czeka na jedną zgodę. [stage] nie woła [fetcher].
 * [commit] woła go raz, po zatwierdzeniu.
 */
class PendingFetches(
    private val fetcher: PageFetcher?,
    private val approvals: WriteApprovalSink,
    private val onOutput: (id: String, output: String) -> Unit = { _, _ -> },
    private val permit: RequestPermit? = null,
) : ApprovalEffect {
    private val pending = LinkedHashMap<String, String>()
    private val granted = LinkedHashMap<String, String>()
    private val gate = Any()

    fun stage(url: String): String = plan(url).message

    /** Po jednej zgodzie na internet kolejna strona tego żądania jest pobierana od razu. */
    suspend fun resolve(url: String): String {
        val planned = plan(url)
        val next = planned.fetchNow ?: return planned.message
        return fetchGranted(next)
    }

    override suspend fun commit(id: String) {
        val url = synchronized(gate) { pending[id] } ?: return
        val extra = permit?.peekFetches(id).orEmpty()
        val primary = fetcher?.fetch(url) ?: throw FetchFailed()
        val parts = mutableListOf(primary)
        val cached = mutableListOf(url to primary)
        for (more in extra) {
            try {
                val text = fetcher.fetch(more)
                parts += text
                cached += more to text
            } catch (_: FetchFailed) {
                parts += "Nie udało się pobrać strony."
            }
        }
        onOutput(id, parts.joinToString("\n\n"))
        synchronized(gate) {
            pending.remove(id)
            for ((address, text) in cached) granted[address] = text
        }
        permit?.finish(id)
        log.info("fetch_url wykonał zatwierdzone pobranie")
    }

    override fun discard(id: String) {
        synchronized(gate) { pending.remove(id) }
        permit?.clear(id)
    }

    private fun plan(raw: String): Plan {
        if (fetcher == null) {
            log.info("fetch_url odmówił, bo serwer pobierania nie jest ustawiony")
            return Plan("Odmowa: serwer pobierania nie jest ustawiony.")
        }
        val clean = normalize(raw)
        if (clean == null) {
            log.info("fetch_url odmówił adresu")
            return Plan("Odmowa: adres musi być http albo https.")
        }
        if (permit != null && permit.repeated("fetch:$clean")) {
            log.info("fetch_url zatrzymał powtórzony krok")
            return Plan(REPEATED_STEP)
        }
        val cached = synchronized(gate) { granted[clean] }
        if (cached != null) {
            log.info("fetch_url nie prosi drugi raz o ten sam adres")
            return Plan(cached)
        }
        if (permit != null) {
            when (permit.internetGate()) {
                RequestPermit.Gate.GRANTED -> return Plan("", fetchNow = clean)
                RequestPermit.Gate.PENDING -> {
                    permit.queueFetch(clean)
                    log.info("fetch_url nie prosi drugi raz w tym żądaniu")
                    return Plan(INTERNET_ALREADY)
                }
                RequestPermit.Gate.NONE -> Unit
            }
        }
        val title = "Pobranie: " + clean.take(TITLE_LIMIT)
        val id = approvals.record(title)
        synchronized(gate) { pending[id] = clean }
        permit?.beginInternet(id)
        log.info("fetch_url czeka na zatwierdzenie")
        return Plan(
            "Strona nie została pobrana. Czeka na zatwierdzenie: $APPROVALS_PAGE_URL " +
                "Po zatwierdzeniu wynik trafia do tej samej rozmowy.",
        )
    }

    private suspend fun fetchGranted(url: String): String = try {
        val output = fetcher?.fetch(url) ?: throw FetchFailed()
        synchronized(gate) { granted[url] = output }
        log.info("fetch_url pobrał stronę z już udzielonej zgody")
        output
    } catch (_: FetchFailed) {
        "Nie udało się pobrać strony."
    }

    private data class Plan(val message: String, val fetchNow: String? = null)

    private fun normalize(raw: String): String? {
        val clean = raw.trim()
        if (clean.isEmpty() || clean.length > MAX_URL || '\u0000' in clean || clean.any { it.isWhitespace() }) {
            return null
        }
        val lower = clean.lowercase()
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) return null
        if (lower == "https://" || lower == "http://") return null
        return clean
    }

    private companion object {
        private val log = LoggerFactory.getLogger(PendingFetches::class.java)
        private const val MAX_URL: Int = 2000
        private const val TITLE_LIMIT: Int = 160
    }
}
