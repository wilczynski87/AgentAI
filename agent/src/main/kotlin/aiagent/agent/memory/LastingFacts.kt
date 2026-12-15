package aiagent.agent.memory
import kotlin.math.sqrt

/**
 * Krótka wiedza niezależna od rozmowy. Historia czatu zostaje w osobnym logu.
 */
interface LastingFacts {
    fun remember(fact: String)

    fun matching(query: String): List<String>
}

object NoLastingFacts : LastingFacts {
    override fun remember(fact: String) = Unit

    override fun matching(query: String): List<String> = emptyList()
}

/** Ta sama miara, której używa pgvector (odległość kosinusowa). */
class InMemoryLastingFacts : LastingFacts {
    private val stored = mutableListOf<Pair<String, FloatArray>>()

    override fun remember(fact: String) {
        val vector = embedFact(fact)
        if (stored.any { cosineDistance(it.second, vector) <= FACT_DUPLICATE_DISTANCE }) return
        stored += fact to vector
    }

    override fun matching(query: String): List<String> {
        val vector = embedFact(query)
        return stored
            .map { (fact, embedding) -> fact to cosineDistance(embedding, vector) }
            .filter { (_, distance) -> distance <= FACT_MATCH_DISTANCE }
            .sortedBy { (_, distance) -> distance }
            .take(MAX_FACTS)
            .map { (fact, _) -> fact }
    }
}

fun lastingFactsFrom(turn: ChatTurn): List<String> {
    if (!turn.role.equals("user", ignoreCase = true)) return emptyList()
    val text = turn.content.trim()
    if (text.isEmpty()) return emptyList()
    val remembered = REMEMBER.find(text)?.groupValues?.get(1)?.let(::firstSentence)
    val candidate = when {
        remembered != null -> remembered
        text.contains('?') -> return emptyList()
        text.length > FACT_LIMIT -> return emptyList()
        COMMAND.containsMatchIn(text) -> return emptyList()
        COPULA.containsMatchIn(text) -> firstSentence(text)
        else -> return emptyList()
    }
    val fact = candidate.trim().trimEnd('.', '!', ' ').trim()
    if (fact.length < MIN_FACT || fact.contains('?')) return emptyList()
    if (contentTokens(fact).isEmpty()) return emptyList()
    return listOf(fact.take(FACT_LIMIT))
}

fun embedFact(text: String): FloatArray {
    val vector = FloatArray(FACT_DIMENSION)
    val tokens = contentTokens(text)
    if (tokens.isEmpty()) {
        vector[0] = 1f
        return vector
    }
    tokens.forEach { token ->
        val hash = token.hashCode()
        val primary = (hash and Int.MAX_VALUE) % FACT_DIMENSION
        val secondary = ((hash ushr 16) and Int.MAX_VALUE) % FACT_DIMENSION
        vector[primary] += 1f
        vector[secondary] += 0.5f
    }
    var sum = 0.0
    for (value in vector) sum += value * value
    val norm = sqrt(sum).toFloat()
    if (norm == 0f) return vector
    for (index in vector.indices) vector[index] /= norm
    return vector
}

fun cosineDistance(left: FloatArray, right: FloatArray): Float {
    var dot = 0.0
    for (index in left.indices) dot += left[index] * right[index]
    return (1.0 - dot).toFloat()
}

fun contentTokens(text: String): List<String> =
    TOKEN.findAll(text)
        .map { match -> foldToken(match.value) }
        .filter { token -> token.length >= 2 && token !in STOPWORDS }
        .toList()

private fun firstSentence(text: String): String =
    text.trim().split(Regex("""(?<=[.!?])\s+""")).firstOrNull().orEmpty()

private fun foldToken(token: String): String = buildString(token.length) {
    token.lowercase().forEach { char ->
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
}

const val FACT_DIMENSION: Int = 256
const val FACT_MATCH_DISTANCE: Float = 0.45f
const val FACT_DUPLICATE_DISTANCE: Float = 0.08f
const val MAX_FACTS: Int = 3

private const val FACT_LIMIT: Int = 160
private const val MIN_FACT: Int = 8

private val TOKEN = Regex("""[\p{L}\p{N}]+(?:-[\p{L}\p{N}]+)*""")
private val REMEMBER = Regex(
    """(?is)^(?:proszę[, ]+|prosze[, ]+)?(?:zapamiętaj|zapamietaj|remember)(?:\s+na\s+stałe|\s+na\s+stale|\s+to)?\s*[:,\-–]?\s*(.+)$""",
)
private val COPULA = Regex("""(?i)\b(to|jest|są|sa)\b""")
private val COMMAND = Regex(
    """(?i)\b(napisz|pobierz|uruchom|otwórz|otworz|zapisz|usuń|usun|zmień|zmien)\b""",
)
private val STOPWORDS = setOf(
    "na", "do", "od", "po", "za", "to", "ze", "sie", "jest", "sa", "jaki", "jaka", "jakie",
    "jakiego", "co", "czy", "ten", "ta", "te", "tego", "tej", "tym", "nie", "tak", "prosze",
    "odpowiedz", "odpowiadaj", "samym", "sama", "samo", "slowo", "slowem", "zapamietaj",
    "remember", "stale", "dokladnie", "fakt", "fakty", "trwale", "the", "is", "are", "what",
    "which", "please", "moj", "moja", "moje", "mnie", "poczatku", "podalem", "podałem",
)
