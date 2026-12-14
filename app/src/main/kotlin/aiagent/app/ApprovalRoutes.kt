package aiagent.app

import aiagent.core.permission.PermissionLevel
import aiagent.core.task.AgentTask
import aiagent.core.task.TaskBoard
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
)

@Serializable
data class ApprovalListResponse(
    val approvals: List<ApprovalResponse>,
)

@Serializable
data class ApiMessage(
    val message: String,
)

internal fun Routing.approvalRoutes(board: TaskBoard) {
    get("/approvals") {
        call.respondText(
            renderApprovals(board.list()),
            ContentType.Text.Html.withCharset(Charsets.UTF_8),
        )
    }

    post("/approvals/{id}/approve") {
        call.decideAndRedirect(board, call.parameters["id"], approved = true)
    }
    post("/approvals/{id}/deny") {
        call.decideAndRedirect(board, call.parameters["id"], approved = false)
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
            respondDecision(board, call.parameters["id"], approved = true)
        }
        post("/{id}/deny") {
            respondDecision(board, call.parameters["id"], approved = false)
        }
    }
}

private suspend fun io.ktor.server.application.ApplicationCall.decideAndRedirect(
    board: TaskBoard,
    id: String?,
    approved: Boolean,
) {
    if (id == null || board.decide(id, approved) == null) {
        respond(HttpStatusCode.NotFound, "Nie ma takiej operacji.")
        return
    }
    respondRedirect("/approvals")
}

private suspend fun io.ktor.server.routing.RoutingContext.respondDecision(
    board: TaskBoard,
    id: String?,
    approved: Boolean,
) {
    val task = id?.let { board.decide(it, approved) }
    if (task == null) {
        call.respond(HttpStatusCode.NotFound, ApiMessage("approval not found"))
        return
    }
    call.respond(task.toResponse())
}

private fun AgentTask.toResponse(): ApprovalResponse = ApprovalResponse(
    id = id,
    operation = operation,
    requiredPermission = requiredPermission.name,
    state = state.name,
    requestedBy = requestedBy,
)
