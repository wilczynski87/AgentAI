package aiagent.app

import aiagent.agent.router.DEFAULT_FREE_ANSWER_MODEL
import aiagent.agent.router.DEFAULT_OLLAMA_MODEL
import aiagent.agent.router.DEFAULT_ROUTER_MODEL
import aiagent.agent.router.FREE_MODEL_IDS
import aiagent.agent.router.modelRouter
import aiagent.agent.router.parseOnlineRoute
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
        assertEquals("nvidia/nemotron-3-ultra-550b-a55b:free", prepared.router.modelId)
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
