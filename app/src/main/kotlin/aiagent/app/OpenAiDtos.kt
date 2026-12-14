package aiagent.app

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Serializable
data class ChatCompletionRequest(
    val model: String,
    val messages: List<ChatMessageDto> = emptyList(),
    val stream: Boolean = false,
)

@Serializable
data class ChatMessageDto(
    val role: String,
    val content: JsonElement? = null,
)

@Serializable
data class ChatCompletionResponse(
    val id: String,
    @SerialName("object") val objectType: String,
    val created: Long,
    val model: String,
    val choices: List<ChatChoice>,
)

@Serializable
data class ChatChunkResponse(
    val id: String,
    @SerialName("object") val objectType: String,
    val created: Long,
    val model: String,
    val choices: List<ChatChunkChoice>,
)

@Serializable
data class ChatChoice(
    val index: Int,
    val message: ChatReplyMessage,
    @SerialName("finish_reason") val finishReason: String,
)

@Serializable
data class ChatChunkChoice(
    val index: Int,
    val delta: ChatDelta,
    @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
data class ChatReplyMessage(
    val role: String,
    val content: String,
)

@Serializable
data class ChatDelta(
    val role: String? = null,
    val content: String? = null,
)

@Serializable
data class ModelListResponse(
    @SerialName("object") val objectType: String,
    val data: List<ModelCard>,
)

@Serializable
data class ModelCard(
    val id: String,
    @SerialName("object") val objectType: String,
    val created: Long,
    @SerialName("owned_by") val ownedBy: String,
)

@Serializable
data class OpenAiErrorResponse(
    val error: OpenAiErrorBody,
)

@Serializable
data class OpenAiErrorBody(
    val message: String,
    val type: String,
    val code: String,
)

@Serializable
data class HealthResponse(
    val status: String,
)

internal fun conversationText(messages: List<ChatMessageDto>): String =
    messages.joinToString(separator = "\n") { message ->
        "${message.role}: ${message.content.asPlainText().trim()}"
    }.trim()

internal fun JsonElement?.asPlainText(): String = when (this) {
    null, is JsonNull -> ""
    is JsonPrimitive -> contentOrNull.orEmpty()
    is JsonArray -> joinToString(separator = "") { element -> element.asPlainTextFromPart() }
    is JsonObject -> this["text"].asPlainText()
}

private fun JsonElement.asPlainTextFromPart(): String = when (this) {
    is JsonObject -> this["text"].asPlainText()
    else -> asPlainText()
}
