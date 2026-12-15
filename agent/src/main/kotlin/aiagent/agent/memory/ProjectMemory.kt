package aiagent.agent.memory

/** Krótki fakt o jednym nazwanym projekcie. Nie jest historią czatu ani trwałą wiedzą ogólną. */
data class ProjectFact(
    val project: String,
    val body: String,
)

interface ProjectMemory {
    fun remember(project: String, fact: String)

    fun factsFor(project: String): List<String>
}

object NoProjectMemory : ProjectMemory {
    override fun remember(project: String, fact: String) = Unit

    override fun factsFor(project: String): List<String> = emptyList()
}

class InMemoryProjectMemory : ProjectMemory {
    private val stored = linkedMapOf<String, MutableList<String>>()

    override fun remember(project: String, fact: String) {
        val name = normalizeProject(project)
        val body = fact.trim()
        if (name.isEmpty() || body.isEmpty()) return
        val facts = stored.getOrPut(name) { mutableListOf() }
        if (body !in facts) facts += body
    }

    override fun factsFor(project: String): List<String> =
        stored[normalizeProject(project)].orEmpty().toList()
}

fun projectFactFrom(turn: ChatTurn): ProjectFact? {
    if (!turn.role.equals("user", ignoreCase = true)) return null
    val match = PROJECT_REMEMBER.find(turn.content.trim()) ?: return null
    val project = normalizeProject(match.groupValues[1])
    val body = match.groupValues[2].trim().lineSequence().first().trim().trimEnd('.', '!', ' ').trim()
    if (project.isEmpty() || body.length < MIN_BODY || body.contains('?')) return null
    return ProjectFact(project, body.take(MAX_BODY))
}

fun projectNamedIn(text: String): String? {
    val latest = text.lineSequence().lastOrNull { line -> line.startsWith("user:") }?.removePrefix("user:")
        ?: text
    val match = PROJECT_MENTION.find(latest.trim()) ?: return null
    val project = normalizeProject(match.groupValues[1])
    return project.ifEmpty { null }
}

fun normalizeProject(name: String): String = buildString(name.length) {
    name.trim().lowercase().forEach { char ->
        append(
            when (char) {
                'ą' -> 'a'
                'ć' -> 'c'
                'ę' -> 'e'
                'ł' -> 'l'
                'ń' -> 'n'
                'ó' -> 'o'
                'ś' -> 's'
                'ź', 'ż' -> 'z'
                else -> char
            },
        )
    }
}.take(MAX_NAME)

private const val MIN_BODY: Int = 3
private const val MAX_BODY: Int = 160
private const val MAX_NAME: Int = 80

private val PROJECT_REMEMBER = Regex(
    """(?i)^w projekcie\s+([\p{L}\p{N}_-]{1,80})\s+zapami[eę]taj\s*:\s*(.+)$""",
)

private val PROJECT_MENTION = Regex(
    """(?i)\bw projekcie\s+([\p{L}\p{N}_-]{1,80})\b""",
)
