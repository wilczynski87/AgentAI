package aiagent.app

import aiagent.core.task.AgentTask
import aiagent.core.task.TaskState

internal fun renderApprovals(tasks: List<AgentTask>): String {
    val pending = tasks.filter { it.state == TaskState.PENDING_APPROVAL }
    val decided = tasks.filter { it.state != TaskState.PENDING_APPROVAL }
    val pendingHtml = if (pending.isEmpty()) {
        "<p class=\"empty\">Brak operacji oczekujących na decyzję.</p>"
    } else {
        pending.joinToString(separator = "\n") { task -> taskCard(task, withActions = true) }
    }
    val decidedHtml = if (decided.isEmpty()) {
        "<p class=\"empty\">Jeszcze nic nie rozstrzygnięto.</p>"
    } else {
        decided.joinToString(separator = "\n") { task -> taskCard(task, withActions = false) }
    }

    return """
        <!DOCTYPE html>
        <html lang="pl">
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width, initial-scale=1">
          <title>Zatwierdzenia</title>
          <style>
            :root { color-scheme: light; }
            body { margin: 0; font-family: "Segoe UI", Ubuntu, sans-serif; background: #f4f1ea; color: #1d1a16; }
            main { max-width: 40rem; margin: 0 auto; padding: 2rem 1.25rem 3rem; }
            h1 { font-size: 1.7rem; margin-bottom: 0.4rem; }
            p.lead { margin-top: 0; line-height: 1.45; }
            h2 { font-size: 1.05rem; margin: 1.6rem 0 0.6rem; }
            article { background: #fff; border: 1px solid #ddd4c6; border-radius: 10px; padding: 0.9rem 1rem; margin: 0 0 0.7rem; }
            .meta { color: #5c564e; font-size: 0.9rem; margin: 0.35rem 0 0.7rem; }
            pre.meta { white-space: pre-wrap; }
            .actions { display: flex; gap: 0.5rem; }
            button { font: inherit; border-radius: 8px; padding: 0.4rem 0.8rem; cursor: pointer; border: 1px solid transparent; }
            button.approve { background: #1f7a4d; color: #fff; }
            button.deny { background: #fff; color: #8d2b2b; border-color: #e2c4c4; }
            .empty { color: #5c564e; }
            a { color: #1f4e79; }
          </style>
        </head>
        <body>
          <main>
            <h1>Zatwierdzenia</h1>
            <p class="lead">Jedna operacja, jedna decyzja. Podgląd agentów jest na
              <a href="/panel">panelu</a>. Czat jest w Open WebUI
              (<a href="http://localhost:3001">localhost:3001</a>, model <code>agent.main</code>).
              W jednej rozmowie jest jedno zatwierdzenie odczytu. Po nim kolejne odczyty,
              także poza katalogiem, oraz otwarcie i kliknięcie nie pytają. Zapis, usunięcie
              i instalacja pytają za każdym razem i ruszają dopiero po zatwierdzeniu.
              Strona jest pobierana od razu.
              Po zatwierdzeniu wynik trafia od razu do tej samej rozmowy, bez kolejnej wiadomości.
              Inna prośba tylko zapisuje decyzję.</p>
            <h2>Oczekujące</h2>
            $pendingHtml
            <h2>Rozstrzygnięte</h2>
            $decidedHtml
          </main>
        </body>
        </html>
    """.trimIndent()
}

private fun taskCard(task: AgentTask, withActions: Boolean): String {
    val result = task.output?.let { "<pre class=\"meta\">${escape(it)}</pre>" }.orEmpty()
    val actions = if (withActions) {
        """
        <div class="actions">
          <form method="post" action="/approvals/${escape(task.id)}/approve">
            <button class="approve" type="submit">Zatwierdź</button>
          </form>
          <form method="post" action="/approvals/${escape(task.id)}/deny">
            <button class="deny" type="submit">Odrzuć</button>
          </form>
        </div>
        """.trimIndent()
    } else {
        "<p class=\"meta\">Decyzja: ${escape(decisionLabel(task.state))}</p>"
    }
    return """
        <article>
          <strong>${escape(task.operation)}</strong>
          <p class="meta">Prosi: ${escape(task.requestedBy)} · uprawnienie: ${escape(task.requiredPermission.name)}</p>
          $result
          $actions
        </article>
    """.trimIndent()
}

private fun decisionLabel(state: TaskState): String = when (state) {
    TaskState.PENDING_APPROVAL -> "oczekuje"
    TaskState.APPROVED -> "zatwierdzone"
    TaskState.DENIED -> "odrzucone"
}

private fun escape(value: String): String = buildString(value.length) {
    value.forEach { character ->
        when (character) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(character)
        }
    }
}
