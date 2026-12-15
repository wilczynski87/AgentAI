package aiagent.app

import aiagent.agent.schedule.ReminderView
import aiagent.core.permission.PermissionLevel
import aiagent.core.task.AgentTask

internal fun renderPanel(
    pending: List<AgentTask>,
    reminders: List<ReminderView>,
): String {
    val pendingHtml = if (pending.isEmpty()) {
        "<p class=\"empty\">Brak oczekujących zatwierdzeń.</p>"
    } else {
        pending.joinToString(separator = "\n") { task ->
            """
            <article>
              <strong>${escape(task.operation)}</strong>
              <p class="meta">Prosi: ${escape(task.requestedBy)} · uprawnienie: ${escape(permissionLabel(task.requiredPermission))}</p>
            </article>
            """.trimIndent()
        }
    }
    val reminderHtml = if (reminders.isEmpty()) {
        "<p class=\"empty\">Brak przypomnienia.</p>"
    } else {
        reminders.joinToString(separator = "\n") { reminder ->
            val state = if (reminder.ready) {
                "Gotowe. Następna wiadomość tej rozmowy je odbierze."
            } else {
                "Czeka."
            }
            """
            <article>
              <strong>${escape(reminder.text)}</strong>
              <p class="meta">${escape(state)} Rozmowa: ${escape(reminder.conversationId)}</p>
            </article>
            """.trimIndent()
        }
    }
    return """
        <!DOCTYPE html>
        <html lang="pl">
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width, initial-scale=1">
          <title>Panel</title>
          <style>
            :root { color-scheme: light; }
            body { margin: 0; font-family: "Segoe UI", Ubuntu, sans-serif; background: #f4f1ea; color: #1d1a16; }
            main { max-width: 40rem; margin: 0 auto; padding: 2rem 1.25rem 3rem; }
            h1 { font-size: 1.7rem; margin-bottom: 0.4rem; }
            p.lead { margin-top: 0; line-height: 1.45; }
            h2 { font-size: 1.05rem; margin: 1.6rem 0 0.6rem; }
            article, li { background: #fff; border: 1px solid #ddd4c6; border-radius: 10px; padding: 0.9rem 1rem; margin: 0 0 0.7rem; }
            ul { list-style: none; padding: 0; margin: 0; }
            .meta { color: #5c564e; font-size: 0.9rem; margin: 0.35rem 0 0; }
            .empty { color: #5c564e; }
            a { color: #1f4e79; }
            code { font-size: 0.92em; }
          </style>
        </head>
        <body>
          <main>
            <h1>Panel</h1>
            <p class="lead">Podgląd tego procesu. Czat zostaje w Open WebUI
              (<a href="http://localhost:3000">localhost:3000</a>, model <code>agent.main</code>).
              Decyzje są na stronie <a href="/approvals">zatwierdzeń</a>.</p>
            <h2>Agenci</h2>
            <ul>
              <li><strong>Agent kodu</strong> <code>coding</code><p class="meta">Czyta katalog projektu. Zapis oraz odczyt poza nim czekają na zgodę.</p></li>
              <li><strong>Agent informacji</strong> <code>research</code><p class="meta">Pobiera stronę po jednej zgodzie. Zwykły odczyt nie otwiera przeglądarki.</p></li>
              <li><strong>Agent systemu</strong> <code>system</code><p class="meta">Polecenie, zasoby i Docker. Polecenie rusza w kontenerze po zgodzie.</p></li>
            </ul>
            <h2>Oczekujące zatwierdzenia</h2>
            $pendingHtml
            <h2>Przypomnienie</h2>
            $reminderHtml
          </main>
        </body>
        </html>
    """.trimIndent()
}

private fun permissionLabel(level: PermissionLevel): String = when (level) {
    PermissionLevel.READ -> "odczyt"
    PermissionLevel.WRITE -> "zapis"
    PermissionLevel.EXECUTE -> "wykonanie"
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
