package aiagent.agent.filesystem

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import ai.koog.agents.core.tools.reflect.ToolSet
import aiagent.agent.trace.AgentTraces

/** Odczyt bez zgody i zapis, który tylko prosi o zatwierdzenie. */
class FilesystemTools(
    private val files: LocalFilesystem,
    private val onRead: (String) -> Unit = {},
    private val onPendingWrite: () -> Unit = {},
) : ToolSet {
    @Tool("read_file")
    @LLMDescription(
        "Czyta plik tekstowy w dozwolonym katalogu. Nie wymaga zatwierdzenia. " +
            "Ścieżka poza tym katalogiem jest odmową. Nie otwiera przeglądarki.",
    )
    fun readFile(
        @LLMDescription("Ścieżka pliku względem dozwolonego katalogu, na przykład README.md.")
        path: String,
    ): String = AgentTraces.tool("read_file") { when (val outcome = files.read(path)) {
        is FileOutcome.Read -> {
            onRead(outcome.text)
            outcome.text
        }
        is FileOutcome.Refused -> outcome.message
        is FileOutcome.PendingWrite -> outcome.message
    } }

    @Tool("write_file")
    @LLMDescription(
        "Prosi o zapis pliku w dozwolonym katalogu. Nie zapisuje od razu. " +
            "Tworzy jedno oczekujące zatwierdzenie. Plik zmienia się dopiero po zatwierdzeniu. " +
            "Ścieżka poza katalogiem jest odmową.",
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
        is FileOutcome.Refused -> outcome.message
        is FileOutcome.Read -> outcome.text
    } }
}
