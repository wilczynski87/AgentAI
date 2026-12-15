package aiagent.app

import aiagent.core.permission.PermissionLevel
import aiagent.core.task.AgentTask
import aiagent.core.task.TaskBoard
import aiagent.core.task.TaskState
import java.util.UUID

/**
 * Tablica w pamięci procesu. Znika po restarcie. Etap 1 nie ma bazy.
 */
class InMemoryTaskBoard : TaskBoard {
    private val tasks = LinkedHashMap<String, AgentTask>()

    override fun list(): List<AgentTask> = synchronized(tasks) { tasks.values.toList() }

    override fun submit(
        operation: String,
        requiredPermission: PermissionLevel,
        requestedBy: String,
        conversationId: String?,
        origin: String?,
    ): AgentTask = synchronized(tasks) {
        val task = AgentTask(
            id = UUID.randomUUID().toString(),
            operation = operation.trim(),
            requiredPermission = requiredPermission,
            state = TaskState.PENDING_APPROVAL,
            requestedBy = requestedBy.trim(),
            conversationId = conversationId?.trim()?.ifEmpty { null },
            origin = origin?.trim()?.take(ORIGIN_LIMIT)?.ifEmpty { null },
        )
        tasks[task.id] = task
        task
    }

    override fun decide(id: String, approved: Boolean): AgentTask? = synchronized(tasks) {
        val current = tasks[id] ?: return null
        if (current.state != TaskState.PENDING_APPROVAL) {
            return current
        }
        val updated = current.copy(
            state = if (approved) TaskState.APPROVED else TaskState.DENIED,
        )
        tasks[id] = updated
        updated
    }

    override fun recordOutput(id: String, output: String) {
        synchronized(tasks) {
            val current = tasks[id] ?: return
            tasks[id] = current.copy(output = output.take(MAX_OUTPUT))
        }
    }

    override fun listUnreportedResults(): List<AgentTask> = synchronized(tasks) {
        tasks.values.filter { task ->
            task.state == TaskState.APPROVED &&
                task.output != null &&
                !task.reported &&
                (task.requiredPermission == PermissionLevel.EXECUTE ||
                    task.requiredPermission == PermissionLevel.READ)
        }
    }

    override fun markResultsReported(ids: Collection<String>) {
        synchronized(tasks) {
            ids.forEach { id ->
                val current = tasks[id] ?: return@forEach
                tasks[id] = current.copy(reported = true)
            }
        }
    }

    /**
     * Jedna przykładowa operacja, żeby ekran miał co pokazać, zanim pojawią się narzędzia.
     * Drugie wywołanie nic nie dopisuje.
     */
    fun withStageOneExample(): InMemoryTaskBoard = apply {
        synchronized(tasks) {
            if (tasks.containsKey(EXAMPLE_ID)) {
                return@apply
            }
            tasks[EXAMPLE_ID] = AgentTask(
                id = EXAMPLE_ID,
                operation = EXAMPLE_OPERATION,
                requiredPermission = PermissionLevel.READ,
                state = TaskState.PENDING_APPROVAL,
                requestedBy = "agent.main",
            )
        }
    }

    companion object {
        const val EXAMPLE_ID: String = "stage1-example"
        const val EXAMPLE_OPERATION: String =
            "Przykładowy odczyt notatek (etap 1, bez prawdziwego narzędzia)"
        private const val MAX_OUTPUT: Int = 4000
        private const val ORIGIN_LIMIT: Int = 2000
    }
}
