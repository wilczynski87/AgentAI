package aiagent.agent.schedule

import java.time.Instant
import org.slf4j.LoggerFactory

/** Prośba o jedno przypomnienie. Minuty są już sprawdzone. */
data class ReminderRequest(
    val minutes: Int,
    val text: String,
)

/** Przypomnienie widoczne na panelu. Nie zdejmuje go z harmonogramu. */
data class ReminderView(
    val text: String,
    val conversationId: String,
    val ready: Boolean,
)

/**
 * Jedno przypomnienie w tym procesie, bez kolejki zewnętrznej.
 * [stage] nie oddaje wyniku. [tick] zapisuje go przy czasie, a [claim]
 * oddaje go następnej wiadomości tej samej rozmowy.
 */
class ReminderScheduler(
    private val clock: () -> Instant = Instant::now,
) {
    private val waiting = ArrayDeque<Waiting>(1)
    private val ready = LinkedHashMap<String, MutableList<String>>()
    private val gate = Any()

    fun stage(conversationId: String, minutes: Int, text: String): String {
        tick()
        val clean = text.trim()
        if (minutes !in 1..MAX_MINUTES || clean.isEmpty() || clean.length > MAX_TEXT || '\u0000' in clean) {
            log.info("przypomnienie odrzucone")
            return "Odmowa: podaj liczbę minut od 1 do $MAX_MINUTES i treść po dwukropku."
        }
        synchronized(gate) {
            if (waiting.isNotEmpty()) {
                log.info("przypomnienie odrzucone, bo jedno już czeka")
                return "Odmowa: jest już jedno przypomnienie."
            }
            waiting.add(Waiting(conversationId, clock().plusSeconds(minutes * 60L), clean))
        }
        log.info("przypomnienie czeka")
        return "Przypomnienie czeka $minutes min. Następna wiadomość tej rozmowy pokaże je po czasie."
    }

    fun tick() {
        val fired = synchronized(gate) {
            val current = waiting.firstOrNull() ?: return
            if (clock().isBefore(current.due)) return
            waiting.removeFirst()
            current
        }
        synchronized(gate) {
            ready.getOrPut(fired.conversationId) { mutableListOf() }.add(fired.text)
        }
        log.info("przypomnienie jest gotowe")
    }

    fun current(): List<ReminderView> {
        tick()
        return synchronized(gate) {
            val pending = waiting.map { item ->
                ReminderView(item.text, item.conversationId, ready = false)
            }
            val fired = ready.flatMap { (conversationId, texts) ->
                texts.map { text -> ReminderView(text, conversationId, ready = true) }
            }
            pending + fired
        }
    }

    fun claim(conversationId: String): String? {
        tick()
        val texts = synchronized(gate) { ready.remove(conversationId) } ?: return null
        if (texts.isEmpty()) return null
        log.info("przypomnienie trafia do rozmowy")
        return texts.joinToString(separator = "\n") { body -> "Przypomnienie: $body" }
    }

    private data class Waiting(
        val conversationId: String,
        val due: Instant,
        val text: String,
    )

    private companion object {
        private val log = LoggerFactory.getLogger(ReminderScheduler::class.java)
        private const val MAX_TEXT: Int = 240
    }
}

/** `null`, gdy to nie jest prośba o przypomnienie. */
fun explicitReminder(message: String): ReminderRequest? {
    val trimmed = message.trim()
    val folded = trimmed.foldPolish()
    if (!folded.startsWith("przypomnij za")) return null
    val match = REMINDER.find(folded) ?: return null
    val minutes = match.groupValues[1].toIntOrNull() ?: return null
    if (minutes !in 1..MAX_MINUTES) return null
    val text = trimmed.substring(match.groups[2]!!.range.first).trim()
    if (text.isEmpty() || text.length > 240 || '\u0000' in text) return null
    return ReminderRequest(minutes, text)
}

fun isReminderAsk(message: String): Boolean =
    message.trim().foldPolish().startsWith("przypomnij za")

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

private val REMINDER = Regex("""^przypomnij za\s+(\d{1,2})\s+minut\w*:\s*(.+)$""")

internal const val MAX_MINUTES: Int = 10
