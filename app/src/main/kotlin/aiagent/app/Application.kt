package aiagent.app

import aiagent.agent.KoogMainAgent
import aiagent.agent.MainAgent
import aiagent.core.task.TaskBoard
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.response.respond
import io.ktor.server.response.respondRedirect
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json

fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    embeddedServer(Netty, port = port, host = "0.0.0.0") {
        module()
    }.start(wait = true)
}

/**
 * Składa jeden proces: czat zgodny z OpenAI, ekran zatwierdzeń i health.
 * Domyślny agent woła Ollamę przez Kooga. Testy podają własną implementację [MainAgent].
 */
fun Application.module(
    agent: MainAgent = KoogMainAgent.fromEnvironment(),
    board: TaskBoard = InMemoryTaskBoard().withStageOneExample(),
) {
    install(ContentNegotiation) {
        json(
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
                explicitNulls = false
            },
        )
    }
    install(CORS) {
        anyHost()
        allowHeader(HttpHeaders.Authorization)
        allowHeader(HttpHeaders.ContentType)
        allowMethod(HttpMethod.Get)
        allowMethod(HttpMethod.Post)
        allowMethod(HttpMethod.Options)
    }
    routing {
        get("/health") {
            call.respond(HealthResponse(status = "ok"))
        }
        get("/favicon.ico") {
            call.respond(HttpStatusCode.NoContent)
        }
        get("/") {
            call.respondRedirect("/approvals")
        }
        chatRoutes(agent)
        approvalRoutes(board)
    }
}
