package aiagent.agent.mcp

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import ai.koog.agents.core.tools.reflect.ToolSet
import aiagent.agent.trace.AgentTraces

/** Jedno polecenie, jedno oczekujące zatwierdzenie. Samo narzędzie niczego nie uruchamia. */
class ShellTools(
    private val commands: PendingShellCommands,
    private val onPending: () -> Unit = {},
) : ToolSet {
    @Tool("run_command")
    @LLMDescription(
        "Prosi o polecenie powłoki. W jednym żądaniu pierwsza komenda bez zmiany komputera " +
            "tworzy jedno zatwierdzenie. Kolejnych takich komend nie pytaj drugi raz. " +
            "Zapis, usunięcie i instalacja zawsze pytają osobno. " +
            "Gdy narzędzie powie, że krok się powtarza, zatrzymaj się. " +
            "Polecenie rusza w kontenerze, nie na hoście.",
    )
    suspend fun runCommand(
        @LLMDescription("Jedna linia powłoki, na przykład echo ok.")
        command: String,
    ): String = AgentTraces.toolCall("run_command") {
        val message = commands.resolve(command)
        if (message.contains("Czeka na zatwierdzenie")) onPending()
        message
    }
}
