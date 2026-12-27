package com.projectx1.assistant

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings
import java.text.DateFormat
import java.util.Date

enum class ExecutionStatus { VERIFIED, REQUEST_ACCEPTED, NEEDS_PERMISSION, MISSING_PARAMETER, UNSUPPORTED, FAILED }

data class ExecutionResult(
    val status: ExecutionStatus,
    val message: String,
    val actualState: String
)

interface CentralExecutionController {
    fun execute(request: ExecutionRequest, approved: Boolean = false): ExecutionResult
}

class AndroidExecutionController(private val activity: Activity) : CentralExecutionController {
    private val registry = CommandRegistry()

    override fun execute(request: ExecutionRequest, approved: Boolean): ExecutionResult {
        val definition = registry.find(request.commandId)
            ?: return ExecutionResult(ExecutionStatus.UNSUPPORTED, "Command is no longer available.", "Not executed")
        if (request.action != definition.action || request.target != definition.target || request.risk != definition.risk) {
            return ExecutionResult(ExecutionStatus.FAILED, "The execution request did not match its registered command.", "Not executed")
        }
        if (definition.risk == RiskLevel.SENSITIVE && !approved) {
            return ExecutionResult(
                ExecutionStatus.FAILED,
                "This action needs your explicit approval.",
                "Not executed"
            )
        }

        definition.requiredFeature?.let { feature ->
            if (!activity.packageManager.hasSystemFeature(feature)) {
                return ExecutionResult(ExecutionStatus.UNSUPPORTED, "This device does not have a flashlight.", "Unavailable")
            }
        }
        definition.requiredPermission?.let { permission ->
            if (activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                return ExecutionResult(ExecutionStatus.NEEDS_PERMISSION, "Camera permission is needed to control the flashlight.", "Not executed")
            }
        }

        return try {
            when (request.action) {
                ActionType.OPEN_APP -> openApp(request.target)
                ActionType.OPEN_WIFI_SETTINGS -> openSystemSettings(Settings.ACTION_WIFI_SETTINGS, request.target)
                ActionType.OPEN_BLUETOOTH_SETTINGS -> openSystemSettings(Settings.ACTION_BLUETOOTH_SETTINGS, request.target)
                ActionType.OPEN_SOUND_SETTINGS -> openSystemSettings(Settings.ACTION_SOUND_SETTINGS, request.target)
                ActionType.OPEN_DOWNLOADS -> openDownloads()
                ActionType.FIND_PDF -> findPdf()
                ActionType.SHOW_BATTERY -> batteryInfo()
                ActionType.SHOW_DATE_TIME -> dateTime()
                ActionType.SHOW_DEVICE_INFO -> deviceInfo()
                ActionType.SET_TIMER -> setTimer(request)
                ActionType.TORCH_ON -> setTorch(true)
                ActionType.TORCH_OFF -> setTorch(false)
            }
        } catch (_: ActivityNotFoundException) {
            ExecutionResult(ExecutionStatus.UNSUPPORTED, "No Android app can handle this request.", "No activity launched")
        } catch (_: SecurityException) {
            ExecutionResult(ExecutionStatus.FAILED, "Android denied this action. Check the required permission.", "Not executed")
        } catch (_: Exception) {
            ExecutionResult(ExecutionStatus.FAILED, "The action failed. No success is reported.", "Failed")
        }
    }

    private fun openApp(target: String): ExecutionResult {
        val intent = when (target) {
            "YouTube" -> activity.packageManager.getLaunchIntentForPackage("com.google.android.youtube")
            "Settings" -> Intent(Settings.ACTION_SETTINGS)
            else -> null
        } ?: return ExecutionResult(
            ExecutionStatus.UNSUPPORTED,
            "$target is not available on this device.",
            "No activity launched"
        )
        if (intent.resolveActivity(activity.packageManager) == null) {
            return ExecutionResult(ExecutionStatus.UNSUPPORTED, "$target cannot be opened on this device.", "No activity launched")
        }
        activity.startActivity(intent)
        return ExecutionResult(ExecutionStatus.REQUEST_ACCEPTED, "Android accepted the request to open $target.", "Launch request accepted")
    }

    private fun openSystemSettings(action: String, target: String): ExecutionResult {
        val intent = Intent(action)
        activity.startActivity(intent)
        return ExecutionResult(
            ExecutionStatus.REQUEST_ACCEPTED,
            "Android accepted the request to open $target.",
            "Settings launch request accepted"
        )
    }

    private fun openDownloads(): ExecutionResult {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        activity.startActivity(intent)
        return ExecutionResult(
            ExecutionStatus.REQUEST_ACCEPTED,
            "Android opened the folder picker. Select Downloads to continue.",
            "Folder picker launched"
        )
    }

    private fun findPdf(): ExecutionResult {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/pdf"
        }
        activity.startActivity(intent)
        return ExecutionResult(
            ExecutionStatus.REQUEST_ACCEPTED,
            "Android opened the PDF picker. Choose a PDF file to continue.",
            "PDF picker launched"
        )
    }

    private fun batteryInfo(): ExecutionResult {
        val battery = activity.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return ExecutionResult(ExecutionStatus.FAILED, "Battery status is unavailable.", "Unavailable")
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) {
            return ExecutionResult(ExecutionStatus.FAILED, "Battery status could not be read.", "Unavailable")
        }
        val percent = level * 100 / scale
        val chargingState = when (battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "charging"
            BatteryManager.BATTERY_STATUS_FULL -> "fully charged"
            else -> if (battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) "connected to power" else "not connected to power"
        }
        val state = "$percent%, $chargingState"
        return ExecutionResult(ExecutionStatus.VERIFIED, "Battery: $state.", state)
    }

    private fun dateTime(): ExecutionResult {
        val value = DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT).format(Date())
        return ExecutionResult(ExecutionStatus.VERIFIED, "Current device date and time: $value.", value)
    }

    private fun deviceInfo(): ExecutionResult {
        val manufacturer = Build.MANUFACTURER.orEmpty().ifBlank { "Unknown manufacturer" }
        val model = Build.MODEL.orEmpty().ifBlank { "Unknown model" }
        val value = "$manufacturer $model, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        return ExecutionResult(ExecutionStatus.VERIFIED, value, value)
    }

    private fun setTimer(request: ExecutionRequest): ExecutionResult {
        val durationSeconds = request.parameters["duration_seconds"]?.toIntOrNull()
            ?: return ExecutionResult(
                ExecutionStatus.MISSING_PARAMETER,
                "A valid timer duration is required.",
                "Timer not requested"
            )
        if (durationSeconds !in 1..86_400) {
            return ExecutionResult(
                ExecutionStatus.FAILED,
                "Timer duration must be from 1 second to 24 hours.",
                "Timer not requested"
            )
        }
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, durationSeconds)
            putExtra(AlarmClock.EXTRA_MESSAGE, "Project X1 timer")
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        }
        activity.startActivity(intent)
        return ExecutionResult(
            ExecutionStatus.REQUEST_ACCEPTED,
            "Android accepted the timer request. Check the Clock app to confirm it was set.",
            "Timer handoff accepted; final alarm state not verified"
        )
    }

    private fun setTorch(enabled: Boolean): ExecutionResult {
        val cameraManager = activity.getSystemService(CameraManager::class.java)
        val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
            cameraManager.getCameraCharacteristics(id)
                .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return ExecutionResult(ExecutionStatus.UNSUPPORTED, "No flashlight camera is available.", "Unavailable")
        cameraManager.setTorchMode(cameraId, enabled)
        return ExecutionResult(
            ExecutionStatus.REQUEST_ACCEPTED,
            if (enabled) "Android accepted the request to turn on the flashlight." else "Android accepted the request to turn off the flashlight.",
            if (enabled) "Torch-on request accepted" else "Torch-off request accepted"
        )
    }
}
