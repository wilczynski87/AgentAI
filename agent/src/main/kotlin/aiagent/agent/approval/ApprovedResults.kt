package aiagent.agent.approval

/** Wynik zatwierdzonego polecenia albo pobrania, jeszcze nieoddany w czacie. */
data class OperationResult(
    val id: String,
    val title: String,
    val output: String,
)

/** Tablica decyzji widziana od strony czatu. Pusta implementacja niczego nie oddaje. */
interface OperationResults {
    fun unreported(): List<OperationResult>

    fun markReported(ids: List<String>)
}

fun formatApprovedResults(results: List<OperationResult>): String =
    results.joinToString(separator = "\n\n") { result ->
        "Wynik (${result.title}):\n${result.output}"
    }

object NoApprovedResults : OperationResults {
    override fun unreported(): List<OperationResult> = emptyList()

    override fun markReported(ids: List<String>) = Unit
}
