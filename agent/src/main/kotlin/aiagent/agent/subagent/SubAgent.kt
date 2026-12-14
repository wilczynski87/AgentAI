package aiagent.agent.subagent

/**
 * Miejsce na późniejszego sub-agenta. Etap 1 nie tworzy tych ról i ich nie woła.
 * Pakiet da się wyjąć do osobnego modułu, gdy pojawią się prawdziwe agenty.
 */
enum class SubAgentKind {
    CODING,
    RESEARCH,
    SYSTEM,
}

interface SubAgent {
    val kind: SubAgentKind
}
