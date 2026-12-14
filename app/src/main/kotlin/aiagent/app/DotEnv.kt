package aiagent.app

import java.nio.file.Files
import java.nio.file.Path

/**
 * Czyta lokalny plik `.env`. Zmienna już ustawiona w procesie wygrywa z plikiem,
 * więc Compose może nadpisać adres Ollamy. Wartości nie są logowane.
 */
object DotEnv {
    fun environment(
        path: Path = defaultPath(),
        process: (String) -> String? = { name -> System.getenv(name) },
    ): (String) -> String? {
        val file = load(path)
        return { name ->
            process(name)?.takeIf { it.isNotBlank() } ?: file[name]
        }
    }

    fun load(path: Path): Map<String, String> {
        if (!Files.isRegularFile(path)) {
            return emptyMap()
        }
        val values = linkedMapOf<String, String>()
        Files.readAllLines(path).forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) {
                return@forEach
            }
            val body = if (line.startsWith("export ")) line.removePrefix("export ").trim() else line
            val separator = body.indexOf('=')
            if (separator <= 0) {
                return@forEach
            }
            val key = body.substring(0, separator).trim()
            if (!KEY.matches(key)) {
                return@forEach
            }
            val value = unquote(body.substring(separator + 1).trim())
            if (value.isNotEmpty()) {
                values[key] = value
            }
        }
        return values
    }

    fun defaultPath(): Path {
        val cwd = Path.of("").toAbsolutePath()
        val direct = cwd.resolve(".env")
        if (Files.isRegularFile(direct)) {
            return direct
        }
        val parent = cwd.parent?.resolve(".env")
        if (parent != null && Files.isRegularFile(parent)) {
            return parent
        }
        return direct
    }

    private fun unquote(value: String): String {
        if (value.length >= 2 && value.first() == value.last() && (value.first() == '"' || value.first() == '\'')) {
            return value.substring(1, value.length - 1)
        }
        return value
    }

    private val KEY = Regex("[A-Za-z_][A-Za-z0-9_]*")
}
