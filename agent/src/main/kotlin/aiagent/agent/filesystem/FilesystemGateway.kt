package aiagent.agent.filesystem

/**
 * Szew dostępu do plików. Etap 1 nie czyta dysku.
 * Późniejszy gotowy serwer plików albo narzędzia z serwera MCP wejdą tutaj.
 */
interface FilesystemGateway {
    val sourceId: String
}
