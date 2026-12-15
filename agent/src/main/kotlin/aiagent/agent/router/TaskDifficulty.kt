package aiagent.agent.router

/**
 * Mała reguła: chmura, gdy darmowa Ollama ma za mało, nie tylko przy kodzie.
 * Krótki czat i proste pytania zostają lokalnie.
 */
fun taskNeedsCloudModel(userText: String): Boolean {
    val text = userText.foldPolish()
    if (text.isBlank()) return false
    if (isMultiFileChange(text)) return true
    if (isLargeProgrammingTask(text)) return true
    if (isLongCodingRequest(text)) return true
    if (isHardWork(text)) return true
    if (asksForDetailedAnswer(text)) return true
    return false
}

private const val LONG_CODING_CHARS: Int = 800

private val FILE_NAME = Regex(
    """[\w./\\-]+\.(?:kt|kts|java|py|ts|tsx|js|jsx|md|json|yml|yaml|xml|gradle|html|css|sql|go|rs)\b""",
)

private val CHANGE_VERB = Regex(
    """\b(zmien|zmienic|zmienia|popraw|poprawic|poprawia|napraw|naprawic|naprawia|dodaj|dodac|dodaje|usun|usunac|usuwa|update|fix|edit|change|modify|refactor|refaktor|zrefaktoryzuj|zaimplementuj|zaimplementowac|implement|przepisz|przenies|dopisz|wstaw|rewrite)\b""",
)

private val MULTI_FILE_PHRASE = Regex(
    """(kilka|kilku|wiele|wielu|paru|wszystkie|wszystkich) plik|multi-?file|multiple files|several files""",
)

private val CODING_CUE = Regex(
    """```|\b(kod|kodu|kodem|zaimplementuj\w*|implement|refactor|refaktor\w*|funkcj\w*|klasa|klasy|klase|endpoint|bug|buga|api|kotlin|gradle|komponent\w*|test|testy|testow|pull request)\b""",
)

private val LARGE_SCOPE = Regex(
    """\b(caly|cala|cale|calego|calej|calym|modul|modulu|modulem|module|modules|architektura|architekture|architektury|od zera|end-to-end|end to end|projekt|projektu|feature|whole|entire|full|codebase|from scratch)\b""",
)

private val LARGE_VERB = Regex(
    """\b(zaimplementuj\w*|implement|przepisz\w*|zrefaktoryzuj\w*|refaktor\w*|refactor|napisz system|napisz aplikac\w*|napisz modul\w*)\b""",
)

private fun isMultiFileChange(text: String): Boolean {
    if (!CHANGE_VERB.containsMatchIn(text)) return false
    if (MULTI_FILE_PHRASE.containsMatchIn(text)) return true
    return FILE_NAME.findAll(text).map { it.value }.toSet().size >= 2
}

private fun isLargeProgrammingTask(text: String): Boolean =
    LARGE_VERB.containsMatchIn(text) && LARGE_SCOPE.containsMatchIn(text)

private fun isLongCodingRequest(text: String): Boolean =
    text.length >= LONG_CODING_CHARS && CODING_CUE.containsMatchIn(text)

private val MULTI_STEP = Regex(
    """\b(krok po kroku|kilka krokow|po kolei|multi-step|etapami)\b|najpierw.{0,60}potem""",
)

private val TOOLS = Regex(
    """\b(narzedzi\w*|narzedzie|narzedzia|tool|tools|mcp)\b""",
)

private val FILES = Regex(
    """\b(plik|pliki|pliku|folder\w*|katalog\w*|dysk\w*)\b""",
)

private val SYSTEM = Regex(
    """\b(systemd|docker|kontener\w*|usluga|uslugi|stan systemu|system operacyjn\w*|na tym komputerze|na maszynie)\b""",
)

private val APPROVALS = Regex(
    """\b(zatwierdz\w*|approval\w*|uprawnien\w*)\b""",
)

private val RESEARCH = Regex(
    """\b(zbadaj|research|poszukaj|zrodla|zrodel|zrodlo|w internecie)\b""",
)

private val DETAIL_ASK = Regex(
    """\b(szczegolow\w*|wyczerpujac\w*|dluga odpowiedz|dlugiej odpowiedzi|long detailed|detailed answer|rozwin)\b""",
)

private fun isHardWork(text: String): Boolean {
    if (MULTI_STEP.containsMatchIn(text)) return true
    if (TOOLS.containsMatchIn(text)) return true
    if (FILES.containsMatchIn(text) || FILE_NAME.containsMatchIn(text)) return true
    if (SYSTEM.containsMatchIn(text)) return true
    if (APPROVALS.containsMatchIn(text)) return true
    if (RESEARCH.containsMatchIn(text)) return true
    return false
}

private fun asksForDetailedAnswer(text: String): Boolean = DETAIL_ASK.containsMatchIn(text)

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
