package aiagent.agent.subagent

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.utils.io.use
import aiagent.agent.approval.replyWithApprovalPage
import aiagent.agent.mcp.FetchTools
import aiagent.agent.mcp.PendingFetches
import aiagent.agent.mcp.isBrowserTask
import aiagent.agent.router.ModelRouter
import aiagent.agent.trace.AgentTraces
import org.slf4j.LoggerFactory

/** Agent informacji w tym samym procesie. Każdy adres czeka na jedno zatwierdzenie. */
interface ResearchAgent : SubAgent {
    override val kind: SubAgentKind
        get() = SubAgentKind.RESEARCH

    suspend fun handle(task: String): String
}

class KoogResearchAgent(
    private val router: ModelRouter,
    private val fetches: PendingFetches,
) : ResearchAgent {
    override suspend fun handle(task: String): String {
        val url = explicitLookup(task)
        if (url != null) {
            log.info("Agent research przygotowuje pobranie")
            val message = FetchTools(fetches).fetchUrl(url)
            return replyWithApprovalPage(message, message.contains("Czeka na zatwierdzenie"))
        }
        log.info("Agent research bierze zadanie")
        var requested = false
        val fetchTools = FetchTools(fetches) { requested = true }
        val chosen = router.forTurn(task)
        val agent = AIAgent(
            promptExecutor = chosen.executor(),
            llmModel = chosen.model(),
            toolRegistry = ToolRegistry { tools(fetchTools) },
            systemPrompt = SYSTEM_PROMPT,
            id = "research",
        )
        val reply = AgentTraces.model { agent.use { it.run(task) } }
        return replyWithApprovalPage(reply, requested)
    }

    private companion object {
        private val log = LoggerFactory.getLogger(KoogResearchAgent::class.java)
        private const val SYSTEM_PROMPT: String =
            "Jesteś agentem research. Szukasz informacji przez fetch_url. " +
                "Każdy adres tworzy jedno oczekujące zatwierdzenie i nie jest pobierany wcześniej. " +
                "Nie mów, że strona już została pobrana."
    }
}

fun isResearchTask(userTurn: String): Boolean {
    if (isBrowserTask(userTurn)) return false
    val latest = userTurn.lineSequence().lastOrNull { line -> line.startsWith("user:") } ?: userTurn
    return RESEARCH_CUE.containsMatchIn(latest.foldPolish())
}

internal fun explicitLookup(task: String): String? {
    val latest = task.lineSequence().lastOrNull { line -> line.startsWith("user:") }?.removePrefix("user:")
        ?: task
    val match = URL.find(latest) ?: return null
    val url = match.value.trimEnd('.', ',', ';', ')').let { found ->
        if (found.endsWith("?") && found.indexOf('?') == found.lastIndex) found.dropLast(1) else found
    }
    if (!url.startsWith("http://") && !url.startsWith("https://")) return null
    return url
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

private val RESEARCH_CUE = Regex(
    """https?://\S+|\b(zbadaj|wyszukaj|research|lookup|w internecie|pobierz stron\w*|sprawdz stron\w*|co jest na stronie)\b""",
)

private val URL = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
