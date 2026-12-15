package aiagent.agent.approval

/** Zadanie, które po zatwierdzeniu ma iść dalej, a nie kończyć się na surowym wyniku. */
fun asksToContinue(origin: String?): Boolean {
    if (origin.isNullOrBlank()) return false
    return CONTINUE.containsMatchIn(origin.foldPolish())
}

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

private val CONTINUE = Regex(
    """\b(ogloszen\w*|olx|napisz|szkic\w*|draft|zredaguj\w*)\b""",
)
