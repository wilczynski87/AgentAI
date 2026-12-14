package aiagent.app

import aiagent.agent.MainAgent
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChatApiTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun modelsListsAgentMain() = testApplication {
        application { module(agent = MainAgent { _ -> "nieużyte" }, board = InMemoryTaskBoard()) }
        val response = client.get("/v1/models")
        assertEquals(HttpStatusCode.OK, response.status)
        val body = json.decodeFromString<ModelListResponse>(response.bodyAsText())
        assertEquals("list", body.objectType)
        assertEquals(listOf("agent.main"), body.data.map { it.id })
    }

    @Test
    fun nonStreamCompletionReturnsAssistantMessage() = testApplication {
        var seen = ""
        application {
            module(
                agent = MainAgent { turn ->
                    seen = turn
                    "odpowiedz-testowa"
                },
                board = InMemoryTaskBoard(),
            )
        }
        val response = client.post("/v1/chat/completions") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {"model":"agent.main","messages":[{"role":"user","content":"Cześć"}],"temperature":0}
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.OK, response.status)
        val body = json.decodeFromString<ChatCompletionResponse>(response.bodyAsText())
        assertEquals("chat.completion", body.objectType)
        assertEquals("agent.main", body.model)
        assertEquals("assistant", body.choices.single().message.role)
        assertEquals("odpowiedz-testowa", body.choices.single().message.content)
        assertEquals("stop", body.choices.single().finishReason)
        assertEquals("user: Cześć", seen)
    }

    @Test
    fun streamCompletionEndsWithDone() = testApplication {
        application {
            module(agent = MainAgent { _ -> "kawałek odpowiedzi" }, board = InMemoryTaskBoard())
        }
        val response = client.post("/v1/chat/completions") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {"model":"agent.main","stream":true,"messages":[{"role":"user","content":[{"type":"text","text":"hej"}]}]}
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.OK, response.status)
        assertTrue(response.contentType().toString().contains("text/event-stream"))
        val text = response.bodyAsText()
        assertTrue(text.contains("\"object\":\"chat.completion.chunk\""))
        assertTrue(text.contains("kawałek odpowiedzi"))
        assertTrue(text.contains("\"finish_reason\":\"stop\""))
        assertTrue(text.trimEnd().endsWith("data: [DONE]"))
        assertTrue(text.contains("data: "))
    }

    @Test
    fun unknownModelIsNotFound() = testApplication {
        application { module(agent = MainAgent { _ -> "nie" }, board = InMemoryTaskBoard()) }
        val response = client.post("/v1/chat/completions") {
            contentType(ContentType.Application.Json)
            setBody("""{"model":"other","messages":[{"role":"user","content":"x"}]}""")
        }
        assertEquals(HttpStatusCode.NotFound, response.status)
        val error = json.decodeFromString<OpenAiErrorResponse>(response.bodyAsText())
        assertEquals("model_not_found", error.error.code)
    }

    @Test
    fun healthIsOk() = testApplication {
        application { module(agent = MainAgent { _ -> "nie" }, board = InMemoryTaskBoard()) }
        val response = client.get("/health")
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(HealthResponse("ok"), json.decodeFromString<HealthResponse>(response.bodyAsText()))
        assertEquals(HttpStatusCode.NoContent, client.get("/favicon.ico").status)
    }
}
