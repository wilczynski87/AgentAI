package aiagent.agent.a2a

import java.util.UUID
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory

/** Jedno zadanie od głównego agenta do jednego peera. */
@Serializable
data class PeerTask(
    val id: String,
    val sender: String,
    val peer: String,
    val text: String,
)

/** Odpowiedź peera na jedno zadanie. */
@Serializable
data class PeerReply(
    val taskId: String,
    val peer: String,
    val text: String,
)

fun interface AgentPeer {
    suspend fun accept(task: PeerTask): PeerReply
}

/**
 * Peer w tym samym procesie. Nie otwiera portu i nie woła innej maszyny.
 */
class LoopbackPeer(
    val name: String = LOOPBACK,
) : AgentPeer {
    override suspend fun accept(task: PeerTask): PeerReply {
        if (task.peer != name || task.sender.isBlank() || task.text.isBlank()) {
            log.info("zadanie A2A odrzucone")
            return PeerReply(task.id, name, "Odmowa: zadanie nie pasuje do peera loopback.")
        }
        log.info("peer loopback przyjmuje zadanie")
        return PeerReply(task.id, name, "Odpowiedź peera: ${task.text}")
    }

    companion object {
        const val LOOPBACK: String = "loopback"
        private val log = LoggerFactory.getLogger(LoopbackPeer::class.java)
    }
}

fun interface AgentExchange {
    suspend fun send(task: PeerTask): PeerReply
}

/** Wysyłka zostaje w tym procesie. Pusty `A2A_PEER_URL` wybiera tę ścieżkę. */
class LoopbackExchange(
    private val peer: AgentPeer = LoopbackPeer(),
) : AgentExchange {
    override suspend fun send(task: PeerTask): PeerReply {
        log.info("jedno zadanie A2A idzie do peera loopback")
        return peer.accept(task)
    }

    private companion object {
        private val log = LoggerFactory.getLogger(LoopbackExchange::class.java)
    }
}

fun peerTask(text: String, ids: () -> String = { UUID.randomUUID().toString() }): PeerTask =
    PeerTask(id = ids(), sender = "main", peer = LoopbackPeer.LOOPBACK, text = text)

/** `null`, gdy to nie jest prośba o jedno zadanie dla peera. */
fun peerTaskText(message: String): String? {
    val trimmed = latestUserLine(message)
    val match = PEER_ASK.find(trimmed.foldPolish()) ?: return null
    val text = trimmed.substring(match.groups[1]!!.range.first).trim()
    if (text.isEmpty() || text.length > MAX_TEXT || '\u0000' in text) return null
    return text
}

fun isPeerTask(message: String): Boolean =
    latestUserLine(message).foldPolish().startsWith("wyslij do peera:")

private fun latestUserLine(message: String): String =
    message.lineSequence().lastOrNull { line -> line.startsWith("user:") }?.removePrefix("user:")?.trim()
        ?: message.trim()

private fun String.foldPolish(): String = lowercase()
    .replace('ą', 'a')
    .replace('ć', 'c')
    .replace('ę', 'e')
    .replace('ł', 'l')
    .replace('ń', 'n')
    .replace('ó', 'o')
    .replace('ś', 's')
    .replace('ź', 'z')
    .replace('ż', 'z')

private val PEER_ASK = Regex("""^wyslij do peera:\s*(.*)$""")

private const val MAX_TEXT: Int = 500
