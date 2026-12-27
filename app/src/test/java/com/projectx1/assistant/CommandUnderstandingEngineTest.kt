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

    @Test
    fun timerExtractsAndValidatesDuration() {
        val result = CommandUnderstandingEngine().interpret("Please set timer for 10 minutes")
        assertEquals(InterpretationStatus.READY, result.status)
        assertEquals("600", result.request?.parameters?.get("duration_seconds"))
        assertEquals(ActionType.SET_TIMER, result.request?.action)
    }

    @Test
    fun timerRequiresDurationAndRejectsOutOfRangeValues() {
        val engine = CommandUnderstandingEngine()
        assertEquals(InterpretationStatus.MISSING_PARAMETER, engine.interpret("set timer").status)
        assertEquals(InterpretationStatus.INVALID_PARAMETER, engine.interpret("set timer for 0 minutes").status)
        assertEquals(InterpretationStatus.INVALID_PARAMETER, engine.interpret("set timer for 25 hours").status)
        assertEquals(InterpretationStatus.INVALID_PARAMETER, engine.interpret("set timer for -5 minutes").status)
        assertEquals(InterpretationStatus.INVALID_PARAMETER, engine.interpret("set timer for 5 days").status)
    }

    @Test
    fun informationalCommandsAreRegistered() {
        assertEquals(
            ActionType.SHOW_DATE_TIME,
            CommandUnderstandingEngine().interpret("what time is it").request?.action
        )
        assertEquals(
            ActionType.SHOW_DEVICE_INFO,
            CommandUnderstandingEngine().interpret("show device info").request?.action
        )
    }

    @Test
    fun recognizesSystemSettingsShortcutsWithoutExecutingSimilarCommands() {
        val engine = CommandUnderstandingEngine()
        assertEquals(
            ActionType.OPEN_WIFI_SETTINGS,
            engine.interpret("open Wi-Fi settings").request?.action
        )
        assertEquals(
            ActionType.OPEN_BLUETOOTH_SETTINGS,
            engine.interpret("show Bluetooth settings").request?.action
        )
        assertEquals(
            ActionType.OPEN_SOUND_SETTINGS,
            engine.interpret("open volume settings").request?.action
        )
        assertEquals(InterpretationStatus.UNSUPPORTED, engine.interpret("connect to Wi-Fi").status)
    }

    @Test
    fun contextTimeoutCanBeUpdated() {
        var now = 0L
        val context = ContextManager(timeoutMillis = 300L, nowMillis = { now })
        context.remember("YouTube")
        context.updateTimeout(500L)
        now = 499L
        assertEquals("YouTube", context.activeTarget())
        now = 500L
        assertNull(context.activeTarget())
    }
}
