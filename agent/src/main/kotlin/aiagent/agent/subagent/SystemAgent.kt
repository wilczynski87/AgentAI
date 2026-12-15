package aiagent.agent.subagent

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.utils.io.use
import aiagent.agent.approval.replyWithApprovalPage
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.mcp.ShellTools
import aiagent.agent.router.ModelRouter
import aiagent.agent.trace.AgentTraces
import org.slf4j.LoggerFactory

/**
 * Agent systemu w tym samym procesie.
 * Polecenie czeka na jedną zgodę i rusza w kontenerze, nie na hoście.
 */
interface SystemAgent : SubAgent {
    override val kind: SubAgentKind
        get() = SubAgentKind.SYSTEM

    suspend fun handle(task: String): String
}

class KoogSystemAgent(
    private val router: ModelRouter,
    private val commands: PendingShellCommands,
) : SystemAgent {
    override suspend fun handle(task: String): String {
        val command = explicitCommand(task)
        if (command != null) {
            log.info("Agent system przygotowuje polecenie")
            val message = ShellTools(commands).runCommand(command)
            return replyWithApprovalPage(message, !message.startsWith("Odmowa:"))
        }
        log.info("Agent system bierze zadanie")
        var requested = false
        val shellTools = ShellTools(commands) { requested = true }
        val chosen = router.forTurn(task)
        val agent = AIAgent(
            promptExecutor = chosen.executor(),
            llmModel = chosen.model(),
            toolRegistry = ToolRegistry { tools(shellTools) },
            systemPrompt = SYSTEM_PROMPT,
            id = "system",
        )
        val reply = AgentTraces.model { agent.use { it.run(task) } }
        return replyWithApprovalPage(reply, requested)
    }

    private companion object {
        private val log = LoggerFactory.getLogger(KoogSystemAgent::class.java)
        private const val SYSTEM_PROMPT: String =
            "Jesteś agentem systemu. Odpowiadasz na pytania o terminal, zasoby i Dockera. " +
                "run_command tylko prosi o jedno polecenie. Nie uruchamia go. " +
                "Polecenie rusza w kontenerze dopiero po zatwierdzeniu, nie na hoście. " +
                "Nie mów, że polecenie już się wykonało."
    }
}

fun isSystemTask(userTurn: String): Boolean {
    val latest = userTurn.lineSequence().lastOrNull { line -> line.startsWith("user:") } ?: userTurn
    return SYSTEM_CUE.containsMatchIn(latest.foldPolish())
}

internal fun explicitCommand(task: String): String? {
    val latest = task.lineSequence().lastOrNull { line -> line.startsWith("user:") }?.removePrefix("user:")
        ?: task
    val match = EXPLICIT_COMMAND.find(latest.trim()) ?: return null
    val command = match.groupValues[1].lineSequence().firstOrNull()?.trim().orEmpty()
    if (command.isEmpty()) return null
    return command
}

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

private val SYSTEM_CUE = Regex(
    """\b(terminal\w*|polecen\w*|komend\w*|uruchom\w*|echo|docker|kontener\w*|zasob\w*|cpu|dysk\w*|pamiec\w*|df|free)\b""",
)

private val EXPLICIT_COMMAND = Regex(
    """(?i)(?:uruchom(?:\s+w\s+terminalu)?|polecenie|komenda)\s*:\s*(.+)""",
)
