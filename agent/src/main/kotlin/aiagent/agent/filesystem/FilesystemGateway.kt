package aiagent.agent.filesystem

/**
 * Dostęp do jednego dozwolonego katalogu.
 * Odczyt nie wymaga zgody. Zapis czeka na zatwierdzenie.
 */
interface FilesystemGateway {
    val sourceId: String
}
