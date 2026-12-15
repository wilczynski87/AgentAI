package aiagent.app

import aiagent.agent.approval.ApprovalEffect
import aiagent.agent.approval.OperationResult
import aiagent.agent.approval.asksToContinue
import aiagent.agent.approval.formatApprovedResults
import aiagent.agent.filesystem.FileReadFailed
import aiagent.agent.filesystem.FileWriteFailed
import aiagent.agent.memory.ConversationMemory
import aiagent.agent.memory.NoConversationMemory
import aiagent.agent.trace.AgentTraces
import aiagent.agent.mcp.BrowserFailed
import aiagent.agent.mcp.FetchFailed
import aiagent.agent.mcp.ShellCommandFailed
import aiagent.core.permission.PermissionLevel
import aiagent.core.task.AgentTask
import aiagent.core.task.TaskBoard
import aiagent.core.task.TaskState
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.withCharset
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.Routing
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory

@Serializable
data class ApprovalBody(
    val operation: String,
    val requiredPermission: String = PermissionLevel.READ.name,
    val requestedBy: String = "agent.main",
)

@Serializable
data class ApprovalResponse(
    val id: String,
    val operation: String,
    val requiredPermission: String,
    val state: String,
    val requestedBy: String,
    val output: String? = null,
)

@Serializable
data class ApprovalListResponse(
    val approvals: List<ApprovalResponse>,
)

@Serializable
data class ApiMessage(
    val message: String,
)

fun interface TaskContinuation {
    suspend fun continueWith(origin: String, material: String): String
}

internal fun Routing.approvalRoutes(
    board: TaskBoard,
    effects: List<ApprovalEffect> = emptyList(),
    memory: ConversationMemory = NoConversationMemory,
    continuation: TaskContinuation = TaskContinuation { _, material -> material },
) {
    get("/approvals") {
        call.respondText(
            renderApprovals(board.list()),
            ContentType.Text.Html.withCharset(Charsets.UTF_8),
        )
    }

    post("/approvals/{id}/approve") {
        call.decideAndRedirect(board, effects, memory, continuation, call.parameters["id"], approved = true)
    }
    post("/approvals/{id}/deny") {
        call.decideAndRedirect(board, effects, memory, continuation, call.parameters["id"], approved = false)
    }

    route("/api/approvals") {
        get {
            call.respond(ApprovalListResponse(board.list().map { it.toResponse() }))
        }
        post {
            val body = call.receive<ApprovalBody>()
            val operation = body.operation.trim()
            if (operation.isEmpty()) {
                call.respond(HttpStatusCode.BadRequest, ApiMessage("operation is required"))
                return@post
            }
            val permission = runCatching { PermissionLevel.valueOf(body.requiredPermission.trim()) }
                .getOrElse {
                    call.respond(
                        HttpStatusCode.BadRequest,
                        ApiMessage("requiredPermission must be READ, WRITE or EXECUTE"),
                    )
                    return@post
                }
            val requestedBy = body.requestedBy.trim().ifEmpty { "agent.main" }
            val created = board.submit(operation, permission, requestedBy)
            call.respond(HttpStatusCode.Created, created.toResponse())
        }
        post("/{id}/approve") {
            respondDecision(board, effects, memory, continuation, call.parameters["id"], approved = true)
        }
        post("/{id}/deny") {
            respondDecision(board, effects, memory, continuation, call.parameters["id"], approved = false)
        }
    }
}

private suspend fun io.ktor.server.application.ApplicationCall.decideAndRedirect(
    board: TaskBoard,
    effects: List<ApprovalEffect>,
    memory: ConversationMemory,
    continuation: TaskContinuation,
    id: String?,
    approved: Boolean,
) {
    val task = try {
        applyApprovalDecision(board, effects, memory, continuation, id, approved)
    } catch (_: FileWriteFailed) {
        application.environment.log.error("Zatwierdzony zapis nie powiódł się")
        respond(HttpStatusCode.InternalServerError, "Nie udało się zapisać pliku.")
        return
    } catch (_: FileReadFailed) {
        application.environment.log.error("Zatwierdzony odczyt poza katalogiem nie powiódł się")
        respond(HttpStatusCode.InternalServerError, "Nie udało się odczytać pliku.")
        return
    } catch (_: ShellCommandFailed) {
        application.environment.log.error("Zatwierdzone polecenie nie powiodło się")
        respond(HttpStatusCode.InternalServerError, "Nie udało się wykonać polecenia.")
        return
    } catch (_: FetchFailed) {
        application.environment.log.error("Zatwierdzone pobranie nie powiodło się")
        respond(HttpStatusCode.InternalServerError, "Nie udało się pobrać strony.")
        return
    } catch (_: BrowserFailed) {
        application.environment.log.error("Zatwierdzona akcja przeglądarki nie powiodła się")
        respond(HttpStatusCode.InternalServerError, "Nie udało się wykonać akcji przeglądarki.")
        return
    }
    if (task == null) {
        respond(HttpStatusCode.NotFound, "Nie ma takiej operacji.")
        return
    }
    respondRedirect("/approvals")
}

private suspend fun io.ktor.server.routing.RoutingContext.respondDecision(
    board: TaskBoard,
    effects: List<ApprovalEffect>,
    memory: ConversationMemory,
    continuation: TaskContinuation,
    id: String?,
    approved: Boolean,
) {
    val task = try {
        applyApprovalDecision(board, effects, memory, continuation, id, approved)
    } catch (_: FileWriteFailed) {
        call.application.environment.log.error("Zatwierdzony zapis nie powiódł się")
        call.respond(HttpStatusCode.InternalServerError, ApiMessage("Nie udało się zapisać pliku."))
        return
    } catch (_: FileReadFailed) {
        call.application.environment.log.error("Zatwierdzony odczyt poza katalogiem nie powiódł się")
        call.respond(HttpStatusCode.InternalServerError, ApiMessage("Nie udało się odczytać pliku."))
        return
    } catch (_: ShellCommandFailed) {
        call.application.environment.log.error("Zatwierdzone polecenie nie powiodło się")
        call.respond(HttpStatusCode.InternalServerError, ApiMessage("Nie udało się wykonać polecenia."))
        return
    } catch (_: FetchFailed) {
        call.application.environment.log.error("Zatwierdzone pobranie nie powiodło się")
        call.respond(HttpStatusCode.InternalServerError, ApiMessage("Nie udało się pobrać strony."))
        return
    } catch (_: BrowserFailed) {
        call.application.environment.log.error("Zatwierdzona akcja przeglądarki nie powiodła się")
        call.respond(HttpStatusCode.InternalServerError, ApiMessage("Nie udało się wykonać akcji przeglądarki."))
        return
    }
    if (task == null) {
        call.respond(HttpStatusCode.NotFound, ApiMessage("approval not found"))
        return
    }
    call.respond(task.toResponse())
}

internal suspend fun applyApprovalDecision(
    board: TaskBoard,
    effects: List<ApprovalEffect>,
    memory: ConversationMemory,
    continuation: TaskContinuation,
    id: String?,
    approved: Boolean,
): AgentTask? {
    if (id == null) return null
    val current = board.list().firstOrNull { it.id == id } ?: return null
    if (current.state != TaskState.PENDING_APPROVAL) {
        return board.decide(id, approved)
    }
    return AgentTraces.approval(approved) {
        if (approved) {
            for (effect in effects) effect.commit(id)
            deliverApprovedResult(board, memory, continuation, id)
        } else {
            effects.forEach { it.discard(id) }
        }
        board.decide(id, approved)
    }
}

private suspend fun deliverApprovedResult(
    board: TaskBoard,
    memory: ConversationMemory,
    continuation: TaskContinuation,
    id: String,
) {
    val task = board.list().firstOrNull { it.id == id } ?: return
    val conversation = task.conversationId ?: return
    val output = task.output ?: return
    if (task.requiredPermission != PermissionLevel.EXECUTE && task.requiredPermission != PermissionLevel.READ) return
    val raw = formatApprovedResults(listOf(OperationResult(task.id, task.operation, output)))
    val text = if (asksToContinue(task.origin)) {
        log.info("Zatwierdzenie wraca do pierwotnego zadania")
        try {
            continuation.continueWith(task.origin.orEmpty(), output)
        } catch (error: Exception) {
            log.error("Dokończenie zadania nie powiodło się ({})", error.javaClass.simpleName)
            raw
        }
    } else {
        raw
    }
    try {
        memory.recordReply(conversation, text)
    } catch (error: Exception) {
        log.error("Wynik nie trafił do rozmowy ({})", error.javaClass.simpleName)
        return
    }
    board.markResultsReported(listOf(id))
    log.info("Zatwierdzony wynik trafia do tej samej rozmowy")
}

private val log = LoggerFactory.getLogger("aiagent.app.ApprovalRoutes")

private fun AgentTask.toResponse(): ApprovalResponse = ApprovalResponse(
    id = id,
    operation = operation,
    requiredPermission = requiredPermission.name,
    state = state.name,
    requestedBy = requestedBy,
    output = output,
)
