package aiagent.agent.subagent

/**
 * Role w tym samym procesie. Kod i research są wołane przez głównego agenta.
 * System zostaje samą rolą.
 */
enum class SubAgentKind {
    CODING,
    RESEARCH,
    SYSTEM,
}

interface SubAgent {
    val kind: SubAgentKind
}
