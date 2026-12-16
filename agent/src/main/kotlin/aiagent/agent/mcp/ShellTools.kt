package aiagent.agent.mcp

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import ai.koog.agents.core.tools.reflect.ToolSet
import aiagent.agent.trace.AgentTraces

/** Polecenie bez zmiany komputera rusza od razu. Zapis, usunięcie i instalacja pytają. */
class ShellTools(
    private val commands: PendingShellCommands,
    private val onPending: () -> Unit = {},
) : ToolSet {
    @Tool("run_command")
    @LLMDescription(
        "Uruchamia polecenie powłoki w kontenerze, nie na hoście. " +
            "Komenda bez zapisu, usunięcia i instalacji rusza od razu. " +
            "Zapis, usunięcie i instalacja czekają na osobną zgodę. " +
            "Gdy narzędzie powie, że krok się powtarza, zatrzymaj się.",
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
