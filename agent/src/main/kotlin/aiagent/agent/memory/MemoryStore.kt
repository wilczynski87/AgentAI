package aiagent.agent.memory

/**
 * Szew pamięci. Rozmowa idzie przez [ConversationMemory]: krótkie podsumowanie
 * i kilka ostatnich wypowiedzi, zapisane poza procesem.
 */
interface MemoryStore {
    val storeId: String
}
