package aiagent.agent

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.utils.io.use
import aiagent.agent.approval.ApprovalRecorder
import aiagent.agent.approval.RequestApprovalTools
import aiagent.agent.approval.replyWithApprovalPage
import aiagent.agent.router.ModelRouter
import aiagent.agent.router.modelRouter
import org.slf4j.LoggerFactory

/**
 * Główny agent. Jawne `MODEL_PROVIDER` idzie do jednego klienta.
 * Pusta wartość zostawia Ollamę i woła chmurę tylko dla trudnego zadania.
 *
 * Stabilne API Kooga 1.4.0 to [ai.koog.prompt.executor.llms.MultiLLMPromptExecutor]
 * oraz `OllamaClient`, `OpenAILLMClient` i `AnthropicLLMClient`.
 * Funkcje `simpleOllamaAIExecutor`, `simpleOpenAIExecutor` i `simpleAnthropicExecutor`
 * są tylko w artefakcie beta `prompt-executor-llms-all`, więc etap 1 ich nie używa.
 */
class KoogMainAgent(
    private val router: ModelRouter,
    private val approvals: ApprovalRecorder,
) : MainAgent {
    val providerName: String = router.providerName
    val modelId: String = router.modelId
    val startupNote: String? = router.startupNote

    override suspend fun reply(userTurn: String): String {
        val chosen = router.forTurn(userTurn)
        log.info("Wybrany dostawca: {}", chosen.providerName)
        var requested = false
        val approvalTools = RequestApprovalTools(
            recorder = { title ->
                approvals.recordPending(title)
                requested = true
                log.info("Narzędzie request_approval zapisało oczekujące zatwierdzenie")
            },
            fallbackTitle = userTurn,
        )
        val agent = AIAgent(
            promptExecutor = chosen.executor(),
            llmModel = chosen.model(),
            toolRegistry = ToolRegistry { tools(approvalTools) },
            systemPrompt = SYSTEM_PROMPT,
            id = "main",
        )
        val reply = agent.use { it.run(userTurn) }
        return replyWithApprovalPage(reply, requested)
    }

    companion object {
        private val log = LoggerFactory.getLogger(KoogMainAgent::class.java)

        private const val SYSTEM_PROMPT: String =
            "Jesteś głównym agentem. Odpowiadaj zwięźle w języku użytkownika. " +
                "Masz jedno narzędzie, request_approval. Użyj go, gdy użytkownik prosi o zatwierdzenie " +
                "albo o test zatwierdzenia. Tytuł weź z treści prośby. " +
                "Nie otwierasz przeglądarki i nie pisz, że ją otworzyłeś. " +
                "Gdy narzędzie zwróci adres http://localhost:8080/approvals, " +
                "wklej go w odpowiedzi dokładnie w tej postaci."

        fun fromEnvironment(
            env: (String) -> String? = { name -> System.getenv(name) },
            approvals: ApprovalRecorder,
        ): KoogMainAgent = KoogMainAgent(modelRouter(env), approvals)
    }
}
