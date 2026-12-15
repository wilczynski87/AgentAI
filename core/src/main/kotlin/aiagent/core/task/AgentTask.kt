package aiagent.core.task

import aiagent.core.permission.PermissionLevel

/**
 * Stan decyzji o jednej operacji. Zapis pliku i polecenie ruszają dopiero po zatwierdzeniu.
 */
enum class TaskState {
    PENDING_APPROVAL,
    APPROVED,
    DENIED,
}

/**
 * Jedna operacja, o którą agent prosi. Na etapie 1 to rekord decyzji,
 * a nie wykonane narzędzie.
 */
data class AgentTask(
    val id: String,
    val operation: String,
    val requiredPermission: PermissionLevel,
    val state: TaskState,
    val requestedBy: String,
    val output: String? = null,
    val reported: Boolean = false,
    val conversationId: String? = null,
    val origin: String? = null,
)
