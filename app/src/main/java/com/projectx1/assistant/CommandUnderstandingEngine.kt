package com.projectx1.assistant

enum class ActionType {
    OPEN_APP,
    OPEN_WIFI_SETTINGS,
    OPEN_BLUETOOTH_SETTINGS,
    OPEN_SOUND_SETTINGS,
    OPEN_DOWNLOADS,
    FIND_PDF,
    SHOW_BATTERY,
    SHOW_DATE_TIME,
    SHOW_DEVICE_INFO,
    SET_TIMER,
    TORCH_ON,
    TORCH_OFF
}

enum class RiskLevel { INFORMATIONAL, OPERATIONAL, SENSITIVE }
enum class Confidence { HIGH, MEDIUM, LOW }
enum class InterpretationStatus {
    READY,
    CLARIFICATION_REQUIRED,
    MISSING_PARAMETER,
    INVALID_PARAMETER,
    UNSUPPORTED
}

data class CommandDefinition(
    val id: String,
    val action: ActionType,
    val target: String,
    val patterns: List<String>,
    val aliases: List<String> = emptyList(),
    val risk: RiskLevel,
    val requiredPermission: String? = null,
    val requiredFeature: String? = null,
    val requiredParameters: List<String> = emptyList(),
    val optionalParameters: List<String> = emptyList()
)

data class ExecutionRequest(
    val commandId: String,
    val action: ActionType,
    val target: String,
    val risk: RiskLevel,
    val parameters: Map<String, String> = emptyMap()
)

data class CommandInterpretation(
    val status: InterpretationStatus,
    val confidence: Confidence,
    val request: ExecutionRequest? = null,
    val suggestedCommand: CommandDefinition? = null,
    val explanation: String,
    val correctedPhrase: String? = null
)

interface AliasStore {
    fun aliasesFor(commandId: String): List<String>
    fun addApprovedAlias(commandId: String, alias: String)
}

object EmptyAliasStore : AliasStore {
    override fun aliasesFor(commandId: String) = emptyList<String>()
    override fun addApprovedAlias(commandId: String, alias: String) = Unit
}

data class TaskContext(
    val target: String,
    val expiresAtMillis: Long
)

class ContextManager(
    timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    private val nowMillis: () -> Long = System::currentTimeMillis
) {
    var timeoutMillis: Long = timeoutMillis
        private set
    private var current: TaskContext? = null

    init {
        require(timeoutMillis > 0)
    }

    fun remember(target: String) {
        current = TaskContext(target, nowMillis() + timeoutMillis)
    }

    fun updateTimeout(timeoutMillis: Long) {
        require(timeoutMillis > 0)
        this.timeoutMillis = timeoutMillis
        current?.let { current = TaskContext(it.target, nowMillis() + timeoutMillis) }
    }

    fun activeTarget(): String? {
        val context = current ?: return null
        if (nowMillis() >= context.expiresAtMillis) {
            current = null
            return null
        }
        return context.target
    }

    fun clear() {
        current = null
    }

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 5 * 60 * 1000L
    }
}

class CommandRegistry(
    private val definitions: List<CommandDefinition> = defaults()
) {
    fun all(): List<CommandDefinition> = definitions
    fun find(id: String): CommandDefinition? = definitions.firstOrNull { it.id == id }

    companion object {
        fun defaults() = listOf(
            CommandDefinition(
                id = "open_youtube",
                action = ActionType.OPEN_APP,
                target = "YouTube",
                patterns = listOf("open youtube", "launch youtube", "start youtube"),
                aliases = listOf("play youtube"),
                risk = RiskLevel.OPERATIONAL
            ),
            CommandDefinition(
                id = "open_settings",
                action = ActionType.OPEN_APP,
                target = "Settings",
                patterns = listOf("open settings", "launch settings"),
                risk = RiskLevel.OPERATIONAL
            ),
            CommandDefinition(
                id = "open_wifi_settings",
                action = ActionType.OPEN_WIFI_SETTINGS,
                target = "Wi-Fi settings",
                patterns = listOf("open wi fi settings", "open wifi settings", "show wi fi settings"),
                risk = RiskLevel.OPERATIONAL
            ),
            CommandDefinition(
                id = "open_bluetooth_settings",
                action = ActionType.OPEN_BLUETOOTH_SETTINGS,
                target = "Bluetooth settings",
                patterns = listOf("open bluetooth settings", "show bluetooth settings"),
                risk = RiskLevel.OPERATIONAL
            ),
            CommandDefinition(
                id = "open_sound_settings",
                action = ActionType.OPEN_SOUND_SETTINGS,
                target = "Sound settings",
                patterns = listOf("open sound settings", "open audio settings", "open volume settings"),
                risk = RiskLevel.OPERATIONAL
            ),
            CommandDefinition(
                id = "open_downloads",
                action = ActionType.OPEN_DOWNLOADS,
                target = "Downloads",
                patterns = listOf("open downloads", "show downloads"),
                risk = RiskLevel.OPERATIONAL
            ),
            CommandDefinition(
                id = "find_pdf",
                action = ActionType.FIND_PDF,
                target = "PDF files",
                patterns = listOf("find pdf files", "search pdf files", "find pdfs"),
                risk = RiskLevel.OPERATIONAL
            ),
            CommandDefinition(
                id = "show_battery",
                action = ActionType.SHOW_BATTERY,
                target = "Battery information",
                patterns = listOf("show battery information", "show battery", "battery information"),
                risk = RiskLevel.INFORMATIONAL
            ),
            CommandDefinition(
                id = "show_date_time",
                action = ActionType.SHOW_DATE_TIME,
                target = "Date and time",
                patterns = listOf("show date and time", "show time", "what time is it"),
                risk = RiskLevel.INFORMATIONAL
            ),
            CommandDefinition(
                id = "show_device_info",
                action = ActionType.SHOW_DEVICE_INFO,
                target = "Device information",
                patterns = listOf("show device information", "show device info", "device information"),
                risk = RiskLevel.INFORMATIONAL
            ),
            CommandDefinition(
                id = "set_timer",
                action = ActionType.SET_TIMER,
                target = "Timer",
                patterns = listOf("set timer", "start timer", "create timer"),
                risk = RiskLevel.OPERATIONAL,
                requiredParameters = listOf("duration_seconds")
            ),
            CommandDefinition(
                id = "torch_on",
                action = ActionType.TORCH_ON,
                target = "Flashlight on",
                patterns = listOf("turn on flashlight", "switch on flashlight", "flashlight on"),
                risk = RiskLevel.SENSITIVE,
                requiredPermission = "android.permission.CAMERA",
                requiredFeature = "android.hardware.camera.flash"
            ),
            CommandDefinition(
                id = "torch_off",
                action = ActionType.TORCH_OFF,
                target = "Flashlight off",
                patterns = listOf("turn off flashlight", "switch off flashlight", "flashlight off"),
                risk = RiskLevel.SENSITIVE,
                requiredPermission = "android.permission.CAMERA",
                requiredFeature = "android.hardware.camera.flash"
            )
        )
    }
}

class CommandUnderstandingEngine(
    private val registry: CommandRegistry = CommandRegistry(),
    private val aliasStore: AliasStore = EmptyAliasStore,
    private val typoThreshold: Double = 0.82,
    private val contextManager: ContextManager = ContextManager()
) {
    init {
        require(typoThreshold in 0.0..1.0)
    }

    fun interpret(input: String): CommandInterpretation {
        if (input.length > MAX_COMMAND_LENGTH) return unsupported()
        val normalized = normalize(input)
        if (normalized.isEmpty()) return unsupported()

        if (normalized == "open it" || normalized == "launch it") {
            val target = contextManager.activeTarget()
            val command = registry.all().firstOrNull {
                it.action == ActionType.OPEN_APP && it.target == target
            }
            if (command != null) {
                return CommandInterpretation(
                    status = InterpretationStatus.READY,
                    confidence = Confidence.HIGH,
                    request = command.toRequest(),
                    explanation = "Using the recent task context: ${command.target}."
                )
            }
        }

        parseTimer(input, normalized)?.let { return it }

        val candidates = registry.all().map { definition ->
            val phrases = definition.patterns + definition.aliases + aliasStore.aliasesFor(definition.id)
            val exact = phrases.any { normalize(it) == normalized }
            val bestScore = if (exact) 1.0 else phrases.maxOfOrNull {
                similarity(normalized, normalize(it))
            } ?: 0.0
            Match(definition, exact, bestScore)
        }.sortedByDescending { it.score }

        val best = candidates.firstOrNull() ?: return unsupported()
        if (best.exact) {
            if (candidates.count { it.exact } > 1) {
                return CommandInterpretation(
                    status = InterpretationStatus.CLARIFICATION_REQUIRED,
                    confidence = Confidence.MEDIUM,
                    explanation = "This exact phrase belongs to more than one supported command. Please be more specific."
                )
            }
            if (best.definition.requiredParameters.isNotEmpty()) {
                return missingParameters(best.definition)
            }
            val request = best.definition.toRequest()
            return CommandInterpretation(
                status = InterpretationStatus.READY,
                confidence = Confidence.HIGH,
                request = request,
                explanation = "Recognized ${best.definition.target}."
            )
        }

        val runnerUp = candidates.getOrNull(1)
        if (best.score >= typoThreshold) {
            val ambiguous = runnerUp != null && best.score - runnerUp.score < 0.08
            return CommandInterpretation(
                status = InterpretationStatus.CLARIFICATION_REQUIRED,
                confidence = Confidence.MEDIUM,
                suggestedCommand = if (ambiguous) null else best.definition,
                explanation = if (ambiguous) {
                    "This could match more than one supported command. Please be more specific."
                } else {
                    "Did you mean “${best.definition.patterns.first()}”?"
                },
                correctedPhrase = if (ambiguous) null else best.definition.patterns.first()
            )
        }

        return CommandInterpretation(
            status = InterpretationStatus.UNSUPPORTED,
            confidence = Confidence.LOW,
            suggestedCommand = best.definition.takeIf { best.score >= 0.48 },
            explanation = if (best.score >= 0.48) {
                "I could not reliably identify that command. A nearby supported command is “${best.definition.patterns.first()}”."
            } else {
                "That command is not supported."
            }
        )
    }

    fun confirmSuggestion(command: CommandDefinition): CommandInterpretation =
        if (command.requiredParameters.isNotEmpty()) {
            missingParameters(command)
        } else {
            CommandInterpretation(
                status = InterpretationStatus.READY,
                confidence = Confidence.HIGH,
                request = command.toRequest(),
                explanation = "Confirmed ${command.target}."
            )
        }

    fun approveAlias(commandId: String, alias: String): Boolean {
        val definition = registry.find(commandId) ?: return false
        val normalized = normalize(alias)
        if (normalized.isEmpty() || normalized.length > MAX_COMMAND_LENGTH || normalized in RESERVED_PHRASES) return false
        val alreadyOwned = (definition.patterns + definition.aliases + aliasStore.aliasesFor(commandId))
            .any { normalize(it) == normalized }
        if (alreadyOwned) return false
        val conflicts = registry.all().asSequence()
            .filter { it.id != commandId }
            .any { other ->
                (other.patterns + other.aliases + aliasStore.aliasesFor(other.id))
                    .any { normalize(it) == normalized }
            }
        if (conflicts) return false
        aliasStore.addApprovedAlias(commandId, alias.trim())
        return true
    }

    fun rememberCompletedTarget(target: String) {
        contextManager.remember(target)
    }

    fun clearContext() {
        contextManager.clear()
    }

    fun normalize(input: String): String =
        input.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() && it !in FILLER_WORDS }
            .joinToString(" ")

    private fun unsupported() = CommandInterpretation(
        status = InterpretationStatus.UNSUPPORTED,
        confidence = Confidence.LOW,
        explanation = "Enter a command, such as “Open YouTube” or “Show battery”."
    )

    private fun missingParameters(command: CommandDefinition) = CommandInterpretation(
        status = InterpretationStatus.MISSING_PARAMETER,
        confidence = Confidence.HIGH,
        explanation = "How long should the ${command.target.lowercase()} run? Give a duration, for example “Set timer for 10 minutes”."
    )

    private fun parseTimer(input: String, normalized: String): CommandInterpretation? {
        val timerCommand = registry.find("set_timer") ?: return null
        val isTimerPhrase = normalized.startsWith("set timer") ||
            normalized.startsWith("start timer") ||
            normalized.startsWith("create timer")
        if (!isTimerPhrase) return null
        if (NEGATIVE_NUMBER.containsMatchIn(input)) return invalidTimer()
        val prefix = TIMER_PREFIX.matchEntire(normalized) ?: return invalidTimer()
        val durationText = prefix.groups[1]?.value
        if (durationText == null) return missingParameters(timerCommand)
        val amount = durationText.toLongOrNull()
            ?: return invalidTimer()
        val unit = prefix.groups[2]?.value ?: return invalidTimer()
        val multiplier = when (unit) {
            "second", "seconds", "sec", "secs" -> 1L
            "minute", "minutes", "min", "mins" -> 60L
            "hour", "hours", "hr", "hrs" -> 3600L
            else -> return invalidTimer()
        }
        if (amount <= 0 || amount > MAX_TIMER_SECONDS / multiplier) return invalidTimer()
        val duration = amount * multiplier
        return CommandInterpretation(
            status = InterpretationStatus.READY,
            confidence = Confidence.HIGH,
            request = timerCommand.toRequest(mapOf("duration_seconds" to duration.toString())),
            explanation = "Recognized a timer for $duration seconds."
        )
    }

    private fun invalidTimer() = CommandInterpretation(
        status = InterpretationStatus.INVALID_PARAMETER,
        confidence = Confidence.LOW,
        explanation = "Use a positive timer duration of up to 24 hours, in seconds, minutes, or hours."
    )

    private fun CommandDefinition.toRequest(parameters: Map<String, String> = emptyMap()) =
        ExecutionRequest(id, action, target, risk, parameters)

    private data class Match(
        val definition: CommandDefinition,
        val exact: Boolean,
        val score: Double
    )

    private fun similarity(left: String, right: String): Double {
        if (left.isEmpty() || right.isEmpty()) return 0.0
        val previous = IntArray(right.length + 1) { it }
        val current = IntArray(right.length + 1)
        for (i in left.indices) {
            current[0] = i + 1
            for (j in right.indices) {
                val cost = if (left[i] == right[j]) 0 else 1
                current[j + 1] = minOf(
                    current[j] + 1,
                    previous[j + 1] + 1,
                    previous[j] + cost
                )
            }
            current.copyInto(previous)
        }
        val distance = previous[right.length]
        return 1.0 - distance.toDouble() / maxOf(left.length, right.length)
    }

    companion object {
        private const val MAX_COMMAND_LENGTH = 120
        private const val MAX_TIMER_SECONDS = 24 * 60 * 60L
        private val FILLER_WORDS = setOf("the", "my", "please", "for", "me")
        private val RESERVED_PHRASES = setOf("open it", "launch it")
        private val TIMER_PREFIX = Regex(
            "^(?:set|start|create) timer(?: (\\d+) (seconds?|secs?|minutes?|mins?|hours?|hrs?))?$"
        )
        private val NEGATIVE_NUMBER = Regex("-\\s*\\d")
    }
}
