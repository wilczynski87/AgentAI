package aiagent.app

import aiagent.agent.MainAgent
import aiagent.agent.approval.CurrentRequest
import aiagent.agent.memory.ChatTurn
import aiagent.agent.memory.ConversationMemory
import aiagent.agent.memory.NoConversationMemory
import aiagent.agent.schedule.ReminderScheduler
import aiagent.agent.schedule.explicitReminder
import aiagent.agent.schedule.isReminderAsk
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.Routing
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.withContext
import java.util.UUID

private val chatJson = Json {
    encodeDefaults = true
    explicitNulls = false
}

internal fun Routing.chatRoutes(
    agent: MainAgent,
    memory: ConversationMemory = NoConversationMemory,
    reminders: ReminderScheduler = ReminderScheduler(),
) {
    route("/v1") {
        get("/models") {
            call.respond(
                ModelListResponse(
                    objectType = "list",
                    data = listOf(
                        ModelCard(
                            id = MAIN_MODEL_ID,
                            objectType = "model",
                            created = 0,
                            ownedBy = "ai-agent",
                        ),
                    ),
                ),
            )
        }

        post("/chat/completions") {
            val request = call.receive<ChatCompletionRequest>()
            if (request.model != MAIN_MODEL_ID) {
                call.respond(
                    HttpStatusCode.NotFound,
                    openAiError(
                        message = "Model ${request.model} is not available. Use $MAIN_MODEL_ID.",
                        type = "invalid_request_error",
                        code = "model_not_found",
                    ),
                )
                return@post
            }
            val turns = request.messages.map { message -> ChatTurn(message.role, message.content.asPlainText()) }
            val conversationId = conversationKey(call.request.headers["X-Conversation-Id"], turns)
            val turn = try {
                memory.promptFor(conversationId, turns)
            } catch (error: Exception) {
                call.application.environment.log.error(
                    "Pamięć rozmów nie odczytała historii ({})",
                    error.javaClass.simpleName,
                )
                call.respond(
                    HttpStatusCode.BadGateway,
                    openAiError(
                        message = "Conversation memory is unavailable.",
                        type = "server_error",
                        code = "memory_unavailable",
                    ),
                )
                return@post
            }
            if (turn.isEmpty()) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    openAiError(
                        message = "messages must include text",
                        type = "invalid_request_error",
                        code = "empty_messages",
                    ),
                )
                return@post
            }

            val latestUser = turns.lastOrNull { it.role.equals("user", ignoreCase = true) }?.content.orEmpty()
            val due = reminders.claim(conversationId)
            val reply = try {
                withContext(
                    BoundConversation(conversationId, latestUser) +
                        CurrentRequest(conversationId + ":" + UUID.randomUUID(), conversationId),
                ) {
                    when {
                        due != null -> due
                        isReminderAsk(latestUser) -> {
                            val parsed = explicitReminder(latestUser)
                            if (parsed == null) {
                                "Odmowa: podaj liczbę minut od 1 do 10 i treść po dwukropku."
                            } else {
                                reminders.stage(conversationId, parsed.minutes, parsed.text)
                            }
                        }
                        else -> agent.reply(turn)
                    }
                }
            } catch (error: Exception) {
                call.application.environment.log.error("Main agent call failed ({})", error.javaClass.simpleName)
                call.respond(
                    HttpStatusCode.BadGateway,
                    openAiError(
                        message = "Model call failed.",
                        type = "server_error",
                        code = "model_call_failed",
                    ),
                )
                return@post
            }
            try {
                memory.recordReply(conversationId, reply)
            } catch (error: Exception) {
                call.application.environment.log.error(
                    "Pamięć rozmów nie zapisała odpowiedzi ({})",
                    error.javaClass.simpleName,
                )
            }

            val id = "chatcmpl-${UUID.randomUUID()}"
            val created = System.currentTimeMillis() / 1000
            if (request.stream) {
                call.response.header(HttpHeaders.CacheControl, "no-cache")
                call.response.header("X-Accel-Buffering", "no")
                call.respondTextWriter(contentType = ContentType.Text.EventStream) {
                    write(sse(chunk(id, created, request.model, delta = ChatDelta(role = "assistant"))))
                    reply.chunked(STREAM_PIECE).forEach { piece ->
                        write(sse(chunk(id, created, request.model, delta = ChatDelta(content = piece))))
                        flush()
                    }
                    write(
                        sse(
                            chunk(
                                id,
                                created,
                                request.model,
                                delta = ChatDelta(),
                                finishReason = "stop",
                            ),
                        ),
                    )
                    write("data: [DONE]\n\n")
                    flush()
                }
            } else {
                call.respond(
                    ChatCompletionResponse(
                        id = id,
                        objectType = "chat.completion",
                        created = created,
                        model = request.model,
                        choices = listOf(
                            ChatChoice(
                                index = 0,
                                message = ChatReplyMessage(role = "assistant", content = reply),
                                finishReason = "stop",
                            ),
                        ),
                    ),
                )
            }
        }
    }
}

private fun chunk(
    id: String,
    created: Long,
    model: String,
    delta: ChatDelta,
    finishReason: String? = null,
): String = chatJson.encodeToString(
    ChatChunkResponse(
        id = id,
        objectType = "chat.completion.chunk",
        created = created,
        model = model,
        choices = listOf(
            ChatChunkChoice(index = 0, delta = delta, finishReason = finishReason),
        ),
    ),
)

private fun sse(payload: String): String = "data: $payload\n\n"

internal fun openAiError(message: String, type: String, code: String): OpenAiErrorResponse =
    OpenAiErrorResponse(OpenAiErrorBody(message = message, type = type, code = code))

internal const val MAIN_MODEL_ID: String = "agent.main"

private const val STREAM_PIECE: Int = 48
