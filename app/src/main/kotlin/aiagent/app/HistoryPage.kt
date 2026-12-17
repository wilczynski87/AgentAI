package aiagent.app

import aiagent.agent.memory.ChatTurn
import aiagent.agent.memory.ConversationHead
import aiagent.agent.memory.ConversationMemory
import aiagent.agent.subagent.SubAgentKind
import aiagent.agent.subagent.chooseSubAgent
import aiagent.core.task.AgentTask
import aiagent.core.task.TaskState

internal fun renderHistory(memory: ConversationMemory, tasks: List<AgentTask>): String {
    val rows = memory.listedConversations().map { head ->
        val turns = memory.storedTurns(head.id).orEmpty()
        renderedRow(head, turns, tasks)
    }
    val body = if (rows.isEmpty()) {
        "<p class=\"empty\">Brak zapisanych rozmów.</p>"
    } else {
        rows.joinToString(separator = "\n")
    }
    return page(
        title = "Rozmowy",
        lead = """
            Historia zapisanych rozmów. Wiersz pokazuje temat, agenta i zatwierdzenia.
            Otwarcie wiersza wraca do tej rozmowy. Czat zostaje w Open WebUI
            (<a href="http://localhost:3010">localhost:3010</a>).
            Decyzje są na stronie <a href="/approvals">zatwierdzeń</a>,
            podgląd agentów na <a href="/panel">panelu</a>.
        """.trimIndent(),
        body = body,
    )
}

internal fun renderConversation(id: String, turns: List<ChatTurn>, tasks: List<AgentTask>): String {
    val head = ConversationHead(id, summary = "", firstUser = turns.firstUserLine())
    val transcript = if (turns.isEmpty()) {
        "<p class=\"empty\">Ta rozmowa nie ma wypowiedzi.</p>"
    } else {
        turns.joinToString(separator = "\n") { turn ->
            """
            <article>
              <p class="meta">${escape(turn.role)}</p>
              <pre>${escape(turn.content)}</pre>
            </article>
            """.trimIndent()
        }
    }
    return page(
        title = topicOf(head),
        lead = """
            <a href="/">Wszystkie rozmowy</a>.
            Agent: ${escape(agentsFor(turns))}.
            Zatwierdzenia: ${escape(approvalText(tasks.forConversation(id)))}.
        """.trimIndent(),
        body = transcript,
    )
}

private fun renderedRow(head: ConversationHead, turns: List<ChatTurn>, tasks: List<AgentTask>): String {
    val topic = topicOf(head)
    val approvals = approvalText(tasks.forConversation(head.id))
    return """
        <a class="row" href="/conversations/${escape(head.id)}">
          <strong>${escape(topic)}</strong>
          <p class="meta">Agent: ${escape(agentsFor(turns))}</p>
          <p class="meta">Zatwierdzenia: ${escape(approvals)}</p>
        </a>
    """.trimIndent()
}

private fun topicOf(head: ConversationHead): String {
    val user = head.firstUser.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    if (user.isNotEmpty()) return user.take(TOPIC_LIMIT)
    val summary = head.summary.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    if (summary.isNotEmpty()) return summary.take(TOPIC_LIMIT)
    return "Rozmowa"
}

private fun agentsFor(turns: List<ChatTurn>): String {
    val names = linkedSetOf<String>()
    turns.filter { turn -> turn.role.equals("user", ignoreCase = true) }.forEach { turn ->
        names += when (chooseSubAgent("user: ${turn.content}")) {
            SubAgentKind.CODING -> "Agent kodu"
            SubAgentKind.RESEARCH -> "Agent informacji"
            SubAgentKind.SYSTEM -> "Agent systemu"
            null -> "Agent główny"
        }
    }
    if (names.isEmpty()) names += "Agent główny"
    return names.joinToString(", ")
}

private fun approvalText(tasks: List<AgentTask>): String {
    if (tasks.isEmpty()) return "brak"
    return tasks.joinToString(separator = "; ") { task ->
        "${task.operation} (${stateLabel(task.state)})"
    }
}

private fun stateLabel(state: TaskState): String = when (state) {
    TaskState.PENDING_APPROVAL -> "czeka"
    TaskState.APPROVED -> "zatwierdzone"
    TaskState.DENIED -> "odrzucone"
}

private fun List<AgentTask>.forConversation(id: String): List<AgentTask> =
    filter { task -> task.conversationId == id }

private fun List<ChatTurn>.firstUserLine(): String =
    firstOrNull { turn -> turn.role.equals("user", ignoreCase = true) }?.content.orEmpty()

private fun page(title: String, lead: String, body: String): String = """
    <!DOCTYPE html>
    <html lang="pl">
    <head>
      <meta charset="utf-8">
      <meta name="viewport" content="width=device-width, initial-scale=1">
      <title>${escape(title)}</title>
      <style>
        :root { color-scheme: light; }
        body { margin: 0; font-family: "Segoe UI", Ubuntu, sans-serif; background: #f4f1ea; color: #1d1a16; }
        main { max-width: 40rem; margin: 0 auto; padding: 2rem 1.25rem 3rem; }
        h1 { font-size: 1.7rem; margin-bottom: 0.4rem; }
        p.lead { margin-top: 0; line-height: 1.45; }
        a.row, article { display: block; background: #fff; border: 1px solid #ddd4c6; border-radius: 10px; padding: 0.9rem 1rem; margin: 0 0 0.7rem; color: inherit; text-decoration: none; }
        a.row:hover { border-color: #1f4e79; }
        .meta { color: #5c564e; font-size: 0.9rem; margin: 0.35rem 0 0; }
        .empty { color: #5c564e; }
        a { color: #1f4e79; }
        pre { white-space: pre-wrap; margin: 0.4rem 0 0; font-family: inherit; }
      </style>
    </head>
    <body>
      <main>
        <h1>${escape(title)}</h1>
        <p class="lead">$lead</p>
        $body
      </main>
    </body>
    </html>
""".trimIndent()

private fun escape(value: String): String = buildString(value.length) {
    value.forEach { char ->
        when (char) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            else -> append(char)
        }
    }
}

private const val TOPIC_LIMIT: Int = 160
