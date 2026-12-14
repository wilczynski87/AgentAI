package aiagent.core.task

import aiagent.core.permission.PermissionLevel

/**
 * Stan decyzji o jednej operacji. Zatwierdzenie nic jeszcze nie uruchamia.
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
)
