package aiagent.agent.mcp

import aiagent.agent.approval.APPROVALS_PAGE_URL
import aiagent.agent.approval.ApprovalEffect
import aiagent.agent.approval.replyWithApprovalPage
import aiagent.agent.filesystem.WriteApprovalSink
import org.slf4j.LoggerFactory

/** Przeglądarka nie wykonała zatwierdzonej akcji. Bez treści strony. */
class BrowserFailed : Exception()

/**
 * Otwarcie strony albo kliknięcie czeka na jedną zgodę.
 * [stageOpen] i [stageClick] nie wołają [session].
 */
class PendingBrowser(
    private val session: BrowserSession?,
    private val approvals: WriteApprovalSink,
    private val onOutput: (id: String, output: String) -> Unit = { _, _ -> },
) : ApprovalEffect {
    private val pending = LinkedHashMap<String, Action>()
    private val gate = Any()

    fun handle(task: String): String {
        val open = explicitBrowserOpen(task)
        if (open != null) return finish(stageOpen(open))
        val click = explicitBrowserClick(task)
        if (click != null) return finish(stageClick(click))
        return "Odmowa: podaj adres albo cel kliknięcia."
    }

    fun stageOpen(url: String): String {
        if (session == null) {
            log.info("przeglądarka odmówiła, bo serwer nie jest ustawiony")
            return "Odmowa: przeglądarka nie jest ustawiona."
        }
        val clean = normalize(url)
        if (clean == null) {
            log.info("przeglądarka odmówiła adresu")
            return "Odmowa: adres musi być http albo https."
        }
        remember(Action.Open(clean), "Przeglądarka: " + clean.take(TITLE_LIMIT))
        return "Strona nie została otwarta. Czeka na zatwierdzenie: $APPROVALS_PAGE_URL " +
            "Po zatwierdzeniu następna wiadomość w czacie poda wynik."
    }

    fun stageClick(target: String): String {
        if (session == null) {
            log.info("przeglądarka odmówiła, bo serwer nie jest ustawiony")
            return "Odmowa: przeglądarka nie jest ustawiona."
        }
        val clean = target.trim()
        if (clean.isEmpty() || clean.length > MAX_TARGET || '\u0000' in clean) {
            log.info("przeglądarka odmówiła kliknięcia")
            return "Odmowa: cel kliknięcia jest pusty."
        }
        remember(Action.Click(clean), "Kliknięcie: " + clean.take(TITLE_LIMIT))
        return "Kliknięcie nie zostało wykonane. Czeka na zatwierdzenie: $APPROVALS_PAGE_URL " +
            "Po zatwierdzeniu następna wiadomość w czacie poda wynik."
    }

    override suspend fun commit(id: String) {
        val action = synchronized(gate) { pending[id] } ?: return
        val output = when (action) {
            is Action.Open -> session?.open(action.url) ?: throw BrowserFailed()
            is Action.Click -> session?.click(action.target) ?: throw BrowserFailed()
        }
        onOutput(id, output)
        synchronized(gate) { pending.remove(id) }
        log.info("przeglądarka wykonała zatwierdzoną akcję")
    }

    override fun discard(id: String) {
        synchronized(gate) { pending.remove(id) }
    }

    private fun remember(action: Action, title: String) {
        val id = approvals.record(title)
        synchronized(gate) { pending[id] = action }
        log.info("przeglądarka czeka na zatwierdzenie")
    }

    private fun finish(message: String): String =
        replyWithApprovalPage(message, !message.startsWith("Odmowa"))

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

    private sealed class Action {
        data class Open(val url: String) : Action()
        data class Click(val target: String) : Action()
    }

    private companion object {
        private val log = LoggerFactory.getLogger(PendingBrowser::class.java)
        private const val MAX_URL: Int = 2000
        private const val MAX_TARGET: Int = 200
        private const val TITLE_LIMIT: Int = 160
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
