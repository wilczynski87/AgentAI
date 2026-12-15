package aiagent.agent.subagent

/**
 * Role w tym samym procesie. Kod jest wołany przez głównego agenta.
 * Research i system zostają samą rolą.
 */
enum class SubAgentKind {
    CODING,
    RESEARCH,
    SYSTEM,
}

interface SubAgent {
    val kind: SubAgentKind
}
