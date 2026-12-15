package aiagent.core.task

import aiagent.core.permission.PermissionLevel

/**
 * Pamięć operacji czekających na decyzję. Etap 1 trzyma ją w procesie.
 * Późniejsza baza podepnie się pod ten sam interfejs, bez osobnego silnika uprawnień.
 */
interface TaskBoard {
    fun list(): List<AgentTask>

    fun submit(
        operation: String,
        requiredPermission: PermissionLevel,
        requestedBy: String,
        conversationId: String? = null,
        origin: String? = null,
    ): AgentTask

    /** Zwraca null, gdy nie ma zadania o tym id. Już rozstrzygnięte zostaje bez zmian. */
    fun decide(id: String, approved: Boolean): AgentTask?

    /** Wynik polecenia po udanym wykonaniu. Nie zmienia stanu decyzji. */
    fun recordOutput(id: String, output: String)

    /** Zatwierdzone polecenie albo pobranie, którego wynik nie trafił jeszcze do czatu. */
    fun listUnreportedResults(): List<AgentTask>

    /** Po oddaniu wyniku w czacie. Nie zmienia stanu decyzji. */
    fun markResultsReported(ids: Collection<String>)
}
