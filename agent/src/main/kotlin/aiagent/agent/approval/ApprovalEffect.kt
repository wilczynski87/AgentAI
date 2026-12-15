package aiagent.agent.approval

/**
 * Co dzieje się z jedną operacją po decyzji.
 * Brak oczekującego rekordu jest pustą operacją.
 */
interface ApprovalEffect {
    suspend fun commit(id: String)

    fun discard(id: String)
}
