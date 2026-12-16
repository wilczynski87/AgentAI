package aiagent.agent.filesystem

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import ai.koog.agents.core.tools.reflect.ToolSet
import aiagent.agent.trace.AgentTraces

/** W rozmowie pierwszy odczyt pyta raz. Kolejne odczyty nie pytają. Każdy zapis pyta osobno. */
class FilesystemTools(
    private val files: LocalFilesystem,
    private val onRead: (String) -> Unit = {},
    private val onPendingWrite: () -> Unit = {},
    private val onPendingRead: () -> Unit = {},
) : ToolSet {
    @Tool("read_file")
    @LLMDescription(
        "Czyta plik tekstowy. W rozmowie pierwszy odczyt czeka na jedno zatwierdzenie. " +
            "Kolejny odczyt tej rozmowy, także poza katalogiem, nie pyta.",
    )
    fun readFile(
        @LLMDescription("Ścieżka pliku, na przykład README.md albo ścieżka poza katalogiem projektu.")
        path: String,
    ): String = AgentTraces.tool("read_file") { when (val outcome = files.read(path)) {
        is FileOutcome.Read -> {
            onRead(outcome.text)
            outcome.text
        }
        is FileOutcome.PendingRead -> {
            onPendingRead()
            outcome.message
        }
        is FileOutcome.Refused -> outcome.message
        is FileOutcome.PendingWrite -> outcome.message
    } }

    @Tool("write_file")
    @LLMDescription(
        "Prosi o zapis pliku. Nie zapisuje od razu. Każdy zapis ma własne zatwierdzenie. " +
            "Plik zmienia się dopiero po zatwierdzeniu.",
    )
    fun writeFile(
        @LLMDescription("Ścieżka pliku względem dozwolonego katalogu.")
        path: String,
        @LLMDescription("Dokładna treść, którą trzeba zapisać po zatwierdzeniu.")
        content: String,
    ): String = AgentTraces.tool("write_file") { when (val outcome = files.stageWrite(path, content)) {
        is FileOutcome.PendingWrite -> {
            onPendingWrite()
            outcome.message
        }
        is FileOutcome.PendingRead -> outcome.message
        is FileOutcome.Refused -> outcome.message
        is FileOutcome.Read -> outcome.text
    } }
}
