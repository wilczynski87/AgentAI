package aiagent.agent.mcp

/** Jedno polecenie powłoki. Implementacja nie może ruszać procesu na hoście. */
fun interface ShellCommandRunner {
    suspend fun run(commandLine: String): String
}

/** Polecenie nie wykonało się. Treść wyjątku zostaje pusta, żeby nie wypisać polecenia ani wyniku. */
class ShellCommandFailed : Exception()
