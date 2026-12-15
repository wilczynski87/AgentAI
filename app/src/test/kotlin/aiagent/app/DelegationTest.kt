package aiagent.app

import aiagent.agent.KoogMainAgent
import aiagent.agent.approval.ApprovalRecorder
import aiagent.agent.filesystem.LocalFilesystem
import aiagent.agent.mcp.PendingFetches
import aiagent.agent.mcp.PendingShellCommands
import aiagent.agent.router.ModelRouter
import aiagent.agent.subagent.CodingAgent
import aiagent.agent.subagent.ResearchAgent
import aiagent.agent.subagent.SubAgentKind
import aiagent.agent.subagent.SystemAgent
import aiagent.agent.subagent.chooseSubAgent
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DelegationTest {
    @Test
    fun oneMessageGoesToExactlyOneAgent() {
        val calls = mutableListOf<SubAgentKind>()
        val coding = object : CodingAgent {
            override suspend fun handle(task: String): String {
                calls += SubAgentKind.CODING
                return "wynik-kodu"
            }
        }
        val research = object : ResearchAgent {
            override suspend fun handle(task: String): String {
                calls += SubAgentKind.RESEARCH
                return "wynik-research"
            }
        }
        val system = object : SystemAgent {
            override suspend fun handle(task: String): String {
                calls += SubAgentKind.SYSTEM
                return "wynik-system"
            }
        }
        val agent = KoogMainAgent(
            router = UnusedRouter(),
            approvals = ApprovalRecorder {},
            files = LocalFilesystem(Path.of("."), unusedSink),
            commands = PendingShellCommands(null, unusedSink),
            fetches = PendingFetches(null, unusedSink),
            coding = coding,
            research = research,
            system = system,
        )

        assertEquals(SubAgentKind.CODING, chooseSubAgent("Zapisz plik Hello.kt z treścią: nowa"))
        assertEquals("wynik-kodu", runBlocking { agent.reply("Zapisz plik Hello.kt z treścią: nowa") })

        assertEquals(SubAgentKind.RESEARCH, chooseSubAgent("Co jest na stronie https://example.com?"))
        assertEquals("wynik-research", runBlocking { agent.reply("Co jest na stronie https://example.com?") })

        assertEquals(SubAgentKind.SYSTEM, chooseSubAgent("Uruchom w terminalu: echo ok"))
        assertEquals("wynik-system", runBlocking { agent.reply("Uruchom w terminalu: echo ok") })

        assertEquals(
            listOf(SubAgentKind.CODING, SubAgentKind.RESEARCH, SubAgentKind.SYSTEM),
            calls,
        )
    }

    private val unusedSink = aiagent.agent.filesystem.WriteApprovalSink { "unused" }

    private class UnusedRouter : ModelRouter {
        override val providerName: String = "unused"
        override val modelId: String = "unused"
        override val startupNote: String? = null
        override fun executor(): ai.koog.prompt.executor.model.PromptExecutor = error("model nie jest wołany")
        override fun model(): ai.koog.prompt.llm.LLModel = error("model nie jest wołany")
    }
}
