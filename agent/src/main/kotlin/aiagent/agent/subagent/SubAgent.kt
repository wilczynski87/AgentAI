package aiagent.agent.subagent

/** Role w tym samym procesie. Główny agent woła kod, research i system. */
enum class SubAgentKind {
    CODING,
    RESEARCH,
    SYSTEM,
}

interface SubAgent {
    val kind: SubAgentKind
}
