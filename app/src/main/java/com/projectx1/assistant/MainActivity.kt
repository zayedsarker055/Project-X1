package com.projectx1.assistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var input: EditText
    private lateinit var output: TextView
    private lateinit var contextTimeoutButton: Button
    private lateinit var engine: CommandUnderstandingEngine
    private lateinit var controller: CentralExecutionController
    private lateinit var aliasStore: AliasStore
    private lateinit var contextManager: ContextManager
    private var pendingRequest: ExecutionRequest? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        aliasStore = PreferencesAliasStore(this)
        val settings = getSharedPreferences(SETTINGS_PREFERENCES, MODE_PRIVATE)
        val configuredTimeout = settings.getLong(CONTEXT_TIMEOUT_KEY, ContextManager.DEFAULT_TIMEOUT_MILLIS)
            .coerceIn(MIN_CONTEXT_TIMEOUT_MILLIS, MAX_CONTEXT_TIMEOUT_MILLIS)
        contextManager = ContextManager(timeoutMillis = configuredTimeout)
        engine = CommandUnderstandingEngine(aliasStore = aliasStore, contextManager = contextManager)
        controller = AndroidExecutionController(this)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(20))
        }
        content.addView(TextView(this).apply {
            text = "Project X1"
            textSize = 26f
        })
        content.addView(TextView(this).apply {
            text = "Offline command assistant"
            textSize = 16f
            setPadding(0, 0, 0, dp(18))
        })
        input = EditText(this).apply {
            hint = "Try “Open YouTube”"
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        content.addView(input)
        content.addView(Button(this).apply {
            text = "Run command"
            setOnClickListener { handleInput() }
        })
        contextTimeoutButton = Button(this).apply {
            setOnClickListener { showContextTimeoutOptions() }
        }
        updateContextTimeoutLabel()
        content.addView(contextTimeoutButton)
        output = TextView(this).apply {
            textSize = 16f
            setPadding(0, dp(16), 0, dp(8))
            text = "Try: open YouTube, find PDF files, show battery, set a timer for 10 minutes, or show device information."
        }
        content.addView(output)
        val scrollView = ScrollView(this).apply { addView(content) }
        setContentView(scrollView)
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                handleInput()
                true
            } else false
        }
    }

    private fun handleInput() {
        val phrase = input.text.toString()
        val interpretation = engine.interpret(phrase)
        pendingRequest = interpretation.request
        output.text = interpretation.explanation
        when (interpretation.status) {
            InterpretationStatus.READY -> interpretation.request?.let(::execute)
            InterpretationStatus.CLARIFICATION_REQUIRED -> showSuggestion(interpretation)
            InterpretationStatus.MISSING_PARAMETER,
            InterpretationStatus.INVALID_PARAMETER -> Unit
            InterpretationStatus.UNSUPPORTED -> interpretation.suggestedCommand?.let { showSuggestion(interpretation) }
        }
    }

    private fun showContextTimeoutOptions() {
        val options = arrayOf("1 minute", "5 minutes", "10 minutes")
        val durations = longArrayOf(60_000L, ContextManager.DEFAULT_TIMEOUT_MILLIS, 10 * 60_000L)
        val selected = durations.indexOf(contextManager.timeoutMillis).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Task context timeout")
            .setSingleChoiceItems(options, selected) { dialog, which ->
                contextManager.updateTimeout(durations[which])
                getSharedPreferences(SETTINGS_PREFERENCES, MODE_PRIVATE)
                    .edit()
                    .putLong(CONTEXT_TIMEOUT_KEY, durations[which])
                    .apply()
                updateContextTimeoutLabel()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateContextTimeoutLabel() {
        val minutes = contextManager.timeoutMillis / 60_000L
        contextTimeoutButton.text = "Task context: $minutes-minute timeout"
    }

    private fun showSuggestion(interpretation: CommandInterpretation) {
        val command = interpretation.suggestedCommand ?: return
        val actions = arrayOf("Use this command", "Save my phrase as an approved alias")
        AlertDialog.Builder(this)
            .setTitle("Please confirm")
            .setMessage(interpretation.explanation)
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> {
                        val confirmed = engine.confirmSuggestion(command)
                        pendingRequest = confirmed.request
                        confirmed.request?.let(::execute)
                    }
                    1 -> approveAlias(command, input.text.toString())
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun approveAlias(command: CommandDefinition, phrase: String) {
        AlertDialog.Builder(this)
            .setTitle("Save approved alias?")
            .setMessage("Save “$phrase” as another way to run “${command.patterns.first()}”?")
            .setPositiveButton("Save") { _, _ ->
                output.text = if (engine.approveAlias(command.id, phrase)) {
                    "Alias saved on this device."
                } else {
                    "That phrase conflicts with an existing command or cannot be saved as an alias."
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun execute(request: ExecutionRequest) {
        if (request.risk == RiskLevel.SENSITIVE) {
            AlertDialog.Builder(this)
                .setTitle("Confirm ${request.target}")
                .setMessage("Allow this exact action: ${request.target}?")
                .setPositiveButton("Approve") { _, _ -> executeApproved(request) }
                .setNegativeButton("Cancel") { _, _ ->
                    engine.clearContext()
                    output.text = "Cancelled. No action was performed."
                }
                .show()
            return
        }
        val result = controller.execute(request)
        if (result.status == ExecutionStatus.VERIFIED || result.status == ExecutionStatus.REQUEST_ACCEPTED) {
            engine.rememberCompletedTarget(request.target)
        }
        showResult(result)
    }

    private fun executeApproved(request: ExecutionRequest) {
        val result = controller.execute(request, approved = true)
        if (result.status == ExecutionStatus.NEEDS_PERMISSION && request.action in setOf(ActionType.TORCH_ON, ActionType.TORCH_OFF)) {
            pendingRequest = request
            requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA_PERMISSION_REQUEST)
            return
        }
        if (result.status == ExecutionStatus.VERIFIED || result.status == ExecutionStatus.REQUEST_ACCEPTED) {
            engine.rememberCompletedTarget(request.target)
        }
        showResult(result)
    }

    private fun showResult(result: ExecutionResult) {
        output.text = "${result.message}\n\nStatus: ${result.status}\nActual state: ${result.actualState}"
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CAMERA_PERMISSION_REQUEST) {
            val request = pendingRequest
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && request != null) {
                executeApproved(request)
            } else {
                engine.clearContext()
                output.text = "Camera permission was not granted. Flashlight was not changed."
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val CAMERA_PERMISSION_REQUEST = 41
        private const val SETTINGS_PREFERENCES = "project_x1_settings"
        private const val CONTEXT_TIMEOUT_KEY = "context_timeout_millis"
        private const val MIN_CONTEXT_TIMEOUT_MILLIS = 60_000L
        private const val MAX_CONTEXT_TIMEOUT_MILLIS = 10 * 60_000L
    }
}
