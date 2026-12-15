package aiagent.agent.filesystem

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import ai.koog.agents.core.tools.reflect.ToolSet
import aiagent.agent.trace.AgentTraces

/** Odczyt w katalogu bez zgody. Zapis oraz odczyt poza katalogiem tylko proszą o zatwierdzenie. */
class FilesystemTools(
    private val files: LocalFilesystem,
    private val onRead: (String) -> Unit = {},
    private val onPendingWrite: () -> Unit = {},
    private val onPendingRead: () -> Unit = {},
) : ToolSet {
    @Tool("read_file")
    @LLMDescription(
        "Czyta plik tekstowy w katalogu projektu od razu, bez zatwierdzenia. " +
            "Ścieżka poza katalogiem nie jest odmową: tworzy jedno oczekujące zatwierdzenie " +
            "i nie czyta pliku wcześniej. Nie otwiera przeglądarki.",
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
        "Prosi o zapis pliku. Nie zapisuje od razu. " +
            "W katalogu projektu i poza nim tworzy jedno oczekujące zatwierdzenie. " +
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
