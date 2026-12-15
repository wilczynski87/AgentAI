package aiagent.agent.filesystem

/** Jedno oczekujące zatwierdzenie zapisu. Zwraca jego id. Sam jeszcze nie zapisuje pliku. */
fun interface WriteApprovalSink {
    fun record(title: String): String
}
