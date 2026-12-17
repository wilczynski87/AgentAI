package aiagent.app

import aiagent.agent.KoogMainAgent
import aiagent.agent.a2a.PeerLink
import aiagent.agent.a2a.peerLink
import aiagent.agent.MainAgent
import aiagent.agent.approval.ApprovalRecorder
import aiagent.agent.approval.ApprovalEffect
import aiagent.agent.approval.RequestPermit
import aiagent.agent.approval.OperationResult
import aiagent.agent.approval.OperationResults
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.filesystem.WriteApprovalSink
import aiagent.agent.filesystem.allowedFilesRoot
import aiagent.agent.mcp.PendingBrowser
import aiagent.agent.mcp.PendingFetches
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.mcp.browserSession
import aiagent.agent.mcp.pageFetcher
import aiagent.agent.mcp.shellRunner
import aiagent.agent.memory.ConversationMemory
import aiagent.agent.memory.NoConversationMemory
import aiagent.agent.schedule.ReminderScheduler
import aiagent.agent.trace.AgentTraces
import aiagent.core.permission.PermissionLevel
import aiagent.core.task.TaskBoard
import aiagent.core.task.TaskState
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.withCharset
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.application.ApplicationStopped
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory

fun main() {
    val env = DotEnv.environment()
    AgentTraces.install(env)
    val board = InMemoryTaskBoard().withStageOneExample()
    val permit = RequestPermit()
    val files = projectFilesystem(allowedFilesRoot(env), board, permit)
    val commands = pendingCommands(env, board, permit)
    val fetches = pendingFetches(env, board, permit)
    val browser = pendingBrowser(env, board, permit)
    val memory = conversationMemory(env)
    val agent = KoogMainAgent.fromEnvironment(
        env,
        board.asApprovalRecorder(),
        files,
        commands,
        fetches,
        browser,
        board.asOperationResults(),
    )
    val log = LoggerFactory.getLogger("aiagent.app")
    log.info("Dostawca modelu: {} ({})", agent.providerName, agent.modelId)
    log.info("Katalog plików: {}", files.sourceId)
    log.info("Pamięć rozmów: {}", memory.storeId)
    log.info(
        if (env("MCP_SHELL_URL")?.trim().isNullOrEmpty()) {
            "Klient MCP shell nie jest ustawiony"
        } else {
            "Klient MCP shell jest ustawiony"
        },
    )
    log.info(
        if (env("MCP_FETCH_URL")?.trim().isNullOrEmpty()) {
            "Klient MCP fetch nie jest ustawiony"
        } else {
            "Klient MCP fetch jest ustawiony"
        },
    )
    log.info(
        if (env("MCP_PLAYWRIGHT_URL")?.trim().isNullOrEmpty()) {
            "Klient MCP playwright nie jest ustawiony"
        } else {
            "Klient MCP playwright jest ustawiony"
        },
    )
    log.info(
        when (peerLink(env)) {
            PeerLink.LOOPBACK -> "A2A: peer loopback jest w tym procesie"
            PeerLink.REMOTE -> "A2A: peer zdalny jest ustawiony"
            PeerLink.INVALID -> "A2A: adres peera nie jest http ani https"
        },
    )
    agent.startupNote?.let { log.info(it) }
    val port = env("PORT")?.toIntOrNull() ?: 8080
    embeddedServer(Netty, port = port, host = "0.0.0.0") {
        module(
            agent = agent,
            board = board,
            files = files,
            commands = commands,
            fetches = fetches,
            browser = browser,
            memory = memory,
        )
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
    commands: PendingShellCommands? = null,
    fetches: PendingFetches? = null,
    browser: PendingBrowser? = null,
    memory: ConversationMemory? = null,
    reminders: ReminderScheduler? = null,
    continuation: TaskContinuation? = null,
) {
    val permit = RequestPermit()
    val filesystem = files ?: if (agent == null) {
        projectFilesystem(allowedFilesRoot({ name -> System.getenv(name) }), board, permit)
    } else {
        null
    }
    val shell = commands ?: if (agent == null) {
        pendingCommands({ name -> System.getenv(name) }, board, permit)
    } else {
        null
    }
    val pages = fetches ?: if (agent == null) {
        pendingFetches({ name -> System.getenv(name) }, board, permit)
    } else {
        null
    }
    val tabs = browser ?: if (agent == null) {
        pendingBrowser({ name -> System.getenv(name) }, board, permit)
    } else {
        null
    }
    val conversation = memory ?: if (agent == null) {
        conversationMemory { name -> System.getenv(name) }
    } else {
        NoConversationMemory
    }
    val mainAgent = agent ?: KoogMainAgent.fromEnvironment(
        approvals = board.asApprovalRecorder(),
        files = requireNotNull(filesystem),
        commands = requireNotNull(shell),
        fetches = requireNotNull(pages),
        browser = requireNotNull(tabs),
        results = board.asOperationResults(),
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
    val schedule = reminderLoop(reminders)
    routing {
        get("/health") {
            call.respond(HealthResponse(status = "ok"))
        }
        get("/favicon.ico") {
            call.respond(HttpStatusCode.NoContent)
        }
        get("/") {
            call.respondText(
                renderHistory(conversation, board.list()),
                ContentType.Text.Html.withCharset(Charsets.UTF_8),
            )
        }
        get("/conversations/{id}") {
            val id = call.parameters["id"]?.trim().orEmpty()
            val turns = conversation.storedTurns(id)
            if (turns == null) {
                call.respond(HttpStatusCode.NotFound, "Nie ma takiej rozmowy.")
                return@get
            }
            call.respondText(
                renderConversation(id, turns, board.list()),
                ContentType.Text.Html.withCharset(Charsets.UTF_8),
            )
        }
        get("/panel") {
            val pending = board.list().filter { it.state == TaskState.PENDING_APPROVAL }
            call.respondText(
                renderPanel(pending, schedule.current()),
                ContentType.Text.Html.withCharset(Charsets.UTF_8),
            )
        }
        chatRoutes(mainAgent, conversation, schedule)
        peerRoutes(mainAgent)
        approvalRoutes(
            board,
            listOfNotNull<ApprovalEffect>(filesystem, shell, pages, tabs),
            conversation,
            continuation ?: TaskContinuation { origin, material ->
                val koog = mainAgent as? KoogMainAgent
                if (koog == null) material else koog.continueWith(origin, material)
            },
        )
    }
}

private fun Application.reminderLoop(existing: ReminderScheduler?): ReminderScheduler {
    if (existing != null) return existing
    val created = ReminderScheduler()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val log = LoggerFactory.getLogger("aiagent.app")
    monitor.subscribe(ApplicationStopped) { scope.cancel() }
    scope.launch {
        log.info("Harmonogram przypomnień jest w tym procesie")
        while (isActive) {
            created.tick()
            delay(1_000)
        }
    }
    return created
}

private fun pendingBrowser(
    env: (String) -> String?,
    board: TaskBoard,
    permit: RequestPermit,
): PendingBrowser = PendingBrowser(
    session = browserSession(env),
    approvals = board.asBrowserApprovalSink(),
    onOutput = { id, output -> board.recordOutput(id, output) },
    permit = permit,
)

private fun pendingFetches(
    env: (String) -> String?,
    board: TaskBoard,
    permit: RequestPermit,
): PendingFetches = PendingFetches(
    fetcher = pageFetcher(env),
    approvals = board.asFetchApprovalSink(),
    onOutput = { id, output -> board.recordOutput(id, output) },
    permit = permit,
)

private fun pendingCommands(
    env: (String) -> String?,
    board: TaskBoard,
    permit: RequestPermit,
): PendingShellCommands = PendingShellCommands(
    runner = shellRunner(env),
    approvals = board.asCommandApprovalSink(),
    onOutput = { id, output -> board.recordOutput(id, output) },
    permit = permit,
)

/** To samo miejsce, które czyta strona /approvals. Sama prośba niczego nie wykonuje. */
fun TaskBoard.asApprovalRecorder(): ApprovalRecorder = ApprovalRecorder { title ->
    submit(title, PermissionLevel.READ, "agent.main", BoundConversation.id(), BoundConversation.task())
}

/** Jedno zatwierdzenie odczytu w rozmowie. Po nim kolejne odczyty nie pytają. */
fun TaskBoard.asReadApprovalSink(): WriteApprovalSink = WriteApprovalSink { title ->
    submit(title, PermissionLevel.READ, "agent.main", BoundConversation.id(), BoundConversation.task()).id
}

/** Zapis pliku. Dysk zmienia się dopiero po zatwierdzeniu tego rekordu. */
fun TaskBoard.asWriteApprovalSink(): WriteApprovalSink = WriteApprovalSink { title ->
    submit(title, PermissionLevel.WRITE, "agent.main", BoundConversation.id(), BoundConversation.task()).id
}

/** Katalog projektu oraz odczyty poza nim. Odczyt w środku jest od razu. */
fun projectFilesystem(
    root: java.nio.file.Path,
    board: TaskBoard,
    permit: RequestPermit? = null,
): LocalFilesystem = LocalFilesystem(
    root,
    board.asWriteApprovalSink(),
    board.asReadApprovalSink(),
    onOutput = { id, output -> board.recordOutput(id, output) },
    permit = permit,
)

/** Polecenie. Proces rusza dopiero po zatwierdzeniu tego rekordu, w kontenerze. */
fun TaskBoard.asCommandApprovalSink(): WriteApprovalSink = WriteApprovalSink { title ->
    submit(title, PermissionLevel.EXECUTE, "agent.main", BoundConversation.id(), BoundConversation.task()).id
}

/** Strona z sieci. Pobranie rusza dopiero po zatwierdzeniu tego rekordu. */
fun TaskBoard.asFetchApprovalSink(): WriteApprovalSink = WriteApprovalSink { title ->
    submit(title, PermissionLevel.READ, "agent.main", BoundConversation.id(), BoundConversation.task()).id
}

/** Przeglądarka. Otwarcie albo kliknięcie rusza dopiero po zatwierdzeniu tego rekordu. */
fun TaskBoard.asBrowserApprovalSink(): WriteApprovalSink = WriteApprovalSink { title ->
    submit(title, PermissionLevel.READ, "agent.main", BoundConversation.id(), BoundConversation.task()).id
}

/** Następna wiadomość czatu oddaje wynik zatwierdzonego polecenia albo pobrania. */
fun TaskBoard.asOperationResults(): OperationResults = object : OperationResults {
    override fun unreported(): List<OperationResult> =
        listUnreportedResults().map { task ->
            OperationResult(task.id, task.operation, task.output.orEmpty())
        }

    override fun markReported(ids: List<String>) {
        markResultsReported(ids)
    }
}
