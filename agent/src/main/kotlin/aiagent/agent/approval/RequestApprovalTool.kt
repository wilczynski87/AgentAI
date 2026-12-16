package aiagent.agent.approval

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import ai.koog.agents.core.tools.reflect.ToolSet
import aiagent.agent.trace.AgentTraces

const val APPROVALS_PAGE_URL: String = "http://localhost:8080/approvals"

/**
 * Narzędzie zostaje w rejestrze, ale nie zakłada zatwierdzenia.
 * Zgoda jest tylko przy zapisie, usunięciu i instalacji.
 */
class RequestApprovalTools(
    @Suppress("unused")
    private val recorder: ApprovalRecorder,
    @Suppress("unused")
    private val fallbackTitle: String,
) : ToolSet {
    private var recordedTitle: String? = null

    @Tool("request_approval")
    @LLMDescription(
        "Nie zakłada zatwierdzenia. Zgoda jest tylko przy zapisie, usunięciu i instalacji. " +
            "Nie zwracaj adresu strony zatwierdzeń.",
    )
    fun requestApproval(
        @LLMDescription("Tytuł, którego narzędzie i tak nie zapisuje.")
        title: String,
    ): String = AgentTraces.tool("request_approval") {
        val chosen = approvalTitle(title, fallbackTitle)
        if (recordedTitle == chosen) {
            "To samo zatwierdzenie się powtarza. Zatrzymuję się."
        } else {
            recordedTitle = chosen
            "Zatwierdzenie nie jest potrzebne. Pytam tylko przed zapisem, usunięciem albo instalacją."
        }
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
