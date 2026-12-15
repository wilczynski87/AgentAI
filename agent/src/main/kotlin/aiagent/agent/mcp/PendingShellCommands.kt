package aiagent.agent.mcp

import aiagent.agent.approval.APPROVALS_PAGE_URL
import aiagent.agent.approval.ApprovalEffect
import aiagent.agent.approval.REPEATED_STEP
import aiagent.agent.approval.RequestPermit
import aiagent.agent.approval.TERMINAL_ALREADY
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
    private val permit: RequestPermit? = null,
) : ApprovalEffect {
    private val pending = LinkedHashMap<String, String>()
    private val gate = Any()

    fun stage(command: String): String = plan(command).message

    /** Po jednej zgodzie na terminal kolejne polecenie tego żądania rusza od razu. */
    suspend fun resolve(command: String): String {
        val planned = plan(command)
        val next = planned.runNow ?: return planned.message
        return runGranted(next)
    }

    override suspend fun commit(id: String) {
        val command = synchronized(gate) { pending[id] } ?: return
        val extra = permit?.peekCommands(id).orEmpty()
        val primary = runner?.run(command) ?: throw ShellCommandFailed()
        val parts = mutableListOf(primary)
        for (more in extra) {
            parts += try {
                runner.run(more)
            } catch (_: ShellCommandFailed) {
                "Nie udało się wykonać polecenia."
            }
        }
        onOutput(id, parts.joinToString("\n\n"))
        synchronized(gate) { pending.remove(id) }
        permit?.finish(id)
        log.info("run_command wykonał zatwierdzone polecenie")
    }

    override fun discard(id: String) {
        synchronized(gate) { pending.remove(id) }
        permit?.clear(id)
    }

    private fun plan(command: String): Plan {
        if (runner == null) {
            log.info("run_command odmówił, bo serwer poleceń nie jest ustawiony")
            return Plan("Odmowa: serwer poleceń nie jest ustawiony.")
        }
        val clean = command.trim()
        if (clean.isEmpty() || clean.length > MAX_COMMAND || '\u0000' in clean) {
            log.info("run_command odmówił pustego albo zbyt długiego polecenia")
            return Plan("Odmowa: puste lub zbyt długie polecenie.")
        }
        if (permit != null && permit.repeated("cmd:$clean")) {
            log.info("run_command zatrzymał powtórzony krok")
            return Plan(REPEATED_STEP)
        }
        val change = changesTheComputer(clean)
        if (permit != null && !change) {
            when (permit.terminalGate()) {
                RequestPermit.Gate.GRANTED -> return Plan("", runNow = clean)
                RequestPermit.Gate.PENDING -> {
                    permit.queueCommand(clean)
                    log.info("run_command nie prosi drugi raz w tym żądaniu")
                    return Plan(TERMINAL_ALREADY)
                }
                RequestPermit.Gate.NONE -> Unit
            }
        }
        val title = "Polecenie: " + clean.lineSequence().first().take(TITLE_LIMIT)
        val id = approvals.record(title)
        synchronized(gate) { pending[id] = clean }
        if (!change) permit?.beginTerminal(id)
        log.info("run_command czeka na zatwierdzenie")
        return Plan(
            "Polecenie nie zostało uruchomione. Czeka na zatwierdzenie: $APPROVALS_PAGE_URL " +
                "Po zatwierdzeniu wynik trafia do tej samej rozmowy.",
        )
    }

    private suspend fun runGranted(command: String): String = try {
        val output = runner?.run(command) ?: throw ShellCommandFailed()
        log.info("run_command wykonał polecenie z już udzielonej zgody")
        output
    } catch (_: ShellCommandFailed) {
        "Nie udało się wykonać polecenia."
    }

    private data class Plan(val message: String, val runNow: String? = null)

    private companion object {
        private val log = LoggerFactory.getLogger(PendingShellCommands::class.java)
        private const val MAX_COMMAND: Int = 2000
        private const val TITLE_LIMIT: Int = 160
    }
}

/** Zapis, usunięcie albo instalacja. Taka komenda zawsze czeka na własną zgodę. */
internal fun changesTheComputer(command: String): Boolean {
    val text = command.lowercase()
    if (DELETE.containsMatchIn(text)) return true
    if (INSTALL.containsMatchIn(text)) return true
    if (WRITE.containsMatchIn(text)) return true
    return false
}

private val DELETE = Regex("""(?:^|[;&|`\n])\s*(?:sudo\s+)?(?:rm|rmdir|unlink)\b""")

private val INSTALL = Regex(
    """(?:^|[;&|`\n])\s*(?:sudo\s+)?(?:apt-get|apt|npm|pnpm|yarn|pip3|pip|brew|dnf|yum|pacman|gem|cargo)\s+install\b""",
)

private val WRITE = Regex("""(?:^|[;&|`\n])\s*(?:sudo\s+)?tee\b|(?<![&>])>>?(?![&>])""")
