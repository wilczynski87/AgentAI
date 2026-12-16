package aiagent.app

import aiagent.agent.router.DEFAULT_FREE_ANSWER_MODEL
import aiagent.agent.router.DEFAULT_OLLAMA_MODEL
import aiagent.agent.router.DEFAULT_ROUTER_MODEL
import aiagent.agent.router.SLOW_FREE_MODEL_IDS
import aiagent.agent.router.FREE_MODEL_IDS
import aiagent.agent.router.isUpstreamLimit
import aiagent.agent.router.answerOnFreeModels
import aiagent.agent.router.isSkippableFreeFailure
import aiagent.agent.router.nextFreeModelId
import aiagent.agent.router.modelRouter
import aiagent.agent.router.parseOnlineRoute
import aiagent.agent.prompt.POLISH_ANSWER_INSTRUCTION
import aiagent.agent.prompt.replyNeedsPolishRewrite
import aiagent.agent.router.answerPrompt
import aiagent.agent.router.promptWithEnglish
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OnlineRouteTest {
    @Test
    fun freeCatalogRejectsPaidIds() {
        assertTrue(FREE_MODEL_IDS.all { it.endsWith(":free") })
        assertTrue(DEFAULT_FREE_ANSWER_MODEL in FREE_MODEL_IDS)
        assertTrue(DEFAULT_ROUTER_MODEL in FREE_MODEL_IDS)
        listOf("openai/gpt-4o-mini", "openai/gpt-4o", "anthropic/claude-haiku-4-5", "gpt-4o-mini").forEach { paid ->
            assertFalse(paid in FREE_MODEL_IDS)
        }
    }

    @Test
    fun easyJudgmentSendsLocalEvenWhenTheTextLooksHard() {
        val route = parseOnlineRoute(
            """
            EASY: yes
            MODEL: openai/gpt-4o-mini
            ENGLISH: Implement the whole memory module.
            """.trimIndent(),
            "Zaimplementuj cały moduł pamięci i zmień kilka plików.",
        )
        assertTrue(route.easyAndFast)
        assertEquals("Implement the whole memory module.", route.english)
        val prepared = runBlocking {
            router(route.easyAndFast, route.freeModelId, route.english)
                .prepare("Zaimplementuj cały moduł pamięci i zmień kilka plików.")
        }
        assertEquals("ollama", prepared.router.providerName)
        assertEquals(DEFAULT_OLLAMA_MODEL, prepared.router.modelId)
    }

    @Test
    fun aShortGreetingGoesOnlineWhenTheModelSaysItIsNotEasy() {
        val prepared = runBlocking {
            router(
                easy = false,
                model = "z-ai/glm-5.3:free",
                english = "Hello, how are you?",
            ).prepare("Cześć, co u Ciebie?")
        }
        assertEquals("openrouter", prepared.router.providerName)
        assertEquals("z-ai/glm-5.3:free", prepared.router.modelId)
        assertEquals("Hello, how are you?", prepared.english)
    }

    @Test
    fun paidNameFallsBackToAFreeModel() {
        val route = parseOnlineRoute(
            "EASY: no\nMODEL: openai/gpt-4o\nENGLISH: Check the system.",
            "Sprawdź stan systemu.",
            fallbackModel = "openai/gpt-4o-mini",
        )
        assertFalse(route.easyAndFast)
        assertEquals(DEFAULT_FREE_ANSWER_MODEL, route.freeModelId)
        assertEquals("Check the system.", route.english)
    }

    @Test
    fun namedFreeModelWinsOverTheFallback() {
        val seen = mutableListOf<String>()
        val router = modelRouter(openRouterEnv("OPENROUTER_MODEL" to "z-ai/glm-5.3:free")) { text ->
            seen += text
            """
            EASY: no
            MODEL: nvidia/nemotron-3-ultra-550b-a55b:free
            ENGLISH: Read the notes and keep https://example.com plus echo ok.
            """.trimIndent()
        }
        val prepared = runBlocking { router.prepare("Odczytaj plik notatek.") }
        assertEquals(listOf("Odczytaj plik notatek."), seen)
        assertEquals("z-ai/glm-5.3:free", prepared.router.modelId)
        assertFalse(prepared.router.modelId in SLOW_FREE_MODEL_IDS)
        assertTrue(requireNotNull(prepared.english).contains("https://example.com"))
        assertTrue(prepared.english!!.contains("echo ok"))
    }

    @Test
    fun invalidNameUsesAFreeOpenRouterModelFromTheEnvironment() {
        val prepared = runBlocking {
            modelRouter(
                openRouterEnv("OPENROUTER_MODEL" to "z-ai/glm-5.3:free", "OPENAI_API_KEY" to "test-openai"),
            ) {
                "EASY: no\nMODEL: anthropic/claude-haiku-4-5\nENGLISH: Hi."
            }.prepare("Cześć")
        }
        assertEquals("openrouter", prepared.router.providerName)
        assertEquals("z-ai/glm-5.3:free", prepared.router.modelId)
    }

    @Test
    fun oneCallClassifiesAndTranslates() {
        var calls = 0
        val router = modelRouter(openRouterEnv()) { text ->
            calls += 1
            assertEquals("napisz ogloszenie o koparke", text)
            """
            ```
            EASY: no
            MODEL: "google/gemma-4-31b-it:free"
            ENGLISH: Write an advertisement about an excavator.
            ```
            """.trimIndent()
        }
        val first = runBlocking { router.prepare("napisz ogloszenie o koparke") }
        val second = runBlocking { router.prepare("napisz ogloszenie o koparke") }
        assertEquals(2, calls)
        assertEquals("google/gemma-4-31b-it:free", first.router.modelId)
        assertEquals("Write an advertisement about an excavator.", first.english)
        assertEquals(first.router.modelId, second.router.modelId)
    }

    @Test
    fun aFailedRouterCallStaysOnAFreeModel() {
        val prepared = runBlocking {
            modelRouter(openRouterEnv()) { error("down") }.prepare("Cześć, co u Ciebie?")
        }
        assertEquals("openrouter", prepared.router.providerName)
        assertEquals(DEFAULT_FREE_ANSWER_MODEL, prepared.router.modelId)
        assertEquals("Cześć, co u Ciebie?", prepared.english)
    }

    @Test
    fun missingOpenRouterKeyStaysOnOllamaForEveryTask() {
        var calls = 0
        val router = modelRouter({ name -> if (name == "OPENAI_API_KEY") "test-openai" else null }) {
            calls += 1
            "EASY: no\nMODEL: google/gemma-4-31b-it:free\nENGLISH: Implement it."
        }
        val prepared = runBlocking { router.prepare("Zaimplementuj cały moduł pamięci.") }
        assertEquals(0, calls)
        assertEquals("ollama", prepared.router.providerName)
        assertEquals(DEFAULT_OLLAMA_MODEL, prepared.router.modelId)
        assertNull(prepared.english)
        val note = requireNotNull(router.startupNote)
        assertTrue(note.contains("OPENROUTER_API_KEY"))
        assertFalse(note.contains("test-openai"))
    }

    @Test
    fun explicitProviderIgnoresTheOnlineRouter() {
        var calls = 0
        val local = modelRouter({ name ->
            when (name) {
                "MODEL_PROVIDER" -> "ollama"
                "OPENROUTER_API_KEY" -> "test-openrouter"
                else -> null
            }
        }) {
            calls += 1
            "EASY: no\nMODEL: google/gemma-4-31b-it:free\nENGLISH: Hello."
        }
        val cloud = modelRouter({ name ->
            when (name) {
                "MODEL_PROVIDER" -> "openai"
                "OPENAI_API_KEY" -> "test-openai"
                "OPENROUTER_API_KEY" -> "test-openrouter"
                else -> null
            }
        }) {
            calls += 1
            "EASY: yes\nMODEL: ollama\nENGLISH: Hello."
        }
        val hard = runBlocking { local.prepare("Zaimplementuj cały moduł pamięci.") }
        val greeting = runBlocking { cloud.prepare("Powiedz cześć jednym zdaniem.") }
        assertEquals(0, calls)
        assertEquals("ollama", hard.router.providerName)
        assertNull(hard.english)
        assertEquals("openai", greeting.router.providerName)
        assertEquals("gpt-4o-mini", greeting.router.modelId)
    }

    @Test
    fun startupNoteNamesTheFreeRouterAndHidesTheKey() {
        val router = modelRouter(openRouterEnv()) {
            "EASY: yes\nMODEL: ollama\nENGLISH: Hello."
        }
        assertEquals("openrouter", router.providerName)
        assertEquals(DEFAULT_ROUTER_MODEL, router.modelId)
        val note = requireNotNull(router.startupNote)
        assertTrue(note.contains(DEFAULT_ROUTER_MODEL))
        assertTrue(note.contains("Ollama"))
        assertFalse(note.contains("test-openrouter"))
        assertFalse(note.contains("gpt-4"))
    }

    @Test
    fun aLimitedOrSilentFreeModelYieldsToAPromptOne() {
        assertEquals(
            "nvidia/nemotron-3.5-lightning:free",
            nextFreeModelId(setOf("google/gemma-4-31b-it:free")),
        )
        val first = requireNotNull(nextFreeModelId(emptySet()))
        assertTrue(first.endsWith(":free"))
        assertFalse(first in SLOW_FREE_MODEL_IDS)
        assertTrue(isUpstreamLimit(IllegalStateException("Status code: 429")))
        assertTrue(isSkippableFreeFailure(java.net.SocketTimeoutException("Read timed out")))
        assertTrue(isSkippableFreeFailure(IllegalStateException("Status code: 429")))
        assertFalse(isSkippableFreeFailure(IllegalStateException("connection refused")))
        assertFalse("meta/muse-ember-1.1:free" in FREE_MODEL_IDS)
        val route = parseOnlineRoute(
            "EASY: no\nMODEL: nvidia/nemotron-3-ultra-550b-a55b:free\nENGLISH: Plan the library.",
            "Przygotuj plan biblioteki.",
        )
        assertEquals(DEFAULT_FREE_ANSWER_MODEL, route.freeModelId)
        assertFalse(route.freeModelId in SLOW_FREE_MODEL_IDS)
    }

    @Test
    fun aSilentFreeCallMovesToTheNextPromptModel() {
        val seen = mutableListOf<String>()
        val fastId = "liquid/lfm-3-1.7b:free"
        val owner = object : aiagent.agent.router.ModelRouter {
            override val providerName: String = "openrouter"
            override val modelId: String = DEFAULT_ROUTER_MODEL
            override val startupNote: String? = null
            override fun anotherFree(excluded: Set<String>): aiagent.agent.router.ModelRouter? =
                if (fastId in excluded) null else stubRouter(fastId)
            override fun executor(): ai.koog.prompt.executor.model.PromptExecutor = error("nie")
            override fun model(): ai.koog.prompt.llm.LLModel = error("nie")
        }
        val result = runBlocking {
            answerOnFreeModels(owner, stubRouter("google/gemma-4-31b-it:free")) { active ->
                seen += active.modelId
                if (active.modelId.startsWith("google/")) {
                    throw java.net.SocketTimeoutException("timed out")
                }
                "Plan biblioteki po polsku."
            }
        }
        assertEquals(listOf("google/gemma-4-31b-it:free", fastId), seen)
        assertEquals("Plan biblioteki po polsku.", result)
        assertTrue(seen.none { it in SLOW_FREE_MODEL_IDS })
    }

    @Test
    fun memoryWrapperIsNotWhatTheRouterJudges() {
        val seen = mutableListOf<String>()
        val turn = """
            To jest kontynuacja rozmowy. Masz krótkie podsumowanie starszych wypowiedzi i historię projektu.

            Ostatnie wypowiedzi:
            user: Cześć, co u Ciebie?
        """.trimIndent()
        val router = modelRouter(openRouterEnv()) { text ->
            seen += text
            "EASY: yes\nMODEL: ollama\nENGLISH: Hi, how are you?"
        }
        val prepared = runBlocking { router.prepare(turn) }
        assertEquals(listOf("Cześć, co u Ciebie?"), seen)
        assertEquals("ollama", prepared.router.providerName)
        assertEquals(DEFAULT_OLLAMA_MODEL, prepared.router.modelId)
        val prompt = promptWithEnglish(turn, requireNotNull(prepared.english))
        assertTrue(prompt.contains("kontynuacja rozmowy"))
        assertTrue(prompt.contains("user: Hi, how are you?"))
        assertFalse(prompt.contains("Cześć"))
        val asked = answerPrompt(turn, prepared.english)
        assertTrue(asked.endsWith(POLISH_ANSWER_INSTRUCTION))
        assertTrue(asked.contains("user: Hi, how are you?"))
        assertFalse(asked.contains("Cześć"))
    }

    @Test
    fun theStoredEnglishLibraryReplyNeedsAPolishRewrite() {
        val stored = "I'll prepare a comprehensive, multi-step development plan for a public library " +
            "covering departments, staffing, a 5-year budget, and risk management. " +
            "Let me write this extensively."
        assertTrue(replyNeedsPolishRewrite(stored))
        assertFalse(
            replyNeedsPolishRewrite(
                "Opracowanie biblioteki publicznej: działy, personel, budżet na pięć lat i ryzyko.",
            ),
        )
        assertFalse(replyNeedsPolishRewrite("Tak, u mnie dobrze."))
    }

    @Test
    fun theLastDecisionWinsOverEarlierReasoning() {
        val route = parseOnlineRoute(
            """
            EASY: no
            MODEL: openai/gpt-4o
            The greeting is simple.
            EASY: yes
            MODEL: ollama
            ENGLISH: Hi, how are you?
            """.trimIndent(),
            "Cześć, co u Ciebie?",
        )
        assertTrue(route.easyAndFast)
        assertEquals("Hi, how are you?", route.english)
    }

    @Test
    fun parserKeepsAMultilineTranslationAndDropsThinking() {
        val route = parseOnlineRoute(
            """
            <think>The task mentions files, so it is not easy.</think>
            EASY: tak
            MODEL: Google/Gemma-4-31B-it:free.
            ENGLISH: Keep the command echo ok
            and the page https://example.com/oferta.
            """.trimIndent(),
            "zostaw echo ok i https://example.com/oferta",
        )
        assertTrue(route.easyAndFast)
        assertEquals("google/gemma-4-31b-it:free", route.freeModelId)
        assertEquals(
            "Keep the command echo ok\nand the page https://example.com/oferta.",
            route.english,
        )
    }

    private fun stubRouter(id: String) = object : aiagent.agent.router.ModelRouter {
        override val providerName: String = "openrouter"
        override val modelId: String = id
        override val startupNote: String? = null
        override fun executor(): ai.koog.prompt.executor.model.PromptExecutor = error("nie")
        override fun model(): ai.koog.prompt.llm.LLModel = error("nie")
    }

    private fun router(easy: Boolean, model: String, english: String) = modelRouter(openRouterEnv()) {
        val answer = if (easy) "yes" else "no"
        "EASY: $answer\nMODEL: $model\nENGLISH: $english"
    }

    private fun openRouterEnv(vararg extra: Pair<String, String>): (String) -> String? = { name ->
        when (name) {
            "OPENROUTER_API_KEY" -> "test-openrouter"
            else -> extra.firstOrNull { it.first == name }?.second
        }
    }
}
