package aiagent.agent.mcp

import aiagent.agent.approval.ApprovalEffect
import aiagent.agent.approval.READ_ALREADY
import aiagent.agent.approval.READ_ASK
import aiagent.agent.approval.READ_TITLE
import aiagent.agent.approval.REPEATED_STEP
import aiagent.agent.approval.RequestPermit
import aiagent.agent.filesystem.WriteApprovalSink
import org.slf4j.LoggerFactory

/** Przeglądarka nie wykonała zatwierdzonej akcji. Bez treści strony. */
class BrowserFailed : Exception()

/**
 * Otwarcie i kliknięcie korzystają z jednego zatwierdzenia odczytu rozmowy.
 * Gdy rozmowa je już ma, nie pytają osobno. Bez rozmowy ruszają od razu.
 */
class PendingBrowser(
    private val session: BrowserSession?,
    private val approvals: WriteApprovalSink,
    private val onOutput: (id: String, output: String) -> Unit = { _, _ -> },
    private val permit: RequestPermit? = null,
) : ApprovalEffect {
    private val pending = LinkedHashMap<String, Action>()
    private val gate = Any()
    suspend fun handle(task: String): String {
        val open = explicitBrowserOpen(task)
        if (open != null) return openNow(open)
        val click = explicitBrowserClick(task)
        if (click != null) return clickNow(click)
        return "Odmowa: podaj adres albo cel kliknięcia."
    }

    suspend fun openNow(url: String): String {
        if (session == null) {
            log.info("przeglądarka odmówiła, bo serwer nie jest ustawiony")
            return "Odmowa: przeglądarka nie jest ustawiona."
        }
        val clean = normalize(url)
        if (clean == null) {
            log.info("przeglądarka odmówiła adresu")
            return "Odmowa: adres musi być http albo https."
        }
        if (permit?.repeated("browser:$clean") == true) return REPEATED_STEP
        return when (val turn = permit?.takeReadTurn { approvals.record(READ_TITLE) }) {
            null, RequestPermit.ReadTurn.Now -> openSession(clean)
            RequestPermit.ReadTurn.Waiting -> {
                log.info("przeglądarka nie pyta osobno, bo rozmowa ma odczyt")
                READ_ALREADY
            }
            is RequestPermit.ReadTurn.First -> {
                synchronized(gate) { pending[turn.id] = Action.Open(clean) }
                log.info("przeglądarka czeka na jedno zatwierdzenie odczytu")
                READ_ASK
            }
        }
    }

    private suspend fun openSession(clean: String): String = try {
        log.info("przeglądarka otwiera stronę")
        session?.open(clean) ?: "Odmowa: przeglądarka nie jest ustawiona."
    } catch (_: BrowserFailed) {
        "Nie udało się otworzyć strony."
    }

    suspend fun clickNow(target: String): String {
        if (session == null) {
            log.info("przeglądarka odmówiła, bo serwer nie jest ustawiony")
            return "Odmowa: przeglądarka nie jest ustawiona."
        }
        val clean = target.trim()
        if (clean.isEmpty() || clean.length > MAX_TARGET || '\u0000' in clean) {
            log.info("przeglądarka odmówiła kliknięcia")
            return "Odmowa: cel kliknięcia jest pusty."
        }
        if (permit?.repeated("click:$clean") == true) return REPEATED_STEP
        return when (val turn = permit?.takeReadTurn { approvals.record(READ_TITLE) }) {
            null, RequestPermit.ReadTurn.Now -> clickSession(clean)
            RequestPermit.ReadTurn.Waiting -> {
                log.info("przeglądarka nie pyta osobno, bo rozmowa ma odczyt")
                READ_ALREADY
            }
            is RequestPermit.ReadTurn.First -> {
                synchronized(gate) { pending[turn.id] = Action.Click(clean) }
                log.info("przeglądarka czeka na jedno zatwierdzenie odczytu")
                READ_ASK
            }
        }
    }

    private suspend fun clickSession(clean: String): String = try {
        log.info("przeglądarka klika")
        session?.click(clean) ?: "Odmowa: przeglądarka nie jest ustawiona."
    } catch (_: BrowserFailed) {
        "Nie udało się kliknąć."
    }

    override suspend fun commit(id: String) {
        val action = synchronized(gate) { pending[id] } ?: return
        val output = when (action) {
            is Action.Open -> session?.open(action.url) ?: throw BrowserFailed()
            is Action.Click -> session?.click(action.target) ?: throw BrowserFailed()
        }
        onOutput(id, output)
        synchronized(gate) { pending.remove(id) }
        permit?.finish(id)
        log.info("przeglądarka wykonała zatwierdzony odczyt")
    }

    override fun discard(id: String) {
        synchronized(gate) { pending.remove(id) }
        permit?.clear(id)
    }

    private sealed class Action {
        class Open(val url: String) : Action()
        class Click(val target: String) : Action()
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
        private val log = LoggerFactory.getLogger(PendingBrowser::class.java)
        private const val MAX_URL: Int = 2000
        private const val MAX_TARGET: Int = 200
    }
}

fun isBrowserTask(userTurn: String): Boolean {
    val latest = userTurn.lineSequence().lastOrNull { line -> line.startsWith("user:") } ?: userTurn
    return BROWSER_CUE.containsMatchIn(latest.foldPolish())
}

internal fun explicitBrowserOpen(task: String): String? {
    val latest = lastLine(task)
    val folded = latest.foldPolish()
    val at = folded.indexOf(OPEN_MARKER)
    if (at < 0) return null
    val raw = latest.substring(at + OPEN_MARKER.length).trim()
    val url = URL.find(raw)?.value?.trimEnd('.', ',', ';', ')') ?: return null
    val clean = if (url.endsWith("?") && url.indexOf('?') == url.lastIndex) url.dropLast(1) else url
    if (!clean.startsWith("http://") && !clean.startsWith("https://")) return null
    return clean
}

internal fun explicitBrowserClick(task: String): String? {
    val latest = lastLine(task)
    val folded = latest.foldPolish()
    val at = folded.indexOf(CLICK_MARKER)
    if (at < 0) return null
    val raw = latest.substring(at + CLICK_MARKER.length).trim()
    if (raw.isEmpty() || raw.length > 200 || '\u0000' in raw) return null
    return raw
}

private fun lastLine(task: String): String =
    task.lineSequence().lastOrNull { line -> line.startsWith("user:") }?.removePrefix("user:")?.trim()
        ?: task.trim()

private fun String.foldPolish(): String = lowercase()
    .replace('ą', 'a')
    .replace('ć', 'c')
    .replace('ę', 'e')
    .replace('ł', 'l')
    .replace('ń', 'n')
    .replace('ó', 'o')
    .replace('ś', 's')
    .replace('ź', 'z')
    .replace('ż', 'z')

private const val OPEN_MARKER: String = "otworz w przegladarce:"
private const val CLICK_MARKER: String = "kliknij w przegladarce:"

private val BROWSER_CUE = Regex("""przegladar""")

private val URL = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
