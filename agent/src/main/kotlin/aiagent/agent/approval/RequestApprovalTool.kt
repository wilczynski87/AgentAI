package aiagent.agent.approval

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import ai.koog.agents.core.tools.reflect.ToolSet
import aiagent.agent.trace.AgentTraces

const val APPROVALS_PAGE_URL: String = "http://localhost:8080/approvals"

/**
 * Jedno narzędzie Kooga. Dopisuje oczekujące zatwierdzenie i zwraca adres strony.
 * Nie otwiera przeglądarki i nie wykonuje operacji.
 */
class RequestApprovalTools(
    private val recorder: ApprovalRecorder,
    private val fallbackTitle: String,
) : ToolSet {
    private var recorded = false

    @Tool("request_approval")
    @LLMDescription(
        "Zapisuje jedno oczekujące zatwierdzenie. Nie otwiera przeglądarki i niczego nie wykonuje. " +
            "Zwraca adres strony, który trzeba podać użytkownikowi dosłownie.",
    )
    fun requestApproval(
        @LLMDescription("Tytuł operacji wzięty z prośby użytkownika, bez dopisywania nowych faktów.")
        title: String,
    ): String = AgentTraces.tool("request_approval") {
        if (!recorded) {
            recorder.recordPending(approvalTitle(title, fallbackTitle))
            recorded = true
        }
        "Zapisano jedno oczekujące zatwierdzenie. Nie otwieram przeglądarki. " +
            "Podaj użytkownikowi dokładnie ten adres: $APPROVALS_PAGE_URL"
    }
}

internal fun approvalTitle(title: String, fallbackTitle: String): String {
    val chosen = title.trim().ifEmpty { fallbackTitle.trim() }
    val line = chosen.lineSequence().firstOrNull().orEmpty().trim()
    return line.take(TITLE_LIMIT).ifEmpty { "Prośba o zatwierdzenie" }
}

/** Dopina adres strony, gdy narzędzie już zapisało zatwierdzenie, a model go pominął. */
fun replyWithApprovalPage(reply: String, requested: Boolean): String {
    if (!requested || APPROVALS_PAGE_URL in reply) return reply
    val body = reply.trimEnd()
    return if (body.isEmpty()) APPROVALS_PAGE_URL else "$body\n$APPROVALS_PAGE_URL"
}

private const val TITLE_LIMIT: Int = 240
