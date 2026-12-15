package aiagent.app

import aiagent.agent.KoogMainAgent
import aiagent.agent.MainAgent
import aiagent.agent.approval.ApprovalRecorder
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.filesystem.WriteApprovalSink
import aiagent.agent.filesystem.allowedFilesRoot
import aiagent.core.permission.PermissionLevel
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
import org.slf4j.LoggerFactory

fun main() {
    val env = DotEnv.environment()
    val board = InMemoryTaskBoard().withStageOneExample()
    val files = LocalFilesystem(allowedFilesRoot(env), board.asWriteApprovalSink())
    val agent = KoogMainAgent.fromEnvironment(env, board.asApprovalRecorder(), files)
    val log = LoggerFactory.getLogger("aiagent.app")
    log.info("Dostawca modelu: {} ({})", agent.providerName, agent.modelId)
    log.info("Katalog plików: {}", files.sourceId)
    agent.startupNote?.let { log.info(it) }
    val port = env("PORT")?.toIntOrNull() ?: 8080
    embeddedServer(Netty, port = port, host = "0.0.0.0") {
        module(agent = agent, board = board, files = files)
    }.start(wait = true)
}

/**
 * Składa jeden proces: czat zgodny z OpenAI, ekran zatwierdzeń i health.
 * Domyślny agent woła Ollamę przez Kooga. Testy podają własną implementację [MainAgent].
 */
fun Application.module(
    agent: MainAgent? = null,
    board: TaskBoard = InMemoryTaskBoard().withStageOneExample(),
    files: LocalFilesystem? = null,
) {
    val filesystem = files ?: if (agent == null) {
        LocalFilesystem(allowedFilesRoot({ name -> System.getenv(name) }), board.asWriteApprovalSink())
    } else {
        null
    }
    val mainAgent = agent ?: KoogMainAgent.fromEnvironment(
        approvals = board.asApprovalRecorder(),
        files = requireNotNull(filesystem),
    )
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
        chatRoutes(mainAgent)
        approvalRoutes(board, filesystem)
    }
}

/** To samo miejsce, które czyta strona /approvals. Sama prośba niczego nie wykonuje. */
fun TaskBoard.asApprovalRecorder(): ApprovalRecorder = ApprovalRecorder { title ->
    submit(title, PermissionLevel.READ, "agent.main")
}

/** Zapis pliku. Dysk zmienia się dopiero po zatwierdzeniu tego rekordu. */
fun TaskBoard.asWriteApprovalSink(): WriteApprovalSink = WriteApprovalSink { title ->
    submit(title, PermissionLevel.WRITE, "agent.main").id
}
