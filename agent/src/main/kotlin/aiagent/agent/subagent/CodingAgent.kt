package aiagent.agent.subagent

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.utils.io.use
import aiagent.agent.approval.replyWithApprovalPage
import aiagent.agent.filesystem.FilesystemTools
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.filesystem.replyWithFileText
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.mcp.ShellTools
import aiagent.agent.prompt.EnglishPrompt
import aiagent.agent.prompt.POLISH_ANSWER_INSTRUCTION
import aiagent.agent.prompt.POLISH_REPLY
import aiagent.agent.prompt.ensurePolishReply
import aiagent.agent.router.ModelRouter
import aiagent.agent.router.answerOnFreeModels
import aiagent.agent.router.answerPrompt
import aiagent.agent.trace.AgentTraces
import org.slf4j.LoggerFactory

/** Agent kodu w tym samym procesie. Odczyt jest wolny. Zapis czeka na zgodę. */
interface CodingAgent : SubAgent {
    override val kind: SubAgentKind
        get() = SubAgentKind.CODING

    suspend fun handle(task: String): String
}

class KoogCodingAgent(
    private val router: ModelRouter,
    private val files: LocalFilesystem,
    private val commands: PendingShellCommands,
    private val english: EnglishPrompt = EnglishPrompt { it },
) : CodingAgent {
    override suspend fun handle(task: String): String {
        val explicit = explicitFileWrite(task)
        if (explicit != null) {
            log.info("Agent kodu przygotowuje zapis")
            val message = FilesystemTools(files).writeFile(explicit.first, explicit.second)
            val pending = message.contains("Czeka na zatwierdzenie")
            return replyWithApprovalPage(message, pending)
        }
        log.info("Agent kodu bierze zadanie")
        var requested = false
        var readText: String? = null
        val filesystemTools = FilesystemTools(
            files = files,
            onRead = { text -> readText = text },
            onPendingWrite = { requested = true },
            onPendingRead = { requested = true },
        )
        val shellTools = ShellTools(commands) { requested = true }
        val prepared = router.prepare(task)
        val chosen = prepared.router
        val promptText = answerPrompt(
            if (prepared.english != null) task else english.prepare(task),
            prepared.english,
        )
        val reply = answerOnFreeModels(router, chosen) { active ->
            val agent = AIAgent(
                promptExecutor = active.executor(),
                llmModel = active.model(),
                toolRegistry = ToolRegistry {
                    tools(filesystemTools)
                    tools(shellTools)
                },
                systemPrompt = SYSTEM_PROMPT,
                id = "coding",
            )
            val raw = AgentTraces.model { agent.use { it.run(promptText) } }
            ensurePolishReply(router, active, raw)
        }
        return replyWithFileText(replyWithApprovalPage(reply, requested), readText)
    }

    private companion object {
        private val log = LoggerFactory.getLogger(KoogCodingAgent::class.java)
        private const val SYSTEM_PROMPT: String =
            "You are the coding agent. $POLISH_ANSWER_INSTRUCTION $POLISH_REPLY " +
                "Odczyt w katalogu projektu jest od razu. " +
                "Zapis w katalogu oraz odczyt i zapis poza nim tylko proszą o zatwierdzenie " +
                "i nic nie zmieniają wcześniej. run_command bez zapisu, usunięcia i instalacji rusza od razu. " +
                "Zapis, usunięcie i instalacja czekają na osobną zgodę. " +
                "Nie mów, że zapis albo odczyt poza katalogiem już się wykonał przed zatwierdzeniem."
    }
}

fun isCodingTask(userTurn: String): Boolean {
    val latest = userTurn.lineSequence().lastOrNull { line -> line.startsWith("user:") } ?: userTurn
    val text = latest.foldPolish()
    return FILE_NAME.containsMatchIn(text) || CODING_CUE.containsMatchIn(text)
}

internal fun explicitFileWrite(task: String): Pair<String, String>? {
    val latest = task.lineSequence().lastOrNull { line -> line.startsWith("user:") }?.removePrefix("user:")
        ?: task
    val match = EXPLICIT_WRITE.find(latest.trim()) ?: return null
    val path = match.groupValues[1].trim()
    val content = match.groupValues[2].trim()
    if (path.isEmpty() || content.isEmpty()) return null
    return path to content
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

private val FILE_NAME = Regex(
    """[\w./\\-]+\.(?:kt|kts|java|py|ts|tsx|js|jsx|md|json|yml|yaml|xml|gradle|html|css|sql|go|rs|txt)\b""",
)

private val CODING_CUE = Regex(
    """\b(kod|kodu|kodem|funkcj\w*|klasa|klasy|klase|zaimplementuj\w*|implement\w*|refaktor\w*|dopisz|w pliku|zapisz plik)\b""",
)

private val EXPLICIT_WRITE = Regex(
    """(?i)zapisz(?:\s+w)?\s+plik(?:u)?\s+(\S+)\s+z\s+tre(?:ścią|scia):\s*(.+)""",
)
