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
    private lateinit var engine: CommandUnderstandingEngine
    private lateinit var controller: CentralExecutionController
    private lateinit var aliasStore: AliasStore
    private var pendingRequest: ExecutionRequest? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        aliasStore = PreferencesAliasStore(this)
        engine = CommandUnderstandingEngine(aliasStore = aliasStore)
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
        output = TextView(this).apply {
            textSize = 16f
            setPadding(0, dp(16), 0, dp(8))
            text = "Supported: open YouTube, open Settings, open Downloads, find PDF files, show battery, and control flashlight."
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
            InterpretationStatus.UNSUPPORTED -> interpretation.suggestedCommand?.let { showSuggestion(interpretation) }
        }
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
    }
}
