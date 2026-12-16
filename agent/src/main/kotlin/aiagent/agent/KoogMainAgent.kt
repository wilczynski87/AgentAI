package aiagent.agent

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.utils.io.use
import aiagent.agent.a2a.AgentExchange
import aiagent.agent.a2a.LoopbackExchange
import aiagent.agent.a2a.agentExchange
import aiagent.agent.a2a.isPeerTask
import aiagent.agent.a2a.peerTask
import aiagent.agent.a2a.peerTaskText
import aiagent.agent.approval.ApprovalRecorder
import aiagent.agent.approval.NoApprovedResults
import aiagent.agent.approval.OperationResults
import aiagent.agent.approval.REPEATED_STEP
import aiagent.agent.approval.RequestApprovalTools
import aiagent.agent.approval.asksToContinue
import aiagent.agent.approval.formatApprovedResults
import aiagent.agent.approval.replyWithApprovalPage
import aiagent.agent.filesystem.FilesystemTools
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.filesystem.replyWithFileText
import aiagent.agent.filesystem.WriteApprovalSink
import aiagent.agent.mcp.FetchTools
import aiagent.agent.mcp.PendingBrowser
import aiagent.agent.mcp.PendingFetches
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.mcp.ShellTools
import aiagent.agent.mcp.isBrowserTask
import aiagent.agent.memory.answersFromLastingFacts
import aiagent.agent.prompt.EnglishPrompt
import aiagent.agent.prompt.ModelEnglishPrompt
import aiagent.agent.prompt.POLISH_ANSWER_INSTRUCTION
import aiagent.agent.prompt.POLISH_REPLY
import aiagent.agent.prompt.ensurePolishReply
import aiagent.agent.router.ModelRouter
import aiagent.agent.router.answerOnFreeModels
import aiagent.agent.router.answerPrompt
import aiagent.agent.router.modelRouter
import aiagent.agent.subagent.CodingAgent
import aiagent.agent.subagent.KoogCodingAgent
import aiagent.agent.subagent.KoogResearchAgent
import aiagent.agent.subagent.KoogSystemAgent
import aiagent.agent.subagent.ResearchAgent
import aiagent.agent.subagent.SubAgentKind
import aiagent.agent.subagent.SystemAgent
import aiagent.agent.subagent.chooseSubAgent
import aiagent.agent.subagent.explicitLookup
import aiagent.agent.trace.AgentTraces
import org.slf4j.LoggerFactory

/**
 * Główny agent. Jawne `MODEL_PROVIDER` idzie do jednego klienta.
 * Pusta wartość pyta jeden darmowy model online, kto ma odpowiedzieć.
 *
 * Stabilne API Kooga 1.4.0 to [ai.koog.prompt.executor.llms.MultiLLMPromptExecutor]
 * oraz `OllamaClient`, `OpenAILLMClient` i `AnthropicLLMClient`.
 * Funkcje `simpleOllamaAIExecutor`, `simpleOpenAIExecutor` i `simpleAnthropicExecutor`
 * są tylko w artefakcie beta `prompt-executor-llms-all`, więc etap 1 ich nie używa.
 */
class KoogMainAgent(
    private val router: ModelRouter,
    private val approvals: ApprovalRecorder,
    private val files: LocalFilesystem,
    private val commands: PendingShellCommands,
    private val fetches: PendingFetches,
    private val results: OperationResults = NoApprovedResults,
    private val coding: CodingAgent,
    private val research: ResearchAgent,
    private val system: SystemAgent,
    private val browser: PendingBrowser = PendingBrowser(null, WriteApprovalSink { "nieużywany" }),
    private val peers: AgentExchange = LoopbackExchange(),
    private val english: EnglishPrompt = EnglishPrompt { it },
) : MainAgent {
    val providerName: String = router.providerName
    val modelId: String = router.modelId
    val startupNote: String? = router.startupNote

    override suspend fun reply(userTurn: String): String {
        val ready = results.unreported()
        if (ready.isNotEmpty()) {
            log.info("Czat oddaje wynik zatwierdzonej operacji")
            val reply = formatApprovedResults(ready)
            results.markReported(ready.map { it.id })
            return reply
        }
        if (isPeerTask(userTurn)) {
            val text = peerTaskText(userTurn)
                ?: return "Odmowa: podaj treść zadania po dwukropku."
            log.info("Główny agent wysyła jedno zadanie do peera")
            return peers.send(peerTask(text)).text
        }
        if (isBrowserTask(userTurn)) {
            log.info("Główny agent przygotowuje przeglądarkę")
            return browser.handle(userTurn)
        }
        val delegated = chooseSubAgent(userTurn)
        if (delegated != null) {
            log.info("Główny agent oddaje jedno zadanie: {}", delegated.name.lowercase())
            return when (delegated) {
                SubAgentKind.CODING -> coding.handle(userTurn)
                SubAgentKind.RESEARCH -> finishResearch(userTurn, research.handle(userTurn))
                SubAgentKind.SYSTEM -> system.handle(userTurn)
            }
        }
        val prepared = router.prepare(userTurn)
        val chosen = prepared.router
        log.info("Wybrany dostawca: {} ({})", chosen.providerName, chosen.modelId)
        var requested = false
        var readText: String? = null
        val approvalTools = RequestApprovalTools(
            recorder = { title ->
                approvals.recordPending(title)
                requested = true
                log.info("Narzędzie request_approval zapisało oczekujące zatwierdzenie")
            },
            fallbackTitle = userTurn,
        )
        val filesystemTools = FilesystemTools(
            files = files,
            onRead = { text -> readText = text },
            onPendingWrite = { requested = true },
            onPendingRead = { requested = true },
        )
        val shellTools = ShellTools(commands) { requested = true }
        val fetchTools = FetchTools(fetches) { requested = true }
        val recall = answersFromLastingFacts(userTurn)
        val promptText = answerPrompt(
            if (prepared.english != null) userTurn else english.prepare(userTurn),
            prepared.english,
        )
        val reply = answerOnFreeModels(router, chosen) { active ->
            val agent = AIAgent(
                promptExecutor = active.executor(),
                llmModel = active.model(),
                toolRegistry = ToolRegistry {
                    if (!recall) {
                        tools(approvalTools)
                        tools(filesystemTools)
                        tools(shellTools)
                        tools(fetchTools)
                    }
                },
                systemPrompt = SYSTEM_PROMPT,
                id = "main",
            )
            val raw = AgentTraces.model { agent.use { it.run(promptText) } }
            ensurePolishReply(router, active, raw)
        }
        return replyWithFileText(replyWithApprovalPage(reply, requested), readText)
    }

    private suspend fun finishResearch(userTurn: String, handled: String): String {
        if (explicitLookup(userTurn) == null || !asksToContinue(userTurn)) return handled
        if (
            handled.startsWith("Odmowa") ||
            handled.startsWith("Nie udało się") ||
            handled == REPEATED_STEP
        ) {
            return handled
        }
        log.info("Pobrana strona wraca do pierwotnego zadania")
        return continueWith(userTurn, handled)
    }

    /**
     * Dokańcza pierwotne zadanie na już pobranej treści.
     * Nie ma narzędzi, więc nie prosi drugi raz o ten sam adres i nigdzie nie publikuje.
     */
    suspend fun continueWith(origin: String, material: String): String {
        val prepared = router.prepare(origin)
        val chosen = prepared.router
        log.info("Główny agent dokańcza zadanie na pobranej treści ({})", chosen.modelId)
        val translated = answerPrompt(
            if (prepared.english != null) origin else english.prepare(origin.trim().take(ORIGIN_LIMIT)),
            prepared.english,
        )
        val task = translated.trim().take(ORIGIN_LIMIT)
        val prompt = "User task:\n$task\n\n" +
            "The page is already fetched. Do not ask for the same URL and do not publish the ad.\n\n" +
            material.trim().take(MATERIAL_LIMIT) + "\n" + POLISH_ANSWER_INSTRUCTION
        return answerOnFreeModels(router, chosen) { active ->
            val agent = AIAgent(
                promptExecutor = active.executor(),
                llmModel = active.model(),
                toolRegistry = ToolRegistry {},
                systemPrompt = CONTINUE_PROMPT,
                id = "continue",
            )
            val raw = AgentTraces.model { agent.use { it.run(prompt) } }
            ensurePolishReply(router, active, raw)
        }
    }

    companion object {
        private val log = LoggerFactory.getLogger(KoogMainAgent::class.java)

        private const val SYSTEM_PROMPT: String =
            "You are the main agent. $POLISH_ANSWER_INSTRUCTION $POLISH_REPLY " +
                "W jednej rozmowie jest jedno zatwierdzenie odczytu. Po nim kolejne odczyty nie pytają. " +
                "Masz read_file i write_file. Pierwszy read_file w rozmowie czeka na to jedno zatwierdzenie. " +
                "Kolejny odczyt, także poza katalogiem, wklejasz od razu. " +
                "write_file nie zapisuje od razu: każdy zapis czeka na własne zatwierdzenie. " +
                "Masz run_command. Komenda bez zapisu, usunięcia i instalacji rusza od razu. " +
                "Każdy zapis, usunięcie i instalacja pytają osobno. " +
                "Polecenie działa w kontenerze, nie na hoście. " +
                "Masz fetch_url. Strona jest pobierana od razu, bez zatwierdzenia. " +
                "Gdy rozmowa ma już zatwierdzony odczyt, otwarcie i kliknięcie w przeglądarce " +
                "nie pytają osobno. " +
                "Gdy narzędzie powie, że krok się powtarza, zatrzymaj się i powiedz to po polsku. " +
                "Nie mów, że zapis już się wykonał, zanim dostaniesz wynik zatwierdzenia. " +
                "Gdy narzędzie zwróci adres http://localhost:8080/approvals, " +
                "wklej go w odpowiedzi dokładnie w tej postaci. " +
                "Gdy narzędzie odmówi pustej ścieżki, powiedz o odmowie i nie wymyślaj treści pliku. " +
                "Dostajesz podsumowanie starszych wypowiedzi i kilka ostatnich, nie całą historię. " +
                "Fakty z podsumowania są prawdziwe. " +
                "Dostajesz też trwałą wiedzę z innych rozmów. Te fakty są prawdziwe."

        private const val CONTINUE_PROMPT: String =
            "$POLISH_ANSWER_INSTRUCTION $POLISH_REPLY " +
                "Masz już treść strony. Dokończ pierwotne zadanie użytkownika, na przykład szkic ogłoszenia. " +
                "Nie pobieraj strony ponownie i nie proś o zatwierdzenie tego samego adresu. " +
                "Nie publikuj ogłoszenia i nie wysyłaj go nigdzie. Oddaj tylko gotowy szkic po polsku."

        private const val ORIGIN_LIMIT: Int = 2000
        private const val MATERIAL_LIMIT: Int = 4000

        fun fromEnvironment(
            env: (String) -> String? = { name -> System.getenv(name) },
            approvals: ApprovalRecorder,
            files: LocalFilesystem,
            commands: PendingShellCommands,
            fetches: PendingFetches,
            browser: PendingBrowser,
            results: OperationResults = NoApprovedResults,
        ): KoogMainAgent {
            val router = modelRouter(env)
            val english = ModelEnglishPrompt(router)
            return KoogMainAgent(
                router = router,
                approvals = approvals,
                files = files,
                commands = commands,
                fetches = fetches,
                results = results,
                coding = KoogCodingAgent(router, files, commands, english),
                research = KoogResearchAgent(router, fetches, english),
                system = KoogSystemAgent(router, commands, english),
                browser = browser,
                peers = agentExchange(env),
                english = english,
            )
        }
    }
}
