package aiagent.agent.prompt

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.utils.io.use
import aiagent.agent.router.ModelRouter
import aiagent.agent.router.isSkippableFreeFailure
import aiagent.agent.trace.AgentTraces
import org.slf4j.LoggerFactory

private val DIACRITIC = Regex("[ąćęłńóśźżĄĆĘŁŃÓŚŹŻ]")
private val WORD = Regex("[\\p{L}']+")

private val ENGLISH_WORDS = setOf(
    "the", "and", "for", "with", "this", "that", "from", "you", "your",
    "have", "will", "let", "write", "prepare", "covering", "i'll",
)

private val POLISH_WORDS = setOf(
    "się", "nie", "jest", "oraz", "albo", "przez", "który", "która", "które",
    "też", "już", "tylko", "można", "trzeba", "będzie", "są", "jak", "żeby",
    "jeśli", "gdy", "czy", "ale", "jestem", "masz", "proszę", "dziękuję",
)

/**
 * Prawda, gdy odpowiedź wygląda jak angielski tekst bez polskich znaków.
 * Krótka polska wypowiedź bez ogonków nie jest tu angielska.
 */
fun replyNeedsPolishRewrite(text: String): Boolean {
    val trimmed = text.trim()
    if (trimmed.isEmpty() || DIACRITIC.containsMatchIn(trimmed)) return false
    val words = WORD.findAll(trimmed.lowercase()).map { it.value }.toList()
    if (words.isEmpty()) return false
    val english = words.count { it in ENGLISH_WORDS }
    val polish = words.count { it in POLISH_WORDS }
    return english >= 2 && english > polish
}

/**
 * Gdy model zignoruje polecenie i odda angielski tekst, to samo wywołanie przepisuje go na polski.
 * Następny model jest nadal z listy `:free`. Płatny model nie wchodzi.
 */
suspend fun ensurePolishReply(owner: ModelRouter, answeredBy: ModelRouter, reply: String): String {
    if (!replyNeedsPolishRewrite(reply)) return reply
    log.info("Odpowiedź nie jest po polsku. Poprawiam na polski modelem {}", answeredBy.modelId)
    var current = answeredBy
    val excluded = linkedSetOf<String>()
    repeat(POLISH_REWRITES) {
        try {
            val rewritten = rewriteInPolish(current, reply).trim()
            if (rewritten.isNotEmpty() && !replyNeedsPolishRewrite(rewritten)) return rewritten
            if (rewritten.isNotEmpty()) {
                log.info("Poprawka modelu {} nadal nie jest po polsku.", current.modelId)
            }
        } catch (error: Exception) {
            val skip = current.providerName == "openrouter" &&
                current.modelId.endsWith(":free") &&
                isSkippableFreeFailure(error)
            if (!skip) {
                log.warn("Nie udało się poprawić języka ({})", error.javaClass.simpleName)
                return reply
            }
            log.info("Darmowy model {} jest ograniczony przy poprawie języka.", current.modelId)
        }
        excluded += current.modelId
        val next = owner.anotherFree(excluded) ?: return reply
        log.info("Następny darmowy model do poprawy języka: {}", next.modelId)
        current = next
    }
    return reply
}

private suspend fun rewriteInPolish(active: ModelRouter, reply: String): String {
    val agent = AIAgent(
        promptExecutor = active.executor(),
        llmModel = active.model(),
        toolRegistry = ToolRegistry {},
        systemPrompt = POLISH_REWRITE,
        id = "polish",
    )
    return AgentTraces.model { agent.use { it.run(reply.take(REWRITE_LIMIT)) } }
}

private const val REWRITE_LIMIT: Int = 6000
private const val POLISH_REWRITES: Int = 3

private const val POLISH_REWRITE: String =
    "The user text is an assistant reply in the wrong language. " +
        "Rewrite it into Polish. Keep URLs, file paths, shell commands, and code unchanged. " +
        "Return only the Polish reply. Do not answer in English."

private val log = LoggerFactory.getLogger("aiagent.agent.prompt.PolishReply")
