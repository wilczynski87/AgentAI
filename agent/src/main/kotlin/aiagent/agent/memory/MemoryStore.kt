package aiagent.agent.memory

/**
 * Szew pamięci. Etap 1 nic nie zapisuje na stałe i nie stawia bazy.
 * Późniejszy magazyn (także z pgvector) może wejść pod ten interfejs.
 */
interface MemoryStore {
    val storeId: String
}
