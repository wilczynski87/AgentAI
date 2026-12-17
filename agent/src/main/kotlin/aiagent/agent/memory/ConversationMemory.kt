package aiagent.agent.memory

/** Jedna zapisana wypowiedź. Treść jest już przycięta. */
data class ChatTurn(
    val role: String,
    val content: String,
)

/**
 * Pamięć rozmowy. Na każde żądanie zwraca krótkie podsumowanie i kilka ostatnich
 * wypowiedzi, nie całą historię.
 */
/** Jedna rozmowa z bazy, bez całej historii. Temat bierze się z pierwszej wypowiedzi użytkownika. */
data class ConversationHead(
    val id: String,
    val summary: String,
    val firstUser: String,
)

interface ConversationMemory : MemoryStore {
    fun promptFor(conversationId: String, incoming: List<ChatTurn>): String

    fun recordReply(conversationId: String, reply: String)

    fun listedConversations(): List<ConversationHead> = emptyList()

    fun storedTurns(conversationId: String): List<ChatTurn>? = null
}

/** Brak bazy. Testy dostają wiadomości z żądania, bez zapisu. */
object NoConversationMemory : ConversationMemory {
    override val storeId: String = "none"

    override fun promptFor(conversationId: String, incoming: List<ChatTurn>): String =
        incoming.joinToString(separator = "\n") { turn ->
            "${turn.role}: ${turn.content.trim()}"
        }.trim()

    override fun recordReply(conversationId: String, reply: String) = Unit
}

/**
 * Składanie promptu na logu wypowiedzi. Ta sama ścieżka dla bazy i dla testu.
 */
class LoggingConversationMemory(
    override val storeId: String,
    private val log: ConversationLog,
    private val facts: LastingFacts = NoLastingFacts,
    private val projects: ProjectMemory = NoProjectMemory,
) : ConversationMemory {
    override fun promptFor(conversationId: String, incoming: List<ChatTurn>): String {
        val stored = log.loadTurns(conversationId)
        val extra = turnsToAppend(stored, incoming.mapNotNull(::normalizeTurn))
        if (extra.isNotEmpty()) {
            log.appendTurns(conversationId, extra)
        }
        extra.filter { turn -> turn.role == "user" }.forEach { turn ->
            val projectFact = projectFactFrom(turn)
            if (projectFact != null) {
                projects.remember(projectFact.project, projectFact.body)
            } else {
                lastingFactsFrom(turn).forEach(facts::remember)
            }
        }
        val all = if (extra.isEmpty()) stored else stored + extra
        val (older, recent) = splitConversation(all)
        log.writeSummary(conversationId, conversationSummary(older))
        val latest = all.lastOrNull { turn -> turn.role == "user" }?.content.orEmpty()
        val project = projectNamedIn(latest)
        val projectFacts = if (project == null) emptyList() else projects.factsFor(project)
        return renderConversationPrompt(
            conversationSummary(older),
            recent,
            facts.matching(latest),
            project,
            projectFacts,
        )
    }

    override fun recordReply(conversationId: String, reply: String) {
        val turn = normalizeTurn(ChatTurn("assistant", reply)) ?: return
        log.appendTurns(conversationId, listOf(turn))
        val (older, _) = splitConversation(log.loadTurns(conversationId))
        log.writeSummary(conversationId, conversationSummary(older))
    }

    override fun listedConversations(): List<ConversationHead> = log.listHeads()

    override fun storedTurns(conversationId: String): List<ChatTurn>? {
        if (log.listHeads().none { head -> head.id == conversationId }) return null
        return log.loadTurns(conversationId)
    }
}

interface ConversationLog {
    fun loadTurns(conversationId: String): List<ChatTurn>

    fun appendTurns(conversationId: String, turns: List<ChatTurn>)

    fun writeSummary(conversationId: String, summary: String)

    fun listHeads(): List<ConversationHead> = emptyList()
}

fun normalizeTurn(turn: ChatTurn): ChatTurn? {
    val role = turn.role.trim().lowercase()
    if (role.isEmpty() || role.length > ROLE_LIMIT) return null
    val content = turn.content.trim().take(TURN_LIMIT)
    if (content.isEmpty()) return null
    return ChatTurn(role, content)
}

/**
 * Dopisuje tylko nowy ogon. Gdy klient nie przysłał historii, zostaje ostatnia wypowiedź,
 * a starsze zostają w magazynie.
 */
fun turnsToAppend(stored: List<ChatTurn>, incoming: List<ChatTurn>): List<ChatTurn> {
    if (incoming.isEmpty()) return emptyList()
    val prefixMatches = stored.size <= incoming.size && stored.indices.all { index ->
        stored[index].role == incoming[index].role && stored[index].content == incoming[index].content
    }
    val extra = if (prefixMatches) incoming.drop(stored.size) else listOf(incoming.last())
    return extra.filter { it.content.isNotEmpty() }
}

fun splitConversation(
    turns: List<ChatTurn>,
    recentLimit: Int = RECENT_TURNS,
): Pair<List<ChatTurn>, List<ChatTurn>> {
    if (turns.size <= recentLimit) return emptyList<ChatTurn>() to turns
    return turns.dropLast(recentLimit) to turns.takeLast(recentLimit)
}

fun conversationSummary(older: List<ChatTurn>, limit: Int = SUMMARY_LIMIT): String {
    if (older.isEmpty()) return ""
    return older.joinToString(separator = "\n") { turn ->
        "${turn.role}: ${firstLine(turn.content)}"
    }.take(limit)
}

fun renderConversationPrompt(
    summary: String,
    recent: List<ChatTurn>,
    lastingFacts: List<String> = emptyList(),
    project: String? = null,
    projectFacts: List<String> = emptyList(),
): String = buildString {
    append("To jest kontynuacja rozmowy. Masz krótkie podsumowanie starszych wypowiedzi ")
    append("i kilka ostatnich. Nie dostajesz całej historii. Fakty z podsumowania są prawdziwe. ")
    append("Trwała wiedza pochodzi z innych rozmów i też jest prawdziwa. ")
    append("Wiedza projektu dotyczy tylko nazwanego projektu.")
    if (lastingFacts.isNotEmpty()) {
        append("\n\nTrwała wiedza:\n")
        lastingFacts.forEach { fact ->
            append("- ")
            append(fact)
            append('\n')
        }
        append("Gdy pytanie dotyczy tej wiedzy, odpowiedz nią wprost, jednym zdaniem.\n")
    }
    if (!project.isNullOrBlank() && projectFacts.isNotEmpty()) {
        append("\n\nWiedza projektu ")
        append(project)
        append(":\n")
        projectFacts.forEach { fact ->
            append("- ")
            append(fact)
            append('\n')
        }
        append("Odpowiedz tylko wiedzą tego projektu.\n")
    }
    if (summary.isNotBlank()) {
        append("\n\nPodsumowanie:\n")
        append(summary.trim())
    }
    if (recent.isNotEmpty()) {
        append("\n\nOstatnie wypowiedzi:\n")
        recent.forEach { turn ->
            append(turn.role)
            append(": ")
            append(turn.content)
            append('\n')
        }
    }
}.trim()

/** Pytanie o zapisaną wiedzę nie jest prośbą o narzędzie. */
fun answersFromLastingFacts(userTurn: String): Boolean {
    val stored = userTurn.contains("\nTrwała wiedza:\n") || userTurn.contains("\nWiedza projektu ")
    if (!stored) return false
    val latest = userTurn.lineSequence().lastOrNull { line -> line.startsWith("user:") } ?: return false
    return !TOOL_REQUEST.containsMatchIn(latest)
}

private val TOOL_REQUEST = Regex(
    """(?i)\b(plik|polecen\w*|komend\w*|terminal|stron\w*|http|zatwierdz\w*|approval|pobierz|zapisz|uruchom|fetch|write_file|read_file)\b""",
)

private fun firstLine(content: String): String =
    content.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(FIRST_LINE).orEmpty()

const val RECENT_TURNS: Int = 2
private const val SUMMARY_LIMIT: Int = 700
private const val TURN_LIMIT: Int = 2000
private const val ROLE_LIMIT: Int = 32
private const val FIRST_LINE: Int = 160
