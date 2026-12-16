package aiagent.agent.a2a

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory

const val A2A_PEER_URL: String = "A2A_PEER_URL"

const val REMOTE_PEER: String = "remote"

enum class PeerLink {
    LOOPBACK,
    REMOTE,
    INVALID,
}

/** Pusty adres zostaje przy loopback. Zły adres nie udaje, że peer jest lokalny. */
fun peerLink(env: (String) -> String?): PeerLink {
    val raw = env(A2A_PEER_URL)?.trim().orEmpty()
    if (raw.isEmpty()) return PeerLink.LOOPBACK
    return if (peerBaseUrl(raw) == null) PeerLink.INVALID else PeerLink.REMOTE
}

/**
 * Pusty `A2A_PEER_URL` zostawia loopback w tym procesie.
 * Ustawiony adres wysyła zadanie na drugi komputer, na `POST /a2a/tasks`.
 */
fun agentExchange(
    env: (String) -> String?,
    remote: suspend (baseUrl: String, task: PeerTask) -> PeerReply = ::postPeerTask,
): AgentExchange {
    val raw = env(A2A_PEER_URL)?.trim().orEmpty()
    if (raw.isEmpty()) return LoopbackExchange()
    val base = peerBaseUrl(raw) ?: return RefusingExchange(
        "Odmowa: adres peera musi być http albo https.",
    )
    return RemoteExchange(base, remote)
}

/** Jedno zadanie HTTP do drugiego procesu Ktor. Test podaje fałszywego peera zamiast sieci. */
class RemoteExchange(
    private val baseUrl: String,
    private val remote: suspend (baseUrl: String, task: PeerTask) -> PeerReply,
) : AgentExchange {
    override suspend fun send(task: PeerTask): PeerReply {
        log.info("jedno zadanie A2A idzie do peera zdalnego")
        return remote(baseUrl, task.copy(peer = REMOTE_PEER))
    }

    private companion object {
        private val log = LoggerFactory.getLogger(RemoteExchange::class.java)
    }
}

internal suspend fun postPeerTask(baseUrl: String, task: PeerTask): PeerReply {
    val http = HttpClient(CIO) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; explicitNulls = false })
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            requestTimeoutMillis = PEER_TIMEOUT_MS
            socketTimeoutMillis = PEER_TIMEOUT_MS
        }
    }
    try {
        val response = http.post(baseUrl.trimEnd('/') + "/a2a/tasks") {
            contentType(ContentType.Application.Json)
            setBody(task)
        }
        if (!response.status.isSuccess()) {
            log.info("peer zdalny nie przyjął zadania ({})", response.status.value)
            return remoteRefusal(task)
        }
        val reply = response.body<PeerReply>()
        if (reply.text.isBlank()) return remoteRefusal(task)
        return reply
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        log.info("peer zdalny nie odpowiedział")
        return remoteRefusal(task)
    } finally {
        http.close()
    }
}

internal fun peerBaseUrl(raw: String): String? {
    val clean = raw.trim().trimEnd('/')
    if (clean.isEmpty() || clean.length > MAX_BASE || clean.any { it.isWhitespace() }) return null
    val lower = clean.lowercase()
    if (!lower.startsWith("https://") && !lower.startsWith("http://")) return null
    if (lower == "https://" || lower == "http://") return null
    return clean
}

private class RefusingExchange(private val message: String) : AgentExchange {
    override suspend fun send(task: PeerTask): PeerReply = PeerReply(task.id, task.peer, message)
}

private fun remoteRefusal(task: PeerTask): PeerReply =
    PeerReply(task.id, task.peer, "Odmowa: nie udało się wysłać zadania do peera.")

private const val MAX_BASE: Int = 2000
private const val PEER_TIMEOUT_MS: Long = 180_000

private val log = LoggerFactory.getLogger("aiagent.agent.a2a.RemotePeer")
