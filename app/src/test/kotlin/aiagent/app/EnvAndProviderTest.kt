package aiagent.app

import aiagent.agent.router.DEFAULT_ANTHROPIC_MODEL
import aiagent.agent.router.DEFAULT_OLLAMA_MODEL
import aiagent.agent.router.DEFAULT_OPENAI_MODEL
import aiagent.agent.router.DEFAULT_OPENROUTER_MODEL
import aiagent.agent.router.ModelProviderKind
import aiagent.agent.router.modelRouter
import aiagent.agent.router.selectModel
import aiagent.agent.router.selectModelForTurn
import aiagent.agent.router.taskNeedsCloudModel
import java.nio.file.Files
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EnvAndProviderTest {
    @Test
    fun defaultProviderIsOllama() {
        val selection = selectModel { null }
        assertEquals(ModelProviderKind.OLLAMA, selection.provider)
        assertEquals(DEFAULT_OLLAMA_MODEL, selection.modelId)
        assertNull(selection.apiKey)
        assertNull(selection.startupNote)
    }

    @Test
    fun openAiUsesKeyAndModel() {
        val selection = selectModel { name ->
            when (name) {
                "MODEL_PROVIDER" -> "openai"
                "OPENAI_API_KEY" -> "test-openai"
                "OPENAI_MODEL" -> "gpt-4.1-mini"
                else -> null
            }
        }
        assertEquals(ModelProviderKind.OPENAI, selection.provider)
        assertEquals("gpt-4.1-mini", selection.modelId)
        assertEquals("test-openai", selection.apiKey)
    }

    @Test
    fun openAiWithoutKeyStaysOnOllama() {
        val selection = selectModel { name ->
            if (name == "MODEL_PROVIDER") "openai" else null
        }
        assertEquals(ModelProviderKind.OLLAMA, selection.provider)
        assertEquals(DEFAULT_OLLAMA_MODEL, selection.modelId)
        assertNull(selection.apiKey)
        assertEquals(ModelProviderKind.OPENAI, selection.missingKeyFor)
    }

    @Test
    fun anthropicUsesKeyAndDefaultModel() {
        val selection = selectModel { name ->
            when (name) {
                "MODEL_PROVIDER" -> "Anthropic"
                "ANTHROPIC_API_KEY" -> "test-anthropic"
                else -> null
            }
        }
        assertEquals(ModelProviderKind.ANTHROPIC, selection.provider)
        assertEquals(DEFAULT_ANTHROPIC_MODEL, selection.modelId)
        assertEquals("test-anthropic", selection.apiKey)
    }

    @Test
    fun anthropicWithoutKeyStaysOnOllama() {
        val selection = selectModel { name ->
            if (name == "MODEL_PROVIDER") "anthropic" else null
        }
        assertEquals(ModelProviderKind.OLLAMA, selection.provider)
        assertEquals(ModelProviderKind.ANTHROPIC, selection.missingKeyFor)
    }

    @Test
    fun unknownProviderStaysOnOllama() {
        val selection = selectModel { name ->
            if (name == "MODEL_PROVIDER") "azure" else null
        }
        assertEquals(ModelProviderKind.OLLAMA, selection.provider)
        assertNull(selection.missingKeyFor)
    }

    @Test
    fun blankOpenAiModelUsesCatalogDefault() {
        val selection = selectModel { name ->
            when (name) {
                "MODEL_PROVIDER" -> "openai"
                "OPENAI_API_KEY" -> "test-openai"
                "OPENAI_MODEL" -> "  "
                else -> null
            }
        }
        assertEquals(DEFAULT_OPENAI_MODEL, selection.modelId)
    }

    @Test
    fun dotenvSkipsCommentsAndEmptyValues() {
        val dir = Files.createTempDirectory("dotenv")
        val file = dir.resolve(".env")
        Files.writeString(
            file,
            """
            # komentarz
            MODEL_PROVIDER=ollama
            OPENAI_API_KEY=
            OPENAI_MODEL="gpt-4o-mini"
            export ANTHROPIC_MODEL='claude-haiku-4-5'
            not a line
            """.trimIndent(),
        )
        val loaded = DotEnv.load(file)
        assertEquals("ollama", loaded["MODEL_PROVIDER"])
        assertFalse(loaded.containsKey("OPENAI_API_KEY"))
        assertEquals("gpt-4o-mini", loaded["OPENAI_MODEL"])
        assertEquals("claude-haiku-4-5", loaded["ANTHROPIC_MODEL"])
    }

    @Test
    fun processEnvironmentWinsOverFile() {
        val dir = Files.createTempDirectory("dotenv-merge")
        val file = dir.resolve(".env")
        Files.writeString(file, "PORT=9\nOPENAI_API_KEY=from-file\n")
        val env = DotEnv.environment(path = file, process = { name -> if (name == "PORT") "8080" else null })
        assertEquals("8080", env("PORT"))
        assertEquals("from-file", env("OPENAI_API_KEY"))
    }

    @Test
    fun shortChatAndSimpleQuestionsStayOnOllama() {
        val env: (String) -> String? = { name ->
            if (name == "OPENAI_API_KEY") "test-openai" else null
        }
        listOf(
            "Cześć, co u Ciebie?",
            "Jaka jest stolica Francji?",
            "Napisz funkcję, która dodaje dwie liczby.",
            "Lubię długie spacery po Warszawie. ".repeat(40),
        ).forEach { turn ->
            assertFalse(taskNeedsCloudModel(turn))
            val selection = selectModelForTurn(env, turn)
            assertEquals(ModelProviderKind.OLLAMA, selection.provider)
            assertNull(selection.apiKey)
        }
    }

    @Test
    fun hardCodingTaskUsesOpenAiWhenItsKeyExists() {
        val env: (String) -> String? = { name ->
            when (name) {
                "OPENAI_API_KEY" -> "test-openai"
                "ANTHROPIC_API_KEY" -> "test-anthropic"
                "OPENAI_MODEL" -> "gpt-4.1-mini"
                else -> null
            }
        }
        val turns = listOf(
            "Popraw błąd w ChatRoutes.kt i ModelSelection.kt.",
            "Zmień kilka plików w module czatu.",
            "Zaimplementuj cały moduł pamięci.",
            "Zaimplementuj walidację.\n```kotlin\nfun valid(x: String) = x.isNotBlank()\n```\n" +
                "Dopisz testy jednostkowe i obsługę błędów. ".repeat(30),
            "Zrób to po kolei, najpierw sprawdź, potem podsumuj.",
            "Użyj narzędzi MCP.",
            "Odczytaj plik notatek.",
            "Co robią ChatRoutes.kt i ModelSelection.kt?",
            "Sprawdź stan systemu.",
            "Pokaż oczekujące zatwierdzenia.",
            "Zbadaj temat i podaj źródła.",
            "Opisz szczegółowo, jak działa pamięć.",
        )
        turns.forEach { turn ->
            assertTrue(taskNeedsCloudModel(turn))
            val selection = selectModelForTurn(env, turn)
            assertEquals(ModelProviderKind.OPENAI, selection.provider)
            assertEquals("gpt-4.1-mini", selection.modelId)
            assertEquals("test-openai", selection.apiKey)
        }
    }

    @Test
    fun hardTaskPrefersOpenRouterWhenItsKeyExists() {
        val selection = selectModelForTurn(
            { name ->
                when (name) {
                    "OPENROUTER_API_KEY" -> "test-openrouter"
                    "OPENAI_API_KEY" -> "test-openai"
                    "ANTHROPIC_API_KEY" -> "test-anthropic"
                    "OPENROUTER_MODEL" -> "custom/model"
                    else -> null
                }
            },
            "Sprawdź stan systemu.",
        )
        assertEquals(ModelProviderKind.OPENROUTER, selection.provider)
        assertEquals("custom/model", selection.modelId)
        assertEquals("test-openrouter", selection.apiKey)
    }

    @Test
    fun explicitOpenRouterUsesKeyAndDefaultModel() {
        val selection = selectModel { name ->
            when (name) {
                "MODEL_PROVIDER" -> "openrouter"
                "OPENROUTER_API_KEY" -> "test-openrouter"
                "OPENROUTER_MODEL" -> "  "
                else -> null
            }
        }
        assertEquals(ModelProviderKind.OPENROUTER, selection.provider)
        assertEquals(DEFAULT_OPENROUTER_MODEL, selection.modelId)
        assertEquals("test-openrouter", selection.apiKey)
        assertNull(selection.startupNote)
    }

    @Test
    fun openRouterWithoutKeyStaysOnOllama() {
        val selection = selectModel { name ->
            if (name == "MODEL_PROVIDER") "OpenRouter" else null
        }
        assertEquals(ModelProviderKind.OLLAMA, selection.provider)
        assertEquals(ModelProviderKind.OPENROUTER, selection.missingKeyFor)
        assertTrue(requireNotNull(selection.startupNote).contains("OPENROUTER_API_KEY"))
        assertNull(selection.apiKey)
    }

    @Test
    fun hardTaskUsesAnthropicWhenOpenAiKeyIsMissing() {
        val selection = selectModelForTurn(
            { name -> if (name == "ANTHROPIC_API_KEY") "test-anthropic" else null },
            "Zaimplementuj cały moduł pamięci.",
        )
        assertEquals(ModelProviderKind.ANTHROPIC, selection.provider)
        assertEquals(DEFAULT_ANTHROPIC_MODEL, selection.modelId)
        assertEquals("test-anthropic", selection.apiKey)
    }

    @Test
    fun hardTaskStaysOnOllamaWithoutCloudKey() {
        val selection = selectModelForTurn({ null }, "Zaimplementuj cały moduł pamięci.")
        assertEquals(ModelProviderKind.OLLAMA, selection.provider)
        assertEquals(DEFAULT_OLLAMA_MODEL, selection.modelId)
        assertNull(selection.apiKey)
    }

    @Test
    fun explicitProviderOverridesTheDifficultyRule() {
        val hard = "Popraw błąd w ChatRoutes.kt i ModelSelection.kt."
        val forcedLocal = selectModelForTurn(
            { name ->
                when (name) {
                    "MODEL_PROVIDER" -> "ollama"
                    "OPENAI_API_KEY" -> "test-openai"
                    else -> null
                }
            },
            hard,
        )
        assertEquals(ModelProviderKind.OLLAMA, forcedLocal.provider)
        assertNull(forcedLocal.apiKey)

        val forcedCloud = selectModelForTurn(
            { name ->
                when (name) {
                    "MODEL_PROVIDER" -> "anthropic"
                    "ANTHROPIC_API_KEY" -> "test-anthropic"
                    "OPENAI_API_KEY" -> "test-openai"
                    else -> null
                }
            },
            "Powiedz cześć jednym zdaniem.",
        )
        assertEquals(ModelProviderKind.ANTHROPIC, forcedCloud.provider)
        assertEquals("test-anthropic", forcedCloud.apiKey)
    }

    @Test
    fun unknownProviderDoesNotEnableTheDifficultyRule() {
        val selection = selectModelForTurn(
            { name ->
                when (name) {
                    "MODEL_PROVIDER" -> "azure"
                    "OPENAI_API_KEY" -> "test-openai"
                    else -> null
                }
            },
            "Zaimplementuj cały moduł pamięci.",
        )
        assertEquals(ModelProviderKind.OLLAMA, selection.provider)
        assertNull(selection.apiKey)
    }

    @Test
    fun routerKeepsOllamaForChatAndNamesCloudWithoutTheKey() {
        val router = modelRouter { name ->
            if (name == "OPENAI_API_KEY") "test-openai" else null
        }
        assertEquals("ollama", router.providerName)
        assertEquals(DEFAULT_OLLAMA_MODEL, router.modelId)
        val note = requireNotNull(router.startupNote)
        assertTrue(note.contains("openai"))
        assertFalse(note.contains("test-openai"))
        assertEquals("ollama", router.forTurn("Cześć").providerName)
        assertEquals("openai", router.forTurn("Zmień kilka plików w agencie.").providerName)
    }

    @Test
    fun exampleFileKeepsSecretPlaceholdersEmpty() {
        val example = Files.readString(examplePath())
        assertTrue(example.contains("OPENROUTER_API_KEY="))
        assertTrue(example.contains("OPENROUTER_MODEL="))
        assertTrue(example.contains("OPENAI_API_KEY="))
        assertTrue(example.contains("ANTHROPIC_API_KEY="))
        assertFalse(example.contains("sk-"))
        example.lineSequence().forEach { line ->
            val body = line.trim()
            if (body.startsWith("OPENROUTER_API_KEY=") ||
                body.startsWith("OPENAI_API_KEY=") ||
                body.startsWith("ANTHROPIC_API_KEY=")
            ) {
                assertTrue(body.substringAfter("=").isBlank())
            }
        }
    }

    private fun examplePath() = listOf(
        java.nio.file.Path.of(".env.example"),
        java.nio.file.Path.of("../.env.example"),
    ).first { Files.isRegularFile(it) }
}
