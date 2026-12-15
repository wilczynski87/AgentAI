package aiagent.agent.mcp

import aiagent.agent.approval.APPROVALS_PAGE_URL
import aiagent.agent.approval.ApprovalEffect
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
) : ApprovalEffect {
    private val pending = LinkedHashMap<String, String>()
    private val granted = LinkedHashMap<String, String>()
    private val gate = Any()

    fun stage(url: String): String {
        if (fetcher == null) {
            log.info("fetch_url odmówił, bo serwer pobierania nie jest ustawiony")
            return "Odmowa: serwer pobierania nie jest ustawiony."
        }
        val clean = normalize(url)
        if (clean == null) {
            log.info("fetch_url odmówił adresu")
            return "Odmowa: adres musi być http albo https."
        }
        val cached = synchronized(gate) { granted[clean] }
        if (cached != null) {
            log.info("fetch_url nie prosi drugi raz o ten sam adres")
            return cached
        }
        val title = "Pobranie: " + clean.take(TITLE_LIMIT)
        val id = approvals.record(title)
        synchronized(gate) { pending[id] = clean }
        log.info("fetch_url czeka na zatwierdzenie")
        return "Strona nie została pobrana. Czeka na zatwierdzenie: $APPROVALS_PAGE_URL " +
            "Po zatwierdzeniu wynik trafia do tej samej rozmowy."
    }

    override suspend fun commit(id: String) {
        val url = synchronized(gate) { pending[id] } ?: return
        val output = fetcher?.fetch(url) ?: throw FetchFailed()
        onOutput(id, output)
        synchronized(gate) {
            pending.remove(id)
            granted[url] = output
        }
        log.info("fetch_url wykonał zatwierdzone pobranie")
    }

    override fun discard(id: String) {
        synchronized(gate) { pending.remove(id) }
    }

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
