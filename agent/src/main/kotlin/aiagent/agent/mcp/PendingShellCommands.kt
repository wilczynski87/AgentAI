package aiagent.agent.mcp

import aiagent.agent.approval.APPROVALS_PAGE_URL
import aiagent.agent.approval.ApprovalEffect
import aiagent.agent.filesystem.WriteApprovalSink
import org.slf4j.LoggerFactory

/**
 * Polecenie czeka na jedną zgodę. [stage] nie woła [runner].
 * [commit] woła go raz, po zatwierdzeniu.
 */
class PendingShellCommands(
    private val runner: ShellCommandRunner?,
    private val approvals: WriteApprovalSink,
    private val onOutput: (id: String, output: String) -> Unit = { _, _ -> },
) : ApprovalEffect {
    private val pending = LinkedHashMap<String, String>()
    private val gate = Any()

    fun stage(command: String): String {
        if (runner == null) {
            log.info("run_command odmówił, bo serwer poleceń nie jest ustawiony")
            return "Odmowa: serwer poleceń nie jest ustawiony."
        }
        val clean = command.trim()
        if (clean.isEmpty() || clean.length > MAX_COMMAND || '\u0000' in clean) {
            log.info("run_command odmówił pustego albo zbyt długiego polecenia")
            return "Odmowa: puste lub zbyt długie polecenie."
        }
        val title = "Polecenie: " + clean.lineSequence().first().take(TITLE_LIMIT)
        val id = approvals.record(title)
        synchronized(gate) { pending[id] = clean }
        log.info("run_command czeka na zatwierdzenie")
        return "Polecenie nie zostało uruchomione. Czeka na zatwierdzenie: $APPROVALS_PAGE_URL " +
            "Po zatwierdzeniu następna wiadomość w czacie poda wynik."
    }

    override suspend fun commit(id: String) {
        val command = synchronized(gate) { pending[id] } ?: return
        val output = runner?.run(command) ?: throw ShellCommandFailed()
        onOutput(id, output)
        synchronized(gate) { pending.remove(id) }
        log.info("run_command wykonał zatwierdzone polecenie")
    }

    override fun discard(id: String) {
        synchronized(gate) { pending.remove(id) }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(PendingShellCommands::class.java)
        private const val MAX_COMMAND: Int = 2000
        private const val TITLE_LIMIT: Int = 160
    }
}
