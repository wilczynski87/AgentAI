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
        "Prosi o jedno polecenie powłoki. Nie uruchamia go. " +
            "Tworzy jedno oczekujące zatwierdzenie. Polecenie rusza w kontenerze dopiero po zatwierdzeniu, nie na hoście.",
    )
    fun runCommand(
        @LLMDescription("Jedna linia powłoki, na przykład echo ok.")
        command: String,
    ): String = AgentTraces.tool("run_command") {
        val message = commands.stage(command)
        if (!message.startsWith("Odmowa:")) onPending()
        message
    }
}
