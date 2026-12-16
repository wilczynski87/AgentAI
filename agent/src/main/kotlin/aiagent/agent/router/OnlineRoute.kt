package aiagent.agent.router

import aiagent.agent.prompt.POLISH_ANSWER_INSTRUCTION

/**
 * Jedno wywołanie darmowego modelu online. Słowa kluczowe nie biorą w tym udziału.
 * Ollama dostaje zadanie tylko przy `EASY: yes`. Inaczej odpowiada model z listy `:free`.
 */
data class OnlineRoute(
    val easyAndFast: Boolean,
    val freeModelId: String,
    val english: String,
)

val FREE_MODEL_IDS: Set<String> = linkedSetOf(
    "google/gemma-4-31b-it:free",
    "google/gemma-4-26b-a4b-it:free",
    "z-ai/glm-5.3:free",
    "nvidia/nemotron-3-ultra-550b-a55b:free",
    "nvidia/nemotron-3.5-super-vl:free",
    "nvidia/nemotron-3.5-lightning:free",
    "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free",
    "recursive/flint-v1.1:free",
    "scaledown/toolcall:free",
    "scaledown/toolcall-fast:free",
    "liquid/lfm-3-1.7b:free",
)

const val DEFAULT_FREE_ANSWER_MODEL: String = "nvidia/nemotron-3.5-lightning:free"
const val DEFAULT_ROUTER_MODEL: String = "nvidia/nemotron-3.5-lightning:free"

/** Modele, które w praktyce oddają krótką odpowiedź, zanim klient czatu zrezygnuje. */
val PROMPT_FREE_MODEL_IDS: List<String> = listOf(
    "nvidia/nemotron-3.5-lightning:free",
    "liquid/lfm-3-1.7b:free",
    "recursive/flint-v1.1:free",
)

/** Wielki model nie dostaje całej odpowiedzi. Czekanie na niego przekracza czas klienta. */
val SLOW_FREE_MODEL_IDS: Set<String> = setOf(
    "nvidia/nemotron-3-ultra-550b-a55b:free",
)

/** Najpierw szybkie modele. Wielki model nie jest zapasem na całą odpowiedź. */
val FREE_FALLBACK_ORDER: List<String> = PROMPT_FREE_MODEL_IDS + FREE_MODEL_IDS.filter { id ->
    id !in PROMPT_FREE_MODEL_IDS && id !in SLOW_FREE_MODEL_IDS
}

/** Jedno wywołanie odpowiedzi. Po tym czasie milczący model jest pomijany. */
const val FREE_ANSWER_TIMEOUT_MS: Long = 90_000

fun nextFreeModelId(excluded: Set<String>): String? =
    FREE_FALLBACK_ORDER.firstOrNull { it !in excluded && it in FREE_MODEL_IDS && it !in SLOW_FREE_MODEL_IDS }

fun promptAnswerModel(named: String?, fallbackModel: String = DEFAULT_FREE_ANSWER_MODEL): String {
    val fallback = fallbackModel.takeIf { it in FREE_MODEL_IDS && it !in SLOW_FREE_MODEL_IDS }
        ?: DEFAULT_FREE_ANSWER_MODEL
    return named?.takeIf { it in FREE_MODEL_IDS && it !in SLOW_FREE_MODEL_IDS } ?: fallback
}

fun isUpstreamLimit(error: Throwable): Boolean {
    var current: Throwable? = error
    while (current != null) {
        val text = current.message.orEmpty()
        if ("429" in text || "rate-limited" in text) return true
        current = current.cause
    }
    return false
}

/** Limit albo brak odpowiedzi. Taki model jest pomijany, zamiast trzymać klienta czatu. */
fun isSkippableFreeFailure(error: Throwable): Boolean {
    if (isUpstreamLimit(error)) return true
    var current: Throwable? = error
    while (current != null) {
        val name = current.javaClass.name.lowercase()
        val text = current.message.orEmpty().lowercase()
        if ("timeout" in name || "timeout" in text || "timed out" in text) return true
        current = current.cause
    }
    return false
}

fun freeAnswerModel(env: (String) -> String?): String {
    val requested = env("OPENROUTER_MODEL")?.trim()?.lowercase()
    return if (requested != null && requested in FREE_MODEL_IDS) requested else DEFAULT_FREE_ANSWER_MODEL
}

fun routerPrompt(fallbackModel: String): String {
    val models = FREE_MODEL_IDS.joinToString("\n") { id -> "- $id" }
    return "You route one user message. Reply in exactly this shape and nothing else:\n" +
        "EASY: yes or no\n" +
        "MODEL: one id\n" +
        "ENGLISH: the corrected English text\n" +
        "EASY is yes only when a small local model can answer quickly: a short greeting, " +
        "a simple fact, or a one-step question. No files, no tools, no commands, no browsing, " +
        "and no multi-step work. Otherwise EASY is no.\n" +
        "When EASY is yes, MODEL is ollama.\n" +
        "When EASY is no, MODEL is one of these free models, and prefer a small fast one " +
        "(${PROMPT_FREE_MODEL_IDS.joinToString(", ")}):\n" +
        models + "\n" +
        "Do not name nvidia/nemotron-3-ultra-550b-a55b:free.\n" +
        "If you are unsure, EASY is no and MODEL is $fallbackModel.\n" +
        "Never name a paid model. Ids without the :free suffix are forbidden.\n" +
        "ENGLISH corrects the spelling and translates the user message to English. " +
        "Keep URLs, file paths, shell commands, and code unchanged.\n" +
        "Do not answer the user."
}

fun parseOnlineRoute(
    raw: String,
    source: String,
    fallbackModel: String = DEFAULT_FREE_ANSWER_MODEL,
): OnlineRoute {
    val fallback = fallbackModel.takeIf { it in FREE_MODEL_IDS } ?: DEFAULT_FREE_ANSWER_MODEL
    val text = unwrapRouteText(raw)
    val easyWord = EASY_LINE.findAll(text).lastOrNull()?.groupValues?.get(1)?.lowercase()
    val named = MODEL_LINE.findAll(text).lastOrNull()?.groupValues?.get(1)?.normalizeModelId()
    val english = englishFrom(text, source)
    return OnlineRoute(
        easyAndFast = easyWord in EASY_YES,
        freeModelId = promptAnswerModel(named, fallback),
        english = english,
    )
}

private val EASY_YES = setOf("yes", "tak", "true")

private val EASY_LINE = Regex("(?im)^\\s*EASY\\s*:\\s*(yes|no|tak|nie|true|false)\\b")

private val MODEL_LINE = Regex("(?im)^\\s*MODEL\\s*:\\s*([^\\s]+)")

private val ENGLISH_MARK = Regex("(?im)^\\s*ENGLISH\\s*:\\s*")

private val THINK_BLOCK = Regex("(?is)<think>.*?</think>")

private val FENCE = Regex("(?s)^```[a-zA-Z0-9]*\\s*(.*)\\s*```\\s*$")

private fun unwrapRouteText(raw: String): String {
    val withoutThink = raw.replace(THINK_BLOCK, "").trim()
    return FENCE.find(withoutThink)?.groupValues?.get(1)?.trim() ?: withoutThink
}

/** Ostatnia linia użytkownika. Otoczka pamięci nie jest zadaniem do oceny. */
fun latestUserText(userTurn: String): String {
    val line = userTurn.lineSequence().lastOrNull { it.startsWith("user:") } ?: return userTurn.trim()
    return line.removePrefix("user:").trim().ifEmpty { userTurn.trim() }
}

/** Wstawia angielski tekst ostatniej wypowiedzi i zostawia resztę rozmowy. */
fun promptWithEnglish(fullTurn: String, english: String): String {
    val clean = english.trim()
    if (clean.isEmpty()) return fullTurn
    val lines = fullTurn.lines()
    val index = lines.indexOfLast { it.startsWith("user:") }
    if (index < 0) return clean
    val updated = lines.toMutableList()
    updated[index] = "user: $clean"
    return updated.joinToString("\n")
}

/**
 * Prompt odpowiedzi. Tłumaczenie zostaje po angielsku, a ostatnia linia wymaga polskiej odpowiedzi.
 * Samo zdanie w systemowym promptcie model potrafi zignorować.
 */
fun answerPrompt(fullTurn: String, english: String?): String {
    val body = if (english != null) promptWithEnglish(fullTurn, english) else fullTurn
    if (body.lineSequence().any { it.trim() == POLISH_ANSWER_INSTRUCTION }) return body
    return body.trimEnd() + "\n" + POLISH_ANSWER_INSTRUCTION
}

private fun englishFrom(text: String, source: String): String {
    val mark = ENGLISH_MARK.findAll(text).lastOrNull() ?: return source.trim()
    val body = text.substring(mark.range.last + 1)
    val cleaned = body.lineSequence()
        .filterNot { line -> line.trim().matches(HEADER_LINE) }
        .joinToString("\n")
        .trim()
    return cleaned.ifBlank { source.trim() }
}

private val HEADER_LINE = Regex("(?i)(?:EASY|MODEL)\\s*:.*")

private fun String.normalizeModelId(): String =
    trim().trim('"', '\'', '`', ',', '.', ';').lowercase()
