package com.projectx1.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CommandUnderstandingEngineTest {
    @Test
    fun recognizesExactCommandAndFillerWords() {
        val result = CommandUnderstandingEngine().interpret("Please open the YouTube")
        assertEquals(InterpretationStatus.READY, result.status)
        assertEquals("open_youtube", result.request?.commandId)
    }

    @Test
    fun typoRequiresClarificationRatherThanExecuting() {
        val result = CommandUnderstandingEngine().interpret("open youtub")
        assertEquals(InterpretationStatus.CLARIFICATION_REQUIRED, result.status)
        assertEquals(Confidence.MEDIUM, result.confidence)
        assertNull(result.request)
        assertNotNull(result.suggestedCommand)
    }

    @Test
    fun unrelatedPhraseDoesNotMatchRegisteredCommand() {
        val result = CommandUnderstandingEngine().interpret("open the blue notebook")
        assertEquals(InterpretationStatus.UNSUPPORTED, result.status)
        assertNull(result.request)
    }

    @Test
    fun approvedAliasIsRecognizedExactly() {
        val aliases = object : AliasStore {
            private val saved = mutableMapOf<String, MutableList<String>>()
            override fun aliasesFor(commandId: String) = saved[commandId].orEmpty()
            override fun addApprovedAlias(commandId: String, alias: String) {
                saved.getOrPut(commandId) { mutableListOf() }.add(alias)
            }
        }
        val engine = CommandUnderstandingEngine(aliasStore = aliases)
        assertEquals(true, engine.approveAlias("open_youtube", "video app"))
        val result = engine.interpret("video app")
        assertEquals("open_youtube", result.request?.commandId)
        assertEquals(false, engine.approveAlias("open_youtube", "open settings"))
    }

    @Test
    fun contextExpiresAndIsNotReused() {
        var now = 100L
        val context = ContextManager(timeoutMillis = 300L, nowMillis = { now })
        context.remember("Downloads")
        assertEquals("Downloads", context.activeTarget())
        now = 400L
        assertNull(context.activeTarget())
    }

    @Test
    fun followUpUsesOnlyActiveContext() {
        val context = ContextManager(timeoutMillis = 300L, nowMillis = { 100L })
        context.remember("YouTube")
        val engine = CommandUnderstandingEngine(contextManager = context)
        assertEquals("open_youtube", engine.interpret("open it").request?.commandId)
        context.clear()
        assertEquals(InterpretationStatus.UNSUPPORTED, engine.interpret("open it").status)
    }

    @Test
    fun sensitiveCommandIsMarkedForApproval() {
        val request = CommandUnderstandingEngine().interpret("turn on flashlight").request
        assertEquals(RiskLevel.SENSITIVE, request?.risk)
    }

    @Test
    fun duplicateExactPatternsRequireClarification() {
        val first = CommandDefinition("first", ActionType.OPEN_APP, "First", listOf("open thing"), risk = RiskLevel.OPERATIONAL)
        val second = CommandDefinition("second", ActionType.OPEN_APP, "Second", listOf("open thing"), risk = RiskLevel.OPERATIONAL)
        val engine = CommandUnderstandingEngine(CommandRegistry(listOf(first, second)))
        val result = engine.interpret("open thing")
        assertEquals(InterpretationStatus.CLARIFICATION_REQUIRED, result.status)
        assertNull(result.request)
    }

    @Test
    fun oversizedInputIsRejectedWithoutMatching() {
        val result = CommandUnderstandingEngine().interpret("open youtube ".repeat(20))
        assertEquals(InterpretationStatus.UNSUPPORTED, result.status)
        assertNull(result.request)
    }
}
