package aiagent.agent.subagent

import aiagent.agent.memory.answersFromLastingFacts

/**
 * Jedna decyzja dla jednej wiadomości. Zwraca co najwyżej jedną rolę.
 * Kolejność: kod, potem research, potem system.
 */
fun chooseSubAgent(userTurn: String): SubAgentKind? {
    if (answersFromLastingFacts(userTurn)) return null
    return when {
        isCodingTask(userTurn) -> SubAgentKind.CODING
        isResearchTask(userTurn) -> SubAgentKind.RESEARCH
        isSystemTask(userTurn) -> SubAgentKind.SYSTEM
        else -> null
    }
}
