package aiagent.agent.approval

/** Zapis jednego oczekującego zatwierdzenia. Sam rekord, bez uruchamiania operacji. */
fun interface ApprovalRecorder {
    fun recordPending(title: String)
}
