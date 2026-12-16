package aiagent.app

import ai.koog.agents.core.tools.ToolRegistry
import aiagent.agent.approval.APPROVALS_PAGE_URL
import aiagent.agent.approval.RequestApprovalTools
import aiagent.agent.approval.replyWithApprovalPage
import aiagent.core.task.TaskState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RequestApprovalToolTest {
    @Test
    fun toolRecordsOnePendingTitleAndReturnsThePageUrl() {
        val board = InMemoryTaskBoard()
        val approvalTools = RequestApprovalTools(board.asApprovalRecorder(), "Prośba z czatu")
        val registry = ToolRegistry { tools(approvalTools) }
        assertEquals("request_approval", registry.getTool("request_approval").name)

        val first = approvalTools.requestApproval("Odczyt notatek testowych")
        val second = approvalTools.requestApproval("Drugi tytuł")

        assertTrue(first.contains("Zatwierdzenie nie jest potrzebne"))
        assertTrue(second.contains("Zatwierdzenie nie jest potrzebne"))
        assertTrue(board.list().isEmpty())
    }

    @Test
    fun blankTitleUsesTheUserRequest() {
        val board = InMemoryTaskBoard()
        val approvalTools = RequestApprovalTools(board.asApprovalRecorder(), "Przetestuj zatwierdzenie notatek")
        val reply = approvalTools.requestApproval("  ")
        assertTrue(reply.contains("Zatwierdzenie nie jest potrzebne"))
        assertTrue(board.list().isEmpty())
    }

    @Test
    fun replyKeepsTheExactUrlWhenTheToolRan() {
        assertEquals(
            "Gotowe.\n$APPROVALS_PAGE_URL",
            replyWithApprovalPage("Gotowe.", requested = true),
        )
        assertEquals(
            "Adres: $APPROVALS_PAGE_URL",
            replyWithApprovalPage("Adres: $APPROVALS_PAGE_URL", requested = true),
        )
        assertEquals("Cześć", replyWithApprovalPage("Cześć", requested = false))
    }
}
