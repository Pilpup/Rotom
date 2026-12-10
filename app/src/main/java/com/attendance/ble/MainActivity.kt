package com.attendance.ble

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import android.widget.Toast
import com.attendance.ble.shell.AppNavigation
import com.college.core.model.DefaultProfilePalette
import com.college.core.model.SessionState
import com.college.core.network.SessionManager
import com.college.core.ui.components.AnimatedProfileBackground
import com.college.core.ui.components.BackgroundEngine
import com.college.core.ui.components.FrostedBackdropController
import com.college.core.ui.components.LocalBackgroundEngine
import com.college.core.ui.components.LocalFrostedBackdropController
import com.college.core.ui.components.LocalProfilePalette
import com.college.core.ui.theme.AppTheme
import com.college.core.ui.theme.CollegeAppTheme
import com.college.feature.attendance.AttendanceScreenCallbacks
import com.college.feature.attendance.ble.BleAdvertiser
import com.college.feature.attendance.ble.BleConstants
import com.college.feature.attendance.ble.BleScanner
import com.college.feature.attendance.viewmodel.AttendanceViewModel

// Host activity managing window configuration, BLE radio bridging, and runtime permissions
class MainActivity : ComponentActivity() {

    private val attendanceViewModelDelegate = viewModels<AttendanceViewModel>()
    private var attendanceCallbacksBound = false

    private fun getOrBindAttendanceViewModel(): AttendanceViewModel {
        val vm = attendanceViewModelDelegate.value
        if (!attendanceCallbacksBound) {
            attendanceCallbacksBound = true
            vm.onStartBroadcasting = { token, txPower ->
                bleAdvertiser.startBroadcasting(
                    selectedAdvMode = vm.teacherAdvMode,
                    selectedTxPower = txPower,
                    broadcastToken = token
                )
            }
            vm.onStopBroadcasting = {
                bleAdvertiser.stopBroadcasting()
            }
            // Countdown updates swap the beacon payload WITHOUT a stop/start cycle
            // (AdvertisingSet on API 26+) — the legacy restart path silently killed
            // beacons in the field during the 12 s re-emit storm.
            vm.onUpdateBroadcasting = { token ->
                bleAdvertiser.updatePayload(token)
            }
            vm.onStartScanning = {
                bleScanner.startScanning()
            }
            vm.onStopScanning = {
                bleScanner.stopScanning()
            }
            // R11-C (review §2.1): scan density so the idle listening phases run
            // BALANCED and only the peer discovery window demands LOW_LATENCY.
            vm.onSwitchScanLatency = { lowLatency ->
                bleScanner.setScanLatency(lowLatency)
            }
        }
        return vm
    }

    private val bleAdvertiser by lazy {
        BleAdvertiser(this) { _ -> }
    }

    private val bleScanner by lazy {
        BleScanner(
            context = this,
            onScanningChanged = { active ->
                // Scan-liveness feedback: onScanFailed (e.g. Android's
                // 5-scans/30s throttle) must be visible to the ViewModel — the
                // listening watchdog times its restarts against real state.
                if (attendanceViewModelDelegate.isInitialized()) {
                    attendanceViewModelDelegate.value.onBleScanStateChanged(active)
                }
            },
            onPacketReceived = { rssi, _, messageText ->
                if (attendanceViewModelDelegate.isInitialized()) {
                    attendanceViewModelDelegate.value.onPacketReceived(rssi, messageText)
                }
            }
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        // RotomApplication warms ServerConfigManager, DeviceCacheStore, NetworkClient, and
        // SessionManager on Dispatchers.IO; keep idempotent async trigger for direct Activity launches.
        com.college.core.network.SessionManager.default.initAsync(applicationContext)

        setContent {
            val context = androidx.compose.ui.platform.LocalContext.current

            val bluetoothManager = remember(context) {
                // Null on Bluetooth-less devices — never hard-cast, or
                // getSystemService returns null and composition crashes.
                context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            }

            // R8 (review §1.7.5): the launcher callbacks used to be literal
            // `{}` — granted/denied permission results and Bluetooth-enable
            // results were discarded, so denied BLE/camera/mic access failed
            // with zero feedback. The pending action is retained and replayed
            // on success; a denial shows an explicit rationale instead of
            // silently doing nothing.
            val permissionRationale =
                "Bluetooth, location and camera permissions are required for attendance. Enable them in Settings."
            val pendingAction = remember { mutableStateOf<(() -> Unit)?>(null) }

            val enableBluetoothLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartActivityForResult()
            ) { result ->
                val action = pendingAction.value
                pendingAction.value = null
                // Permissions were granted before this launch, so replaying the
                // action after a successful enable is safe
                if (result.resultCode == android.app.Activity.RESULT_OK) {
                    action?.invoke()
                }
            }

            val permissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestMultiplePermissions()
            ) { grants ->
                val action = pendingAction.value
                pendingAction.value = null
                if (grants.values.all { it }) {
                    // Replay through the SAME adapter gate as the normal path —
                    // invoking directly would let an adapter-off device attempt
                    // a scan/broadcast that can never succeed. A SecurityException
                    // cannot legitimately occur right after a fresh grant; we
                    // toast instead of re-launching the same request (loop guard).
                    try {
                        if (bluetoothManager?.adapter?.isEnabled == false) {
                            pendingAction.value = action
                            val enableBtIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                            enableBluetoothLauncher.launch(enableBtIntent)
                        } else {
                            action?.invoke()
                        }
                    } catch (_: SecurityException) {
                        Toast.makeText(context, permissionRationale, Toast.LENGTH_LONG).show()
                    }
                } else {
                    Toast.makeText(context, permissionRationale, Toast.LENGTH_LONG).show()
                }
            }

            // Checks runtime permissions and bluetooth state before executing action
            val checkAndExecute: (Array<String>, () -> Unit) -> Unit = remember(context, bluetoothManager, permissionLauncher, enableBluetoothLauncher) {
                { requiredPermissions, action ->
                    val hasPermissions = requiredPermissions.all { perm ->
                        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
                    }
                    if (!hasPermissions) {
                        pendingAction.value = action
                        permissionLauncher.launch(requiredPermissions)
                    } else {
                        try {
                            if (bluetoothManager?.adapter?.isEnabled == false) {
                                pendingAction.value = action
                                val enableBtIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                                enableBluetoothLauncher.launch(enableBtIntent)
                            } else {
                                action()
                            }
                        } catch (_: SecurityException) {
                            pendingAction.value = action
                            permissionLauncher.launch(requiredPermissions)
                        }
                    }
                }
            }

            // Attendance feature callbacks for BLE radio, session lifecycle, and CSV export
            val shellCallbacks = remember(checkAndExecute) {
                AttendanceScreenCallbacks(
                    onStartTeacherSession = {
                        checkAndExecute(BleConstants.teacherPermissions) {
                            getOrBindAttendanceViewModel().startTeacherSession()
                        }
                    },
                    onShareAttendance = {
                        val vm = getOrBindAttendanceViewModel()
                        shareFile(
                            content = vm.generateCsvReport(),
                            fileName = "attendance_${vm.sessionId.lowercase().ifBlank { "session" }}.csv",
                            mimeType = "text/csv",
                            subject = "Attendance - Session ${vm.sessionId}",
                            chooserTitle = "Export Attendance CSV"
                        )
                    },
                    onShareSavedList = {
                        val vm = getOrBindAttendanceViewModel()
                        val list = vm.activeSavedStudentList
                        if (list != null) {
                            val safeName = list.name.lowercase()
                                .replace(Regex("[^a-z0-9]+"), "_")
                                .trim('_')
                                .ifBlank { "student_list" }
                            shareFile(
                                content = vm.generateSavedListCsvReport(),
                                fileName = "$safeName.csv",
                                mimeType = "text/csv",
                                subject = list.name,
                                chooserTitle = "Export List CSV"
                            )
                        }
                    },
                    onResetSession = {
                        getOrBindAttendanceViewModel().resetSession()
                    },
                    onStartStudentScanning = {
                        checkAndExecute(BleConstants.studentPermissions) {
                            getOrBindAttendanceViewModel().startStudentScanning()
                        }
                    },
                    onStopStudentScanning = {
                        if (attendanceViewModelDelegate.isInitialized()) {
                            attendanceViewModelDelegate.value.stopStudentScanning()
                        }
                    },
                    onUpdateRollNumber = { roll ->
                        getOrBindAttendanceViewModel().updateRollNumber(roll)
                    },
                    onRequestPermissions = {
                        permissionLauncher.launch(BleConstants.studentPermissions)
                    }
                )
            }

            CollegeAppTheme {
                // One background instance for the whole app: animation state
                // and tilt smoothing live here, so navigating never resets it.
                val sessionState by SessionManager.default.state.collectAsState()
                ReportDrawnWhen { sessionState !is SessionState.Loading }
                val palette = (sessionState as? SessionState.Authenticated)?.user?.profilePalette
                    ?: DefaultProfilePalette
                val backgroundEngine = remember { BackgroundEngine() }
                val frostedBackdropController = remember { FrostedBackdropController() }
                CompositionLocalProvider(
                    LocalProfilePalette provides palette,
                    LocalBackgroundEngine provides backgroundEngine,
                    LocalFrostedBackdropController provides frostedBackdropController
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        AnimatedProfileBackground(
                            palette = palette,
                            engine = backgroundEngine,
                            drive = true
                        )
                        Surface(
                            modifier = Modifier
                                .fillMaxSize()
                                .imePadding(),
                            color = Color.Transparent
                        ) {
                            AppNavigation(
                                getAttendanceViewModel = ::getOrBindAttendanceViewModel,
                                isAttendanceViewModelInitialized = { attendanceViewModelDelegate.isInitialized() },
                                callbacks = shellCallbacks
                            )
                        }

                        // Soft ambient-occlusion edge fades behind system status & navigation bars
                        // sized during draw/layout without composition inset reads.
                        val themeColors = AppTheme.colors
                        val statusInsets = WindowInsets.statusBars
                        val navInsets = WindowInsets.navigationBars
                        val edgeColor = if (themeColors.isDark) Color.Black else themeColors.background
                        val isDarkTheme = themeColors.isDark

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .drawWithCache {
                                    val topH = (statusInsets.getTop(this).toFloat() + 24.dp.toPx()).coerceAtLeast(1f)
                                    val botH = (navInsets.getBottom(this).toFloat() + 48.dp.toPx()).coerceAtLeast(1f)
                                    val botTop = (size.height - botH).coerceAtLeast(0f)
                                    val topBrush = Brush.verticalGradient(
                                        0.00f to edgeColor.copy(alpha = if (isDarkTheme) 0.42f else 0.34f),
                                        0.55f to edgeColor.copy(alpha = if (isDarkTheme) 0.14f else 0.10f),
                                        1.00f to Color.Transparent,
                                        startY = 0f,
                                        endY = topH
                                    )
                                    val bottomBrush = Brush.verticalGradient(
                                        0.00f to Color.Transparent,
                                        0.28f to edgeColor.copy(alpha = if (isDarkTheme) 0.08f else 0.06f),
                                        0.56f to edgeColor.copy(alpha = if (isDarkTheme) 0.30f else 0.22f),
                                        0.80f to edgeColor.copy(alpha = if (isDarkTheme) 0.58f else 0.44f),
                                        1.00f to edgeColor.copy(alpha = if (isDarkTheme) 0.78f else 0.62f),
                                        startY = botTop,
                                        endY = size.height
                                    )
                                    onDrawBehind {
                                        drawRect(brush = topBrush, size = Size(size.width, topH))
                                        drawRect(
                                            brush = bottomBrush,
                                            topLeft = Offset(0f, botTop),
                                            size = Size(size.width, botH)
                                        )
                                    }
                                }
                        )
                    }
                }
            }
        }
    }

    // Exports generated CSV or JSON archive reports via FileProvider
    private fun shareFile(
        content: String,
        fileName: String,
        mimeType: String = "text/csv",
        subject: String,
        chooserTitle: String
    ) {
        try {
            val exportDir = java.io.File(cacheDir, "exports").apply { mkdirs() }
            val file = java.io.File(exportDir, fileName)
            file.writeText(content)

            val uri = androidx.core.content.FileProvider.getUriForFile(
                this,
                "$packageName.fileprovider",
                file
            )

            val sendIntent = Intent().apply {
                action = Intent.ACTION_SEND
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, subject)
                type = mimeType
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val shareIntent = Intent.createChooser(sendIntent, chooserTitle)
            startActivity(shareIntent)
        } catch (_: Exception) {
            // Fallback: share content directly when file/URI export is unavailable.
            val fallbackIntent = Intent().apply {
                action = Intent.ACTION_SEND
                putExtra(Intent.EXTRA_TEXT, content)
                putExtra(Intent.EXTRA_SUBJECT, subject)
                type = "text/plain"
            }
            startActivity(Intent.createChooser(fallbackIntent, chooserTitle))
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        bleAdvertiser.stopBroadcasting()
        bleScanner.stopScanning()
    }
}
