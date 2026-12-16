package aiagent.app

import aiagent.agent.MainAgent
import aiagent.agent.a2a.PeerReply
import aiagent.agent.a2a.PeerTask
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Routing
import io.ktor.server.routing.post
import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory

/** Ten sam proces przyjmuje zadanie z drugiego komputera i odpowiada sam, bez drugiego serwera. */
fun Routing.peerRoutes(agent: MainAgent) {
    post("/a2a/tasks") {
        val task = try {
            call.receive<PeerTask>()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            call.respond(
                HttpStatusCode.BadRequest,
                PeerReply("", "remote", "Odmowa: zadanie jest nieczytelne."),
            )
            return@post
        }
        if (task.id.isBlank() || task.sender.isBlank() || task.text.isBlank() || task.text.length > MAX_INCOMING) {
            call.respond(
                HttpStatusCode.BadRequest,
                PeerReply(task.id, task.peer, "Odmowa: zadanie jest puste."),
            )
            return@post
        }
        log.info("A2A przyjmuje zadanie od peera")
        val answer = try {
            agent.reply(task.text).trim().ifEmpty { "Odmowa: peer nie oddał odpowiedzi." }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            log.info("A2A nie wykonał zadania peera")
            "Odmowa: peer nie wykonał zadania."
        }
        call.respond(PeerReply(taskId = task.id, peer = task.peer.ifBlank { "remote" }, text = answer))
    }
}

private const val MAX_INCOMING: Int = 2000

private val log = LoggerFactory.getLogger("aiagent.app.PeerRoutes")
