// Attendance ViewModel
package com.college.feature.attendance.viewmodel

import android.app.Application
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.os.CountDownTimer
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.college.core.model.SessionState
import com.college.core.network.DeviceCacheStore
import com.college.core.network.NetworkResult
import com.college.core.network.SessionManager
import com.college.core.network.SharedJson
import com.college.core.network.repository.AuthRepository
import com.college.core.network.safeApiCall
import com.college.core.network.model.RegisterRequest
import com.college.feature.attendance.network.AttendanceApiClient
import com.college.feature.attendance.network.AttendanceRecordItem
import com.college.feature.attendance.network.AttendanceSessionResponse
import com.college.feature.attendance.network.CourseResponse
import com.college.feature.attendance.network.FlaggedMismatchItem
import com.college.feature.attendance.network.FlaggedPairItem
import com.college.feature.attendance.network.ManualSessionCreateRequest
import com.college.feature.attendance.network.MeshAuditRunRequest
import com.college.feature.attendance.network.RecordOverrideRequest
import com.college.feature.attendance.network.ChecklistMarkState
import com.college.feature.attendance.network.RosterStudentItem
import com.college.feature.attendance.network.SavedStudentList
import com.college.feature.attendance.network.SessionCreateRequest
import com.college.feature.attendance.network.SessionJoinRequest
import com.college.feature.attendance.network.StudentHeatmapResponse
import com.college.feature.attendance.network.SubmitNeighborsRequest
import com.college.feature.attendance.network.TeacherStudentSummaryItem
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

private const val DEFAULT_RSSI_CUTOFF = -86

// Student Phase
enum class StudentPhase {
    STANDBY,
    LISTENING_FOR_TEACHER,
    PROBING_NEIGHBORS,
    DISCOVERY_COMPLETE,
    WAITING_FOR_AUDIT,
    VERIFIED_PRESENT,
    UNVERIFIED_FLAGGED
}

// Teacher View Mode
enum class TeacherViewMode {
    MENU,
    TAKE_ATTENDANCE,
    OLDER_SESSIONS,
    STUDENTS
}

// Student Sort
enum class TeacherStudentSortOption(val label: String) {
    ROLL_ASC("Roll No."),
    ATTENDANCE_DESC("Highest %"),
    ATTENDANCE_ASC("Lowest %"),
    NAME_ASC("Name (A–Z)")
}

// Student Sorting — falls back to BLE ID when roll number is blank
internal fun sortTeacherStudents(
    students: List<TeacherStudentSummaryItem>,
    sortOption: TeacherStudentSortOption
): List<TeacherStudentSummaryItem> {
    fun rollCompare(a: TeacherStudentSummaryItem, b: TeacherStudentSummaryItem): Int {
        val rA = a.rollNumber?.takeIf { it.isNotBlank() } ?: a.bleDeviceId
        val rB = b.rollNumber?.takeIf { it.isNotBlank() } ?: b.bleDeviceId
        val dA = rA.filter { it.isDigit() }.toLongOrNull()
        val dB = rB.filter { it.isDigit() }.toLongOrNull()
        return if (dA != null && dB != null && dA != dB) dA.compareTo(dB)
        else rA.compareTo(rB, ignoreCase = true)
    }

    return when (sortOption) {
        TeacherStudentSortOption.ROLL_ASC -> students.sortedWith { a, b -> rollCompare(a, b) }
        TeacherStudentSortOption.NAME_ASC -> students.sortedWith { a, b ->
            val cmp = a.name.compareTo(b.name, ignoreCase = true)
            if (cmp != 0) cmp else rollCompare(a, b)
        }
        TeacherStudentSortOption.ATTENDANCE_DESC -> students.sortedWith { a, b ->
            val pA = a.attendancePercentage ?: -1.0
            val pB = b.attendancePercentage ?: -1.0
            val cmp = pB.compareTo(pA)
            if (cmp != 0) cmp else rollCompare(a, b)
        }
        TeacherStudentSortOption.ATTENDANCE_ASC -> students.sortedWith { a, b ->
            val pA = a.attendancePercentage ?: Double.MAX_VALUE
            val pB = b.attendancePercentage ?: Double.MAX_VALUE
            val cmp = pA.compareTo(pB)
            if (cmp != 0) cmp else rollCompare(a, b)
        }
    }
}

private val savedListsGson get() = SharedJson.gson

// Saved Lists Encode
internal fun encodeSavedStudentLists(lists: List<SavedStudentList>): String =
    savedListsGson.toJson(lists.toTypedArray(), Array<SavedStudentList>::class.java)

// Saved Lists Decode — defaults null arrays so legacy JSON payloads load safely
internal fun decodeSavedStudentLists(rawJson: String?): List<SavedStudentList> {
    if (rawJson.isNullOrBlank()) return emptyList()
    return try {
        savedListsGson.fromJson(rawJson, Array<SavedStudentList>::class.java)
            ?.map { list ->
                list.copy(
                    checkedStudentIds = list.checkedStudentIds.orEmpty(),
                    markedStudentIds = list.markedStudentIds.orEmpty(),
                    columns = list.columns?.map { col ->
                        col.copy(
                            tickedIds = col.tickedIds.orEmpty(),
                            markedIds = col.markedIds.orEmpty()
                        )
                    }
                )
            }
            .orEmpty()
    } catch (_: Exception) {
        emptyList()
    }
}

// List Tick Toggle
internal fun toggleSavedListTick(
    list: SavedStudentList,
    studentId: String
): SavedStudentList {
    val ticked = list.checkedIdSet().toMutableSet()
    val marked = list.markedIdSet().toMutableSet()
    when (list.stateFor(studentId).next()) {
        ChecklistMarkState.TICKED -> {
            ticked.add(studentId)
            marked.remove(studentId)
        }
        ChecklistMarkState.MARKED -> {
            ticked.remove(studentId)
            marked.add(studentId)
        }
        ChecklistMarkState.UNMARKED -> {
            ticked.remove(studentId)
            marked.remove(studentId)
        }
    }
    return list.copy(
        checkedStudentIds = ticked.toList(),
        markedStudentIds = marked.toList()
    )
}

// Column Tick Toggle
internal fun toggleSavedListColumnTick(
    list: SavedStudentList,
    columnId: String,
    studentId: String
): SavedStudentList {
    val cols = list.effectiveColumns().map { col ->
        if (col.id != columnId) {
            col
        } else {
            val ticked = col.tickedIdSet().toMutableSet()
            val marked = col.markedIdSet().toMutableSet()
            when (col.stateFor(studentId).next()) {
                ChecklistMarkState.TICKED -> {
                    ticked.add(studentId)
                    marked.remove(studentId)
                }
                ChecklistMarkState.MARKED -> {
                    ticked.remove(studentId)
                    marked.add(studentId)
                }
                ChecklistMarkState.UNMARKED -> {
                    ticked.remove(studentId)
                    marked.remove(studentId)
                }
            }
            col.copy(tickedIds = ticked.toList(), markedIds = marked.toList())
        }
    }
    return list.copy(columns = cols)
}

// Combined List Builder — clears courseId when source lists belong to different courses
internal fun buildCombinedSavedStudentList(
    id: String,
    name: String,
    firstList: SavedStudentList,
    secondList: SavedStudentList,
    columnIdGenerator: () -> String = { UUID.randomUUID().toString() }
): SavedStudentList {
    val combinedColumns = (firstList.effectiveColumns() + secondList.effectiveColumns()).map { col ->
        col.copy(
            id = columnIdGenerator(),
            tickedIds = col.tickedIds.orEmpty(),
            markedIds = col.markedIds.orEmpty()
        )
    }
    val combinedSubject = listOfNotNull(
        firstList.subjectName?.trim()?.takeIf { it.isNotBlank() },
        secondList.subjectName?.trim()?.takeIf { it.isNotBlank() }
    ).distinct().joinToString(" & ").takeIf { it.isNotBlank() }
    val combinedCourseId = if (firstList.courseId != null && firstList.courseId == secondList.courseId) {
        firstList.courseId
    } else {
        null
    }
    return SavedStudentList(
        id = id,
        name = name.trim(),
        program = secondList.program.ifBlank { firstList.program },
        department = secondList.department.ifBlank { firstList.department },
        semester = secondList.semester.ifBlank { firstList.semester },
        subjectName = combinedSubject,
        courseId = combinedCourseId,
        checkedStudentIds = emptyList(),
        markedStudentIds = emptyList(),
        columns = combinedColumns
    )
}

// Attendance ViewModel
class AttendanceViewModel(application: Application) : AndroidViewModel(application) {
    internal val prefs = application.getSharedPreferences("ble_attendance_prefs", Context.MODE_PRIVATE)

    internal val api get() = AttendanceApiClient.service
    internal val authRepo get() = AuthRepository.default

    // Identity State
    val isTeacherMode: Boolean
        get() = SessionManager.default.currentUser?.canTakeAttendance() == true
    val isLoggedIn: Boolean
        get() = SessionManager.default.isLoggedIn

    val defaultLocalId: String = UUID.randomUUID().toString().replace("-", "").take(6).uppercase()
    var currentRollNumber: String by mutableStateOf(defaultLocalId)
    val studentId: String get() = currentRollNumber
    // Short Device ID — deterministic 6-hex key matching backend to reduce birthday collisions
    val studentShortId: String get() = deriveShortDeviceId(canonicalDeviceIdentity())

    // Canonical Identity
    private fun canonicalDeviceIdentity(): String {
        val user = SessionManager.default.currentUser
        return user?.rollNumber?.takeIf { it.isNotBlank() }
            ?: user?.id?.takeIf { it.isNotBlank() }
            ?: currentRollNumber.takeIf { it.isNotBlank() }
            ?: defaultLocalId
    }

    // Short ID Helper
    fun deriveShortDeviceId(canonical: String): String =
        AttendanceBleProtocol.deriveShortDeviceId(canonical, fallback = defaultLocalId)

    var isAuthLoading: Boolean by mutableStateOf(false)
    var authErrorText: String? by mutableStateOf(null)
    var showAuthDialog: Boolean by mutableStateOf(false)

    // Course Selection
    var availableCourses by mutableStateOf<List<CourseResponse>>(emptyList())
    var selectedCourse by mutableStateOf<CourseResponse?>(null)
    var selectedClassType by mutableStateOf("Regular")
    var selectedBatchType by mutableStateOf("Lecture")
    var selectedUnit by mutableStateOf<String?>(null)
    var selectedTopicCovered by mutableStateOf<String?>(null)
    var isLoadingCourses by mutableStateOf(false)

    // Session State
    var isSessionActive by mutableStateOf(false)
    var sessionId by mutableStateOf("----")
    var sessionSalt by mutableStateOf("------")
    var remainingSeconds by mutableIntStateOf(0)
    var teacherPreRollSeconds by mutableIntStateOf(0)
    // Server Schedule — 10s warmup, 22s game, and 8s upload tail
    var gameStartsAtIso: String? by mutableStateOf(null)
    var gameEndsAtIso: String? by mutableStateOf(null)
    private var serverTimeOffsetMs: Long = 0L
    private var uploadJob: Job? = null
    private var postGameFallbackJob: Job? = null
    private var scheduleTickJob: Job? = null
    private var listeningCapJob: Job? = null
    private var teardownJob: Job? = null
    private var eligibleCountJob: Job? = null
    private var eligibleCountDeferred: CompletableDeferred<Int?>? = null
    private var earlyFaceUploadJob: Deferred<Boolean>? = null
    private var studentJoinInProgress: Boolean = false

    // Teacher History
    var teacherViewMode by mutableStateOf(TeacherViewMode.MENU)
    var pastSessions by mutableStateOf<List<AttendanceSessionResponse>>(emptyList())
    var isLoadingHistory by mutableStateOf(false)
    internal var coursesLoadedKey: String? = null
    internal var coursesFetchJob: Job? = null
    internal var lastCoursesFetchKey: String? = null
    internal var lastCoursesFetchAtMs: Long = 0L
    internal var pastSessionsLoadedKey: String? = null
    internal var studentHeatmapLoadedKey: String? = null
    internal var teacherStudentsLoadedKey: String? = null
    internal var teacherStudentsInFlightKey: String? = null
    internal var flaggedFacesJob: Job? = null
    internal var flaggedFacesInFlightId: String? = null
    internal var flaggedFacesLoadedId: String? = null
    internal var teacherHeatmapLoadedKey: String? = null

    // Student Heatmap
    var studentHeatmap by mutableStateOf<StudentHeatmapResponse?>(null)
        internal set
    var isLoadingHeatmap by mutableStateOf(false)
        internal set
    var heatmapError by mutableStateOf<String?>(null)
        internal set
    internal var heatmapFetchJob: Job? = null

    // Roster Browser
    var teacherStudentsProgram by mutableStateOf("")
    var teacherStudentsDepartment by mutableStateOf("")
    var teacherStudentsSemester by mutableStateOf("")
    var teacherStudentsSubjectName by mutableStateOf("")
    var teacherStudentsCourseId by mutableStateOf<String?>(null)
    var showTeacherStudentsRoster by mutableStateOf(false)
    var teacherStudentsList by mutableStateOf<List<TeacherStudentSummaryItem>>(emptyList())
    var isLoadingTeacherStudents by mutableStateOf(false)
    var teacherStudentsError by mutableStateOf<String?>(null)
    var teacherStudentsSortOption by mutableStateOf(TeacherStudentSortOption.ROLL_ASC)
    internal var teacherStudentsJob: Job? = null

    var selectedTeacherStudentForHeatmap by mutableStateOf<TeacherStudentSummaryItem?>(null)
    var teacherStudentHeatmap by mutableStateOf<StudentHeatmapResponse?>(null)
        internal set
    var isLoadingTeacherStudentHeatmap by mutableStateOf(false)
        internal set
    var teacherStudentHeatmapError by mutableStateOf<String?>(null)
        internal set
    internal var teacherStudentHeatmapJob: Job? = null

    var savedStudentLists by mutableStateOf<List<SavedStudentList>>(emptyList())
        internal set
    var activeSavedStudentList by mutableStateOf<SavedStudentList?>(null)
        internal set

    var selectedSessionForDetails by mutableStateOf<AttendanceSessionResponse?>(null)
    var isLoadingSessionDetails by mutableStateOf(false)
    internal var detailFetchJob: Job? = null
    var finalizedSession by mutableStateOf<AttendanceSessionResponse?>(null)

    // Cloud Sync
    var backendSessionId: String? by mutableStateOf(null)
    var finalizedRecords by mutableStateOf<List<AttendanceRecordItem>>(emptyList())
    var flaggedPairs by mutableStateOf<List<FlaggedPairItem>>(emptyList())
        internal set
    var flaggedMismatches by mutableStateOf<List<FlaggedMismatchItem>>(emptyList())
        internal set
    var isCloudSyncing: Boolean by mutableStateOf(false)
    var isCancelling: Boolean by mutableStateOf(false)
    var cloudStatusMessage: String? by mutableStateOf(null)
    var studentStatusMessage: String? by mutableStateOf(null)

    // Manual Attendance
    var isManualMode by mutableStateOf(false)
    var manualSelectedDatesIso by mutableStateOf(listOf(todayIsoDate()))
    var manualRoster by mutableStateOf<List<RosterStudentItem>>(emptyList())
    var manualPresentIds by mutableStateOf<Set<String>>(emptySet())
    var isLoadingManualRoster by mutableStateOf(false)
    var isSavingManual by mutableStateOf(false)
    var manualErrorMessage: String? by mutableStateOf(null)

    // Date Helper
    private fun todayIsoDate(): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())

    // Class Semester — parsed integer drives beacon tag and server eligibility gate
    private fun selectedClassSemester(): Int? =
        selectedCourse?.semester?.filter { it.isDigit() }?.toIntOrNull()

    // Teacher Beacon — encodes token, salt, and optional semester without countdown churn
    val currentBroadcastToken: String
        get() = if (isSessionActive) {
            AttendanceBleProtocol.buildTeacherBeacon(sessionId, sessionSalt, selectedClassSemester())
        } else "IDLE"

    // Session Constants
    companion object {
        // Wall Clock — 10s warmup pre-roll plus 30s active timer
        const val TEACHER_PREROLL_SECONDS_DEFAULT = 10
        const val TEACHER_ACTIVE_SECONDS_DEFAULT = 30
        const val TEACHER_TOTAL_SECONDS_DEFAULT = TEACHER_PREROLL_SECONDS_DEFAULT + TEACHER_ACTIVE_SECONDS_DEFAULT

        // Latch Delay — skips arbitration delay when at most one eligible session exists
        internal fun computeLatchDelayMs(eligibleCount: Int?, fallbackWindowMs: Long = 1_500L): Long =
            if (eligibleCount != null && eligibleCount <= 1) 0L else fallbackWindowMs

        // Tick Mapping
        internal fun computeTeacherTickState(millisUntilFinished: Long): Pair<Int, Int> {
            val activeMs = TEACHER_ACTIVE_SECONDS_DEFAULT * 1000L
            return if (millisUntilFinished > activeMs) {
                val warmupMs = millisUntilFinished - activeMs
                val pre = ((warmupMs + 999L) / 1000L).toInt().coerceIn(1, TEACHER_PREROLL_SECONDS_DEFAULT)
                pre to TEACHER_ACTIVE_SECONDS_DEFAULT
            } else {
                val rem = ((millisUntilFinished + 999L) / 1000L).toInt().coerceIn(0, TEACHER_ACTIVE_SECONDS_DEFAULT)
                0 to rem
            }
        }
    }

    // Radio Config
    val teacherAdvMode = AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY
    val teacherTxPower = AdvertiseSettings.ADVERTISE_TX_POWER_HIGH

    // Peer Discovery
    var studentPhase by mutableStateOf(StudentPhase.STANDBY)
    var detectedSessionId by mutableStateOf("----")
    var detectedSessionSalt by mutableStateOf("------")
    private val rawDiscoveredPeers = java.util.concurrent.ConcurrentHashMap<String, PeerData>()

    var chimpChallengeFailed by mutableStateOf(false)
        private set
    var chimpScore: Int? by mutableStateOf(null)
        private set
    var isChimpChallengeActive by mutableStateOf(false)
        private set
    // RSSI Floor — server-tuned cutoff clamped to [-88, -84] dBm
    private var activeRssiCutoff by mutableIntStateOf(DEFAULT_RSSI_CUTOFF)
    // Deferred Verdict — holds audit UI transition until cognitive round ends
    private var deferredStudentPhase: StudentPhase? = null
    private var deferredStudentStatusMessage: String? = null
    private var deferredStopScanning: Boolean = false
    private var deferredStopBroadcasting: Boolean = false
    private var deferredStartScanning: Boolean = false

    val hasLocalDefenseFailed: Boolean
        get() = faceProxyDetected || chimpChallengeFailed

    var capturedFaceBase64 by mutableStateOf<String?>(null)
    var capturedFaceBytes by mutableStateOf<ByteArray?>(null)
    var capturedBackupFaceBase64 by mutableStateOf<String?>(null)
    var earlyFaceVerified by mutableStateOf(false)
        private set

    // Challenge Lifecycle — flushes deferred verdict once round finishes
    fun updateChimpChallengeActive(active: Boolean) {
        isChimpChallengeActive = active
        if (!active) {
            val phase = deferredStudentPhase
            if (phase != null) {
                deferredStudentPhase = null
                val msg = deferredStudentStatusMessage
                deferredStudentStatusMessage = null
                val stopScan = deferredStopScanning
                val stopBcast = deferredStopBroadcasting
                val startScan = deferredStartScanning
                deferredStopScanning = false; deferredStopBroadcasting = false; deferredStartScanning = false
                studentStatusMessage = msg ?: studentStatusMessage
                studentPhase = phase
                if (stopScan) onStopScanning?.invoke()
                if (stopBcast) onStopBroadcasting?.invoke()
                if (startScan) onStartScanning?.invoke()
            }
        }
    }

    // Phase Transition — parks audit/verdict outcomes while cognitive challenge is active
    private fun applyOrDeferStudentPhase(
        phase: StudentPhase,
        msg: String?,
        stopScan: Boolean = false,
        stopBcast: Boolean = false,
        startScan: Boolean = false
    ) {
        if (isChimpChallengeActive) {
            deferredStudentPhase = phase
            deferredStudentStatusMessage = msg
            deferredStopScanning = stopScan
            deferredStopBroadcasting = stopBcast
            deferredStartScanning = startScan
        } else {
            if (msg != null) studentStatusMessage = msg
            studentPhase = phase
            if (stopScan) onStopScanning?.invoke()
            if (stopBcast) onStopBroadcasting?.invoke()
            if (startScan) onStartScanning?.invoke()
        }
    }

    // Challenge Score — enforces 15-point pass gate matching backend
    fun recordChimpChallengeScore(score: Int) {
        chimpScore = score
        chimpChallengeFailed = score < 15
        if (chimpChallengeFailed) {
            studentStatusMessage = "Cognitive challenge failed: score $score < 15"
        }
    }

    // Face Capture — triggers upload immediately if game window already ended
    fun recordFaceCapture(faceB64: String, faceBytes: ByteArray? = null, backupFaceB64: String? = null) {
        capturedFaceBase64 = faceB64
        capturedFaceBytes = faceBytes
        capturedBackupFaceBase64 = backupFaceB64
        maybeTriggerPostGameUpload()
    }

    // Post-Game Upload — runs single upload once server game-end time passes
    @Volatile private var postGameUploadTriggered = false
    private fun maybeTriggerPostGameUpload() {
        if (postGameUploadTriggered) return
        val ge = gameEndsMs() ?: return
        if (serverNowMs() < ge) return
        postGameUploadTriggered = true
        scheduleOneShotUpload()
    }

    // Anti-Proxy State
    var faceProxyDetected by mutableStateOf(false)
        private set
    var auditedRecord by mutableStateOf<AttendanceRecordItem?>(null)
        private set
    private var auditPollingJob: Job? = null
    private var finalizedRefreshJob: Job? = null
    // Results Epoch — invalidates in-flight finalize and refresh writes after clear
    private var teacherResultsEpoch = 0
    // Deferred Finalize — queues finalize when stop occurs during active sync
    private var pendingFinalizeAfterSync = false

    // Air Verdict Queue — serializes sequential BLE verdict broadcasts without overlap
    private data class AirVerdictBatch(val ids: List<String>, val rounds: Int)
    private val airVerdictQueue = Channel<AirVerdictBatch>(Channel.UNLIMITED)
    private var airVerdictConsumerJob: Job? = null

    // Verdict Consumer
    private fun ensureAirVerdictConsumer() {
        if (airVerdictConsumerJob?.isActive == true) return
        airVerdictConsumerJob = viewModelScope.launch(Dispatchers.Default) {
            for (batch in airVerdictQueue) {
                repeat(batch.rounds) {
                    if (!isActive) return@launch
                    for (id in batch.ids) {
                        if (!isActive) return@launch
                        withContext(Dispatchers.Main) {
                            onStartBroadcasting?.invoke("\\$id", teacherTxPower)
                        }
                        delay(350L)
                    }
                }
                withContext(Dispatchers.Main) {
                    onStopBroadcasting?.invoke()
                }
            }
        }
    }

    // Enqueue Verdicts
    private fun enqueueAirVerdicts(ids: List<String>, rounds: Int) {
        val clean = ids.filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return
        ensureAirVerdictConsumer()
        airVerdictQueue.trySend(AirVerdictBatch(clean, rounds))
    }

    // Stop Verdicts
    private fun stopAirVerdicts() {
        airVerdictConsumerJob?.cancel()
        airVerdictConsumerJob = null
        while (airVerdictQueue.tryReceive().isSuccess) {}
        onStopBroadcasting?.invoke()
    }

    // Probing WakeLock — keeps CPU awake during pocketed discovery, capped at 105s safety timeout
    private val powerManager =
        application.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private var probingWakeLock: PowerManager.WakeLock? = null

    // Acquire WakeLock — 105s timeout prevents permanent lock if process crashes
    @Suppress("WakelockTimeout")
    private fun acquireProbingWakeLock() {
        val pm = powerManager ?: return
        if (probingWakeLock?.isHeld == true) return
        val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "attendance:peer_probe")
        lock.acquire(105_000L)
        probingWakeLock = lock
    }

    // Release WakeLock
    private fun releaseProbingWakeLock() {
        probingWakeLock?.takeIf { it.isHeld }?.release()
        probingWakeLock = null
    }

    // Status Check — accepts legacy VERIFIED_PRESENT alongside VERIFIED
    private fun isVerified(status: String?): Boolean =
        status == "VERIFIED" || status == "VERIFIED_PRESENT"

    // Radio Callbacks
    var onStartBroadcasting: ((token: String, txPower: Int) -> Unit)? = null
    var onStopBroadcasting: (() -> Unit)? = null
    var onStartScanning: (() -> Unit)? = null
    var onStopScanning: (() -> Unit)? = null

    // Beacon Update — swaps advertised bytes in place because restart churn killed beacons
    var onUpdateBroadcasting: ((token: String) -> Unit)? = null

    // Scan Latency — switches scanner mode without triggering implicit restarts
    var onSwitchScanLatency: ((lowLatency: Boolean) -> Unit)? = null

    // Scan State Hook — kept for host scanner callback
    fun onBleScanStateChanged(active: Boolean) {}

    var studentDiscoverySecondsRemaining by mutableIntStateOf(0)
    private var teacherTimer: CountDownTimer? = null

    // Session Init — waits for Keystore restore before reading prefs or loading teacher caches
    init {
        SessionManager.default.initAsync(application.applicationContext)
        viewModelScope.launch {
            val resolved = SessionManager.default.state.first { it !is SessionState.Loading }
            val prefsRoll = withContext(Dispatchers.IO) {
                prefs.getString("roll_number", defaultLocalId)
            }
            currentRollNumber = SessionManager.default.currentUser?.rollNumber
                ?: prefsRoll
                ?: defaultLocalId
            hydrateSessionFromLegacyPrefs()
            var lastCourseInitUserId: String? = null
            if (resolved is SessionState.Authenticated && isTeacherMode) {
                val savedLists = withContext(Dispatchers.IO) {
                    decodeSavedStudentLists(prefs.getString(savedListsPrefsKey(), null))
                }
                if (savedStudentLists.isEmpty() && savedLists.isNotEmpty()) {
                    savedStudentLists = savedLists
                }
                hydrateAcademicCachesFromDisk()
                lastCourseInitUserId = resolved.user.id
                loadCourses()
            }
            SessionManager.default.state.collect { state ->
                if (state is SessionState.Authenticated) {
                    val rollFromPrefs = withContext(Dispatchers.IO) {
                        prefs.getString("roll_number", defaultLocalId)
                    }
                    currentRollNumber = state.user.rollNumber
                        ?: rollFromPrefs
                        ?: defaultLocalId
                    if (isTeacherMode && lastCourseInitUserId != state.user.id) {
                        lastCourseInitUserId = state.user.id
                        hydrateAcademicCachesFromDisk()
                        loadCourses()
                    }
                } else if (state !is SessionState.Loading) {
                    lastCourseInitUserId = null
                }
            }
        }
    }

    // Session Reset — guards against overlapping cancel calls and clears cached history
    fun resetSession() {
        if (isCancelling) return
        val sessId = backendSessionId
        val tokenId = sessionId
        val wasSessionActive = isSessionActive
        pendingFinalizeAfterSync = false
        closeManualAttendance()
        stopTeacherSession()
        stopAirVerdicts()
        pastSessions = pastSessions.filter {
            (sessId == null || it.id != sessId) && (tokenId == "----" || it.sessionToken != tokenId)
        }
        DeviceCacheStore.default.writeAsync(DeviceCacheStore.termScopedKey("past_sessions"), pastSessions)

        if (wasSessionActive && SessionManager.default.isLoggedIn && sessId != null) {
            isCancelling = true
            cloudStatusMessage = null
            viewModelScope.launch(Dispatchers.IO) {
                safeApiCall { api.cancelSession(sessId) }
                withContext(Dispatchers.Main) {
                    isCancelling = false
                    backendSessionId = null
                    finalizedRecords = emptyList()
                    finalizedSession = null
                    cloudStatusMessage = null
                }
            }
        } else {
            backendSessionId = null
            finalizedRecords = emptyList()
            finalizedSession = null
            cloudStatusMessage = null
        }
    }

    // Clear Results — bumps epoch so late finalize responses cannot repopulate state
    fun clearTeacherResults() {
        teacherResultsEpoch++
        closeManualAttendance()
        finalizedRefreshJob?.cancel()
        finalizedRefreshJob = null
        finalizedRecords = emptyList()
        flaggedPairs = emptyList()
        flaggedMismatches = emptyList()
        finalizedSession = null
        cloudStatusMessage = null
        backendSessionId = null
        detailFetchJob?.cancel()
        detailFetchJob = null
        flaggedFacesJob?.cancel()
        flaggedFacesJob = null
        flaggedFacesInFlightId = null
        flaggedFacesLoadedId = null
        isLoadingSessionDetails = false
        selectedSessionForDetails = null
    }

    // Flagged Faces — deduplicates active requests and skips redundant fetches when idle
    internal fun fetchFlaggedFacesForSession(sessId: String, force: Boolean = false) {
        if (!SessionManager.default.isLoggedIn || sessId.isBlank()) return
        if (!force) {
            if (flaggedFacesJob?.isActive == true && flaggedFacesInFlightId == sessId) return
            if (flaggedFacesLoadedId == sessId && !isSessionActive) return
        }
        flaggedFacesJob?.cancel()
        flaggedFacesInFlightId = sessId
        val resultsEpoch = teacherResultsEpoch
        flaggedFacesJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val result = safeApiCall { api.getFlaggedFaces(sessId) }
                if (result is NetworkResult.Success) {
                    val body = result.data
                    withContext(Dispatchers.Main) {
                        if (teacherResultsEpoch != resultsEpoch) return@withContext
                        flaggedPairs = body.flaggedPairs
                        flaggedMismatches = body.flaggedMismatches
                        flaggedFacesLoadedId = sessId
                    }
                }
            } finally {
                if (flaggedFacesInFlightId == sessId) {
                    flaggedFacesInFlightId = null
                }
            }
        }
    }

    // Roll Number
    fun updateRollNumber(newRoll: String) {
        val trimmed = newRoll.trim().uppercase()
        if (trimmed.isNotEmpty()) {
            currentRollNumber = trimmed
            prefs.edit().putString("roll_number", trimmed).apply()
        }
    }

    // Auth Delegates
    fun login(email: String, pass: String, onOtpRequired: (String) -> Unit = {}, onComplete: (Boolean) -> Unit = {}) =
        performLogin(email, pass, onOtpRequired, onComplete)

    fun verifyLoginOtp(email: String, otpCode: String, onComplete: (Boolean) -> Unit = {}) =
        performVerifyLoginOtp(email, otpCode, onComplete)

    fun register(req: RegisterRequest, onOtpRequired: (String) -> Unit = {}, onComplete: (Boolean) -> Unit = {}) =
        performRegister(req, onOtpRequired, onComplete)

    fun verifyRegisterOtp(email: String, otpCode: String, onComplete: (Boolean) -> Unit = {}) =
        performVerifyRegisterOtp(email, otpCode, onComplete)

    fun resendOtp(email: String, purpose: String = "LOGIN", onComplete: (Boolean) -> Unit = {}) =
        performResendOtp(email, purpose, onComplete)

    fun logout(notifyServer: Boolean = true) =
        performLogout(notifyServer)

    // Auth Expiry — skips server logout because the 401 already revoked the token
    fun handleAuthExpired(message: String = "Login session expired. Please sign in again.") {
        val token = SessionManager.default.activeToken
        val hasRealCloudJwt = token?.contains(".") == true && !token.contains("mock")
        if (hasRealCloudJwt) {
            logout(notifyServer = false)
            authErrorText = message
            cloudStatusMessage = message
            showAuthDialog = true
        }
    }

    // Course Delegates
    fun loadCourses(force: Boolean = false) = fetchCourses(force = force)

    fun createCourse(courseCode: String, courseName: String, onComplete: (Boolean) -> Unit = {}) =
        submitCreateCourse(courseCode, courseName, onComplete)

    // CSV Export
    fun generateCsvReport(): String = AttendanceCsvExporter.buildCsvReport(
        activeSession = selectedSessionForDetails,
        selectedCourse = selectedCourse,
        fallbackSessionId = sessionId,
        fallbackRecords = finalizedRecords,
        selectedClassType = selectedClassType,
        selectedBatchType = selectedBatchType,
        selectedUnit = selectedUnit,
        selectedTopicCovered = selectedTopicCovered,
        selectedClassSemester = selectedClassSemester()
    )

    fun generateSavedListCsvReport(): String {
        val list = activeSavedStudentList ?: return ""
        return AttendanceCsvExporter.buildSavedListCsvReport(
            savedList = list,
            students = teacherStudentsList,
            sortOption = teacherStudentsSortOption
        )
    }

    // Early Face Upload — jitters start up to 1s and skips storing local copy
    fun submitEarlyPrimaryFace(faceBytes: ByteArray) {
        if (studentPhase != StudentPhase.PROBING_NEIGHBORS) return
        val sessId = detectedSessionId.takeIf { it != "----" } ?: backendSessionId ?: return
        val saltHeader = detectedSessionSalt.takeIf { it != "------" }
        earlyFaceUploadJob?.cancel()
        earlyFaceUploadJob = viewModelScope.async(Dispatchers.IO) {
            try {
                delay((0..1000).random().toLong())
                val requestBody = faceBytes.toRequestBody("image/jpeg".toMediaTypeOrNull())
                val result = safeApiCall {
                    api.submitEarlyFaceBinary(
                        sessionId = sessId,
                        contentType = "image/jpeg",
                        sessionSalt = saltHeader,
                        imageBytes = requestBody
                    )
                }
                val verified = (result as? NetworkResult.Success<*>)?.data
                    ?.let { (it as? com.college.feature.attendance.network.FacePrecheckResponse)?.faceVerified } == true
                if (verified) {
                    withContext(Dispatchers.Main) {
                        earlyFaceVerified = true
                    }
                }
                verified
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                android.util.Log.w(
                    "EarlyFaceTrace",
                    "submitEarlyPrimaryFace exception=${t::class.java.simpleName}: ${t.message}",
                    t
                )
                false
            }
        }
    }

    // Neighbor Upload — prefers binary upload unless early face passed or backup exists
    private suspend fun submitNeighborsOnceAwaitingVerdict(): Boolean {
        val sessId = detectedSessionId.takeIf { it != "----" } ?: backendSessionId ?: return false
        val cutoff = activeRssiCutoff
        val peersSnapshot = rawDiscoveredPeers.values.toList()
        val requireMultiPacket = peersSnapshot.size > 2
        val neighborIds = AttendanceBleProtocol.filterAndRankPeers(
            peers = peersSnapshot,
            rssiCutoff = cutoff,
            requireMultiPacket = requireMultiPacket
        )
        val closeNeighborIds = AttendanceBleProtocol.filterAndRankPeers(
            peers = peersSnapshot,
            rssiCutoff = -65,
            requireMultiPacket = requireMultiPacket
        )
        val saltHeader = detectedSessionSalt.takeIf { it != "------" }
        val skipFacePayload = earlyFaceVerified
        val faceBytes = if (skipFacePayload) null else capturedFaceBytes
        val facePayload = if (skipFacePayload) null else capturedFaceBase64
        val backupFacePayload = if (skipFacePayload) null else capturedBackupFaceBase64
        val result = if (faceBytes != null && backupFacePayload == null) {
            val requestBody = faceBytes.toRequestBody("image/jpeg".toMediaTypeOrNull())
            safeApiCall {
                api.submitNeighborsBinary(
                    sessionId = sessId,
                    sessionSalt = saltHeader,
                    studentId = studentShortId,
                    neighbors = neighborIds.joinToString(","),
                    closeNeighbors = closeNeighborIds.joinToString(",").takeIf { it.isNotEmpty() },
                    gameScore = chimpScore,
                    relayedReportsJson = null,
                    imageBytes = requestBody
                )
            }
        } else {
            val req = SubmitNeighborsRequest(
                studentId = studentShortId,
                neighbors = neighborIds,
                closeNeighbors = closeNeighborIds,
                sessionSalt = saltHeader,
                faceImageBase64 = facePayload,
                faceImageBackupBase64 = backupFacePayload,
                challengeReport = chimpScore?.let { mapOf("chimp_score" to it) },
                gameScore = chimpScore,
            )
            safeApiCall { api.submitNeighbors(sessId, req) }
        }
        return when (result) {
            is NetworkResult.Success -> {
                studentPhase = if (hasLocalDefenseFailed) StudentPhase.UNVERIFIED_FLAGGED else StudentPhase.WAITING_FOR_AUDIT
                true
            }
            is NetworkResult.Error -> {
                val detail = result.errorPayload?.detail ?: result.message
                // Terminal Rejection — stops upload retries on 400/403/404 and defers to audit polling
                if (result.code == 400 || result.code == 403 || result.code == 404) {
                    studentStatusMessage = detail
                    studentPhase = StudentPhase.UNVERIFIED_FLAGGED
                    true
                } else {
                    false
                }
            }
            is NetworkResult.Exception -> false
        }
    }

    // Start Session — broadcasts immediately and cancels server session if stopped before create returns
    fun startTeacherSession(courseId: String? = null) {
        if (SessionManager.default.currentUser?.isSemesterPaused() == true) {
            cloudStatusMessage = "Semester ended — attendance is paused until the next semester starts."
            isSessionActive = false
            return
        }
        val targetCourseId = courseId ?: selectedCourse?.id
        backendSessionId = null
        sessionId = UUID.randomUUID().toString().replace("-", "").take(4).uppercase()
        sessionSalt = UUID.randomUUID().toString().replace("-", "").take(4).uppercase()
        finalizedRefreshJob?.cancel()
        finalizedRecords = emptyList()
        flaggedPairs = emptyList()
        flaggedMismatches = emptyList()
        finalizedSession = null
        cloudStatusMessage = null
        gameStartsAtIso = null
        gameEndsAtIso = null
        pendingFinalizeAfterSync = false

        isSessionActive = true
        teacherPreRollSeconds = TEACHER_PREROLL_SECONDS_DEFAULT
        remainingSeconds = TEACHER_ACTIVE_SECONDS_DEFAULT

        val token = SessionManager.default.activeToken
        val hasRealCloudJwt = token?.contains(".") == true && !token.contains("mock")

        if (SessionManager.default.isLoggedIn && hasRealCloudJwt) {
            isCloudSyncing = true
            viewModelScope.launch(Dispatchers.IO) {
                val req = SessionCreateRequest(
                    courseId = targetCourseId,
                    sessionToken = sessionId,
                    sessionSalt = sessionSalt,
                    courseCode = selectedCourse?.courseCode,
                    courseName = selectedCourse?.courseName,
                    courseProgram = selectedCourse?.program,
                    courseSemester = selectedClassSemester(),
                    classType = selectedClassType,
                    batchType = selectedBatchType,
                    unit = selectedUnit,
                    topicCovered = selectedTopicCovered
                )
                var result = safeApiCall { api.createSession(req) }
                if (result is NetworkResult.Exception ||
                    (result as? NetworkResult.Error)?.code?.let { it in 500..599 } == true
                ) {
                    result = safeApiCall { api.createSession(req) }
                }
                withContext(Dispatchers.Main) {
                    isCloudSyncing = false
                    // Late Stop Guard — cancels newly created server session if teacher already stopped
                    if (!isSessionActive) {
                        val createdId = (result as? NetworkResult.Success)?.data?.id
                        if (createdId != null) {
                            viewModelScope.launch(Dispatchers.IO) {
                                safeApiCall { api.cancelSession(createdId) }
                            }
                        }
                        return@withContext
                    }
                    when (result) {
                        is NetworkResult.Success -> {
                            val body = result.data
                            backendSessionId = body.id
                            body.sessionWireSalt?.takeIf { it.isNotBlank() }?.let { sessionSalt = it }
                            gameStartsAtIso = body.gameStartsAt ?: body.startedAt
                            gameEndsAtIso = body.gameEndsAt
                            cloudStatusMessage = "Cloud session active: $sessionId"
                            onStartBroadcasting?.invoke(currentBroadcastToken, teacherTxPower)
                        }
                        is NetworkResult.Error -> {
                            if (result.code == 409) {
                                val pausedMsg = result.message.takeIf {
                                    it.contains("paused", ignoreCase = true) ||
                                        it.contains("ended", ignoreCase = true)
                                }
                                cloudStatusMessage = pausedMsg
                                    ?: "Session ID $sessionId is already in use by an active session — pick a new ID before broadcasting"
                                isSessionActive = false
                                teacherPreRollSeconds = 0
                                remainingSeconds = 0
                                pendingFinalizeAfterSync = false
                                return@withContext
                            } else {
                                cloudStatusMessage = "Cloud sync warning (HTTP ${result.code}): session NOT created — students cannot check in until you STOP and start a new class with a new ID"
                                onStartBroadcasting?.invoke(currentBroadcastToken, teacherTxPower)
                            }
                        }
                        is NetworkResult.Exception -> {
                            cloudStatusMessage = "Cloud sync error: ${result.throwable.localizedMessage ?: "Offline"}"
                            onStartBroadcasting?.invoke(currentBroadcastToken, teacherTxPower)
                        }
                    }
                    // Deferred Finalize — runs finalize now if stop fired while create was in flight
                    if (pendingFinalizeAfterSync && isSessionActive) {
                        finalizeSessionAndAudit()
                    }
                }
            }
        } else {
            cloudStatusMessage = "Local session active (code: $sessionId)"
            onStartBroadcasting?.invoke(currentBroadcastToken, teacherTxPower)
        }

        teacherTimer?.cancel()
        teacherTimer = object : CountDownTimer(TEACHER_TOTAL_SECONDS_DEFAULT * 1000L, 500L) {
            override fun onTick(millisUntilFinished: Long) {
                val (pre, active) = computeTeacherTickState(millisUntilFinished)
                teacherPreRollSeconds = pre
                remainingSeconds = active
            }

            override fun onFinish() {
                teacherPreRollSeconds = 0
                remainingSeconds = 0
                cloudStatusMessage = "Time up — finalizing…"
                finalizeSessionAndAudit()
            }
        }.start()
    }


    // Finalize Session — defers if sync is active and guards writes with results epoch
    fun finalizeSessionAndAudit() {
        if (isCloudSyncing) {
            pendingFinalizeAfterSync = true
            return
        }
        pendingFinalizeAfterSync = false
        stopTeacherSession()

        val sessId = backendSessionId ?: sessionId.takeIf { it != "----" }
        val token = SessionManager.default.activeToken
        val hasRealCloudJwt = token?.contains(".") == true && !token.contains("mock")

        if (!SessionManager.default.isLoggedIn || !hasRealCloudJwt || sessId == null) {
            finalizedRecords = emptyList()
            finalizedSession = null
            cloudStatusMessage = "Cannot finalize: No active cloud session or not signed in."
            return
        }

        isCloudSyncing = true
        cloudStatusMessage = "Finalizing attendance..."
        val resultsEpoch = teacherResultsEpoch
        viewModelScope.launch(Dispatchers.IO) {
            val reportPayload = MeshAuditRunRequest()
            val result = finalizeSessionWithRecovery(
                isCancelled = { teacherResultsEpoch != resultsEpoch },
                onRetryAttempt = { attempt ->
                    withContext(Dispatchers.Main) {
                        if (teacherResultsEpoch == resultsEpoch) {
                            cloudStatusMessage = "Network glitch — retrying finalization ($attempt)..."
                        }
                    }
                },
                runAuditAndFinalize = { safeApiCall { api.auditAndFinalize(sessId, reportPayload) } },
                fetchSessionDetails = { safeApiCall { api.getSessionDetails(sessId) } }
            )
            withContext(Dispatchers.Main) {
                isCloudSyncing = false
                pendingFinalizeAfterSync = false
                if (teacherResultsEpoch != resultsEpoch) return@withContext
                when (result) {
                    is NetworkResult.Success -> {
                        val body = result.data
                        finalizedSession = body
                        finalizedRecords = body.records ?: emptyList()
                        recordSessionToHistory(finalizedRecords)
                        val verifiedCount = finalizedRecords.count { isVerified(it.status) }
                        val reviewCount = finalizedRecords.count { it.status == "UNVERIFIED" || it.status == "ISOLATED_FLAGGED" || it.status == "FLAGGED_WITNESSED" || it.status == "NEEDS_REVIEW" }
                        cloudStatusMessage = if (reviewCount > 0) {
                            "Completed • $verifiedCount present, $reviewCount need review"
                        } else {
                            "Completed • $verifiedCount present"
                        }
                        broadcastAirVerdicts(finalizedRecords)
                        fetchFlaggedFacesForSession(body.id)
                        startFinalizedRecordsRefresh(sessId)
                    }
                    is NetworkResult.Error -> {
                        cloudStatusMessage = if (result.code == 404) {
                            "Finalization failed (HTTP 404): cloud session was never created."
                        } else {
                            "Finalization failed: HTTP ${result.code} - ${result.message}"
                        }
                        finalizedRecords = emptyList()
                        finalizedSession = null
                    }
                    is NetworkResult.Exception -> {
                        cloudStatusMessage = "Finalization error: ${result.throwable.localizedMessage ?: "Offline"}"
                        finalizedRecords = emptyList()
                        finalizedSession = null
                    }
                }
            }
        }
    }

    // Results Refresh — polls briefly after completion to catch late flips and re-broadcast verdicts
    private fun startFinalizedRecordsRefresh(sessId: String) {
        finalizedRefreshJob?.cancel()
        val resultsEpoch = teacherResultsEpoch
        finalizedRefreshJob = viewModelScope.launch(Dispatchers.IO) {
            var postCompletedTicks = 0
            repeat(12) {
                delay(3000L)
                if (teacherResultsEpoch != resultsEpoch) return@launch
                try {
                    val previousVerified = withContext(Dispatchers.Main) {
                        finalizedRecords.filter { isVerified(it.status) }.map { it.bleDeviceId }.toSet()
                    }
                    val res = api.getSessionDetails(sessId)
                    val session = if (res.isSuccessful) res.body() ?: return@launch else return@launch
                    val records = session.records ?: return@launch
                    withContext(Dispatchers.Main) {
                        if (teacherResultsEpoch != resultsEpoch) return@withContext
                        finalizedRecords = records
                        val verifiedCount = records.count { isVerified(it.status) }
                        val reviewCount = records.count { it.status == "UNVERIFIED" || it.status == "ISOLATED_FLAGGED" || it.status == "FLAGGED_WITNESSED" || it.status == "NEEDS_REVIEW" }
                        cloudStatusMessage = if (reviewCount > 0) {
                            "Completed • $verifiedCount present, $reviewCount need review"
                        } else {
                            "Completed • $verifiedCount present"
                        }
                    }
                    if (records.any {
                            it.status == "IDENTITY_MISMATCH_REVIEW" ||
                                it.status == "DUPLICATE_FACE_PROXY" ||
                                it.verificationMethod == "FACE_1TO1_MISMATCH" ||
                                it.verificationMethod == "FACE_BIOMETRIC_MATCH"
                        }
                    ) {
                        val flaggedRes = safeApiCall { api.getFlaggedFaces(sessId) }
                        if (flaggedRes is NetworkResult.Success) {
                            withContext(Dispatchers.Main) {
                                if (teacherResultsEpoch == resultsEpoch) {
                                    flaggedPairs = flaggedRes.data.flaggedPairs
                                    flaggedMismatches = flaggedRes.data.flaggedMismatches
                                    flaggedFacesLoadedId = sessId
                                }
                            }
                        }
                    }
                    val newlyVerified = records.filter { isVerified(it.status) && it.bleDeviceId !in previousVerified }
                    if (newlyVerified.isNotEmpty()) broadcastAirVerdicts(newlyVerified)
                    if (session.status == "COMPLETED") {
                        postCompletedTicks++
                        if (postCompletedTicks >= 3) return@launch
                    }
                } catch (_: Exception) { }
            }
        }
    }

    // Air Verdicts
    fun broadcastAirVerdicts(records: List<AttendanceRecordItem>) {
        val verified = records.filter { isVerified(it.status) }
        if (verified.isEmpty()) return

        val ids = buildList {
            for (rec in verified) {
                add(rec.bleDeviceId)
                rec.rollNumber?.takeIf { it.isNotBlank() && it != rec.bleDeviceId }?.let { add(it) }
            }
        }
        enqueueAirVerdicts(ids, rounds = 2)
    }

    // History Cache
    private fun recordSessionToHistory(records: List<AttendanceRecordItem>) {
        val timestamp = AttendanceExportDateFormats.formatHistoryTimestampNow()
        val synced = finalizedSession
        val completedSession = AttendanceSessionResponse(
            id = synced?.id ?: backendSessionId ?: sessionId,
            sessionToken = synced?.sessionToken ?: sessionId,
            status = synced?.status ?: "COMPLETED",
            startedAt = synced?.startedAt ?: timestamp,
            records = records,
            courseCode = synced?.courseCode ?: selectedCourse?.courseCode ?: "",
            courseName = synced?.courseName ?: selectedCourse?.courseName ?: "",
            classType = synced?.classType ?: selectedClassType,
            courseProgram = synced?.courseProgram ?: selectedCourse?.program,
            branch = synced?.branch ?: selectedCourse?.department,
            semester = synced?.semester ?: selectedClassSemester()?.let { "Semester $it" },
            batchType = synced?.batchType ?: selectedBatchType,
            unit = synced?.unit ?: selectedUnit,
            topicCovered = synced?.topicCovered ?: selectedTopicCovered,
            subjectName = synced?.subjectName ?: com.college.feature.attendance.extractSubjectName(selectedCourse?.courseName, selectedCourse?.courseCode)
        )
        pastSessions = listOf(completedSession) + pastSessions.filter { it.id != completedSession.id }
        DeviceCacheStore.default.writeAsync(DeviceCacheStore.termScopedKey("past_sessions"), pastSessions)
    }

    // Manual Override — rolls back optimistic UI if server update fails
    fun markStudentVerified(recordOrDeviceId: String) {
        val previousRecords = finalizedRecords
        val target = previousRecords.firstOrNull {
            it.id == recordOrDeviceId || it.bleDeviceId == recordOrDeviceId || it.rollNumber == recordOrDeviceId
        }
        finalizedRecords = previousRecords.map { rec ->
            if (rec.id == recordOrDeviceId || rec.bleDeviceId == recordOrDeviceId || rec.rollNumber == recordOrDeviceId) {
                rec.copy(
                    status = "VERIFIED",
                    verificationMethod = "MANUAL_OVERRIDE",
                    remarks = "Confirmed by instructor"
                )
            } else {
                rec
            }
        }
        if (target?.id != null) {
            val activeSessId = backendSessionId
            viewModelScope.launch(Dispatchers.IO) {
                val ok = try {
                    val overrideRes = api.overrideRecord(target.id, RecordOverrideRequest())
                    if (overrideRes.isSuccessful && !activeSessId.isNullOrBlank()) {
                        DeviceCacheStore.default.write("session_detail_$activeSessId", null)
                    }
                    overrideRes.isSuccessful
                } catch (_: Exception) {
                    false
                }
                if (!ok) {
                    withContext(Dispatchers.Main) {
                        finalizedRecords = previousRecords
                        cloudStatusMessage = "Could not verify student on server — rolled back"
                    }
                }
            }
        }

        // Air Verdict — broadcasts only short IDs because UUIDs exceed 31-byte BLE payload
        val idsToBroadcast = buildList {
            target?.bleDeviceId?.takeIf { it.isNotBlank() }?.let { add(it) }
            target?.rollNumber?.takeIf { it.isNotBlank() }?.let { add(it) }
            if (target == null && recordOrDeviceId.length <= 22) add(recordOrDeviceId)
        }.distinct()
        if (idsToBroadcast.isNotEmpty()) {
            enqueueAirVerdicts(idsToBroadcast, rounds = 4)
        }
    }

    // Manual Roster — drops stale response if sheet closed or date changed
    fun openManualAttendance(preserveDate: Boolean = false) {
        val course = selectedCourse
        val sem = selectedClassSemester()
        val prog = course?.program?.trim()
        val token = SessionManager.default.activeToken
        val hasRealCloudJwt = token?.contains(".") == true && !token.contains("mock")
        if (!SessionManager.default.isLoggedIn || !hasRealCloudJwt) {
            cloudStatusMessage = "Sign in to load class roster."
            return
        }
        if (course == null || sem == null || prog.isNullOrBlank()) {
            cloudStatusMessage = "Select a course before taking manual attendance."
            return
        }
        cloudStatusMessage = null
        if (!preserveDate) {
            manualSelectedDatesIso = listOf(todayIsoDate())
            manualPresentIds = emptySet()
        }
        val targetDate = manualSelectedDatesIso.firstOrNull() ?: todayIsoDate()
        isManualMode = true
        manualRoster = emptyList()
        manualErrorMessage = null
        isLoadingManualRoster = true
        viewModelScope.launch(Dispatchers.IO) {
            val result = safeApiCall { api.getCourseRoster(prog, sem, course.id, targetDate) }
            withContext(Dispatchers.Main) {
                isLoadingManualRoster = false
                if (!isManualMode || (manualSelectedDatesIso.firstOrNull() ?: todayIsoDate()) != targetDate) return@withContext
                when (result) {
                    is NetworkResult.Success -> {
                        manualRoster = result.data
                        val validNonLeaveIds = result.data.filter { !it.approvedLeave }.map { it.studentId }.toSet()
                        manualPresentIds = manualPresentIds.intersect(validNonLeaveIds)
                        if (result.data.isEmpty()) {
                            manualErrorMessage = "No enrolled students found for $prog Semester $sem."
                        }
                    }
                    is NetworkResult.Error -> {
                        manualErrorMessage = "Failed to load roster (HTTP ${result.code} - ${result.message})"
                    }
                    is NetworkResult.Exception -> {
                        manualErrorMessage = "Network error: ${result.throwable.localizedMessage ?: "Offline"}"
                    }
                }
            }
        }
    }

    // Manual Dates
    fun updateManualDates(datesIso: List<String>) {
        val cleaned = datesIso.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
        if (cleaned.isEmpty() || cleaned == manualSelectedDatesIso) return
        manualSelectedDatesIso = cleaned
        openManualAttendance(preserveDate = true)
    }

    // Manual Toggle
    fun toggleManualStudent(studentId: String) {
        manualPresentIds = if (studentId in manualPresentIds) {
            manualPresentIds - studentId
        } else {
            manualPresentIds + studentId
        }
    }

    // Mark All — skips students on approved leave
    fun markAllManualPresent(present: Boolean) {
        manualPresentIds = if (present) {
            manualRoster.filter { !it.approvedLeave }.map { it.studentId }.toSet()
        } else {
            emptySet()
        }
    }

    // Close Manual
    fun closeManualAttendance() {
        isManualMode = false
        manualSelectedDatesIso = listOf(todayIsoDate())
        manualRoster = emptyList()
        manualPresentIds = emptySet()
        isLoadingManualRoster = false
        isSavingManual = false
        manualErrorMessage = null
    }

    // Save Manual
    fun saveManualAttendance() {
        if (isSavingManual) return
        if (SessionManager.default.currentUser?.isSemesterPaused() == true) {
            manualErrorMessage = "Semester ended — attendance is paused until the next semester starts."
            return
        }
        val course = selectedCourse ?: return
        isSavingManual = true
        manualErrorMessage = null
        val selectedDates = manualSelectedDatesIso.ifEmpty { listOf(todayIsoDate()) }
        val req = ManualSessionCreateRequest(
            courseId = course.id,
            courseCode = course.courseCode,
            courseName = course.courseName,
            courseProgram = course.program,
            courseSemester = selectedClassSemester(),
            classType = selectedClassType,
            batchType = selectedBatchType,
            unit = selectedUnit,
            topicCovered = selectedTopicCovered,
            sessionDate = selectedDates.firstOrNull(),
            sessionDates = selectedDates,
            presentStudentIds = manualPresentIds.toList()
        )
        viewModelScope.launch(Dispatchers.IO) {
            val result = safeApiCall { api.createManualSession(req) }
            withContext(Dispatchers.Main) {
                isSavingManual = false
                when (result) {
                    is NetworkResult.Success -> {
                        val body = result.data
                        closeManualAttendance()
                        backendSessionId = body.id
                        finalizedSession = body
                        finalizedRecords = body.records ?: emptyList()
                        recordSessionToHistory(finalizedRecords)
                        val verifiedCount = finalizedRecords.count { isVerified(it.status) }
                        cloudStatusMessage = "Completed • $verifiedCount present"
                    }
                    is NetworkResult.Error -> {
                        manualErrorMessage = "Save failed (HTTP ${result.code} - ${result.message})"
                    }
                    is NetworkResult.Exception -> {
                        manualErrorMessage = "Save error: ${result.throwable.localizedMessage ?: "Offline"}"
                    }
                }
            }
        }
    }

    // Session Details
    fun selectSessionForDetails(session: AttendanceSessionResponse) = fetchSessionDetails(session)

    // Session History
    fun loadSessionHistory() = fetchSessionHistory()

    // Student Heatmap
    fun loadStudentHeatmap(days: Int = 180) = fetchStudentHeatmap(days)

    // Load Students
    fun loadTeacherStudents(
        program: String,
        department: String,
        semester: String,
        courseId: String? = null,
        subjectName: String = ""
    ) {
        teacherStudentsProgram = program
        teacherStudentsDepartment = department
        teacherStudentsSemester = semester
        teacherStudentsCourseId = courseId
        teacherStudentsSubjectName = subjectName
        showTeacherStudentsRoster = true
        clearTeacherStudentHeatmap()
        fetchTeacherClassStudents(program, department, semester, courseId)
    }

    // Refresh Students
    fun refreshTeacherStudents(force: Boolean = false) {
        val prog = teacherStudentsProgram
        val sem = teacherStudentsSemester
        if (prog.isNotBlank() && sem.isNotBlank()) {
            fetchTeacherClassStudents(prog, teacherStudentsDepartment, sem, teacherStudentsCourseId, force = force)
        }
    }

    // Teacher Heatmap
    fun openTeacherStudentHeatmap(student: TeacherStudentSummaryItem, days: Int = 180) {
        selectedTeacherStudentForHeatmap = student
        fetchTeacherScopedStudentHeatmap(student, days)
    }

    // Refresh Heatmap
    fun refreshTeacherStudentHeatmap(days: Int = 180) {
        val student = selectedTeacherStudentForHeatmap ?: return
        fetchTeacherScopedStudentHeatmap(student, days)
    }

    // Clear Heatmap
    fun clearTeacherStudentHeatmap() {
        teacherStudentHeatmapJob?.cancel()
        teacherStudentHeatmapJob = null
        selectedTeacherStudentForHeatmap = null
        teacherStudentHeatmap = null
        teacherStudentHeatmapError = null
        isLoadingTeacherStudentHeatmap = false
    }

    // Reset Roster
    fun resetTeacherStudentsBrowse() {
        teacherStudentsJob?.cancel()
        teacherStudentsJob = null
        clearTeacherStudentHeatmap()
        activeSavedStudentList = null
        showTeacherStudentsRoster = false
        teacherStudentsList = emptyList()
        teacherStudentsError = null
        teacherStudentsLoadedKey = null
        isLoadingTeacherStudents = false
        if (savedStudentLists.isEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                val decoded = decodeSavedStudentLists(prefs.getString(savedListsPrefsKey(), null))
                withContext(Dispatchers.Main) {
                    if (savedStudentLists.isEmpty() && decoded.isNotEmpty()) {
                        savedStudentLists = decoded
                    }
                }
            }
        }
    }

    // Saved Lists Key — scopes checklist prefs per user ID
    private fun savedListsPrefsKey(): String {
        val uid = SessionManager.default.currentUser?.id?.takeIf { it.isNotBlank() } ?: "default"
        return "saved_student_lists_$uid"
    }

    // Persist Lists
    private fun persistSavedStudentLists(updated: List<SavedStudentList>) {
        savedStudentLists = updated
        prefs.edit().putString(savedListsPrefsKey(), encodeSavedStudentLists(updated)).apply()
    }

    // Add List
    fun addSavedStudentList(
        name: String,
        program: String,
        department: String,
        semester: String,
        subjectName: String? = null,
        courseId: String? = null
    ) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val newEntry = SavedStudentList(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            program = program.trim(),
            department = department.trim(),
            semester = semester.trim(),
            subjectName = subjectName?.trim()?.takeIf { it.isNotBlank() },
            courseId = courseId?.trim()?.takeIf { it.isNotBlank() },
            checkedStudentIds = emptyList()
        )
        persistSavedStudentLists(savedStudentLists + newEntry)
    }

    // Delete List
    fun deleteSavedStudentList(id: String) {
        val updated = savedStudentLists.filterNot { it.id == id }
        if (updated.size == savedStudentLists.size) return
        if (activeSavedStudentList?.id == id) {
            activeSavedStudentList = null
        }
        persistSavedStudentLists(updated)
    }

    // Open List
    fun openSavedStudentList(list: SavedStudentList) {
        activeSavedStudentList = list
        showTeacherStudentsRoster = false
        clearTeacherStudentHeatmap()
        teacherStudentsProgram = list.program
        teacherStudentsDepartment = list.department
        teacherStudentsSemester = list.semester
        teacherStudentsCourseId = list.courseId
        teacherStudentsSubjectName = list.subjectName.orEmpty()
        fetchTeacherClassStudents(list.program, list.department, list.semester, list.courseId)
    }

    // Refresh List
    fun refreshSavedListStudents() {
        val list = activeSavedStudentList ?: return
        fetchTeacherClassStudents(list.program, list.department, list.semester, list.courseId)
    }

    // Close List
    fun closeSavedStudentList() {
        teacherStudentsJob?.cancel()
        teacherStudentsJob = null
        activeSavedStudentList = null
        teacherStudentsList = emptyList()
        teacherStudentsError = null
        isLoadingTeacherStudents = false
    }

    // Toggle List Tick
    fun toggleSavedListStudentTick(studentId: String) {
        val currentList = activeSavedStudentList ?: return
        val updatedList = toggleSavedListTick(currentList, studentId)
        activeSavedStudentList = updatedList
        persistSavedStudentLists(
            savedStudentLists.map { if (it.id == updatedList.id) updatedList else it }
        )
    }

    // Toggle Column Tick
    fun toggleSavedListColumnStudentState(columnId: String, studentId: String) {
        val currentList = activeSavedStudentList ?: return
        val updatedList = toggleSavedListColumnTick(currentList, columnId, studentId)
        activeSavedStudentList = updatedList
        persistSavedStudentLists(
            savedStudentLists.map { if (it.id == updatedList.id) updatedList else it }
        )
    }

    // Combine Lists
    fun combineSavedStudentLists(name: String, firstList: SavedStudentList, secondList: SavedStudentList) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val combined = buildCombinedSavedStudentList(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            firstList = firstList,
            secondList = secondList
        )
        persistSavedStudentLists(savedStudentLists + combined)
    }

    // Stop Session
    fun stopTeacherSession() {
        teacherTimer?.cancel()
        teacherTimer = null
        isSessionActive = false
        teacherPreRollSeconds = 0
        remainingSeconds = 0
        stopAirVerdicts()
        onStopBroadcasting?.invoke()
    }

    // Start Scanning — queries eligible sessions in parallel to skip latch wait when solo
    fun startStudentScanning() {
        if (SessionManager.default.currentUser?.isSemesterPaused() == true) {
            studentStatusMessage = "Semester ended — attendance is paused until the next semester starts."
            studentPhase = StudentPhase.STANDBY
            return
        }
        rawDiscoveredPeers.clear()
        activeRssiCutoff = DEFAULT_RSSI_CUTOFF
        studentStatusMessage = null
        capturedFaceBase64 = null
        capturedFaceBytes = null
        capturedBackupFaceBase64 = null
        earlyFaceVerified = false
        chimpScore = null
        chimpChallengeFailed = false
        isChimpChallengeActive = false
        deferredStudentPhase = null
        deferredStudentStatusMessage = null
        deferredStopScanning = false
        deferredStopBroadcasting = false
        deferredStartScanning = false
        faceProxyDetected = false
        auditedRecord = null
        auditPollingJob?.cancel()
        auditPollingJob = null

        stopStudentScheduleJobs()
        invalidateBeaconLatch()
        val deferred = CompletableDeferred<Int?>()
        eligibleCountDeferred = deferred
        eligibleCountJob = viewModelScope.launch(Dispatchers.IO) {
            val count = try {
                withTimeoutOrNull(1_400L) {
                    when (val res = safeApiCall { api.getActiveEligibleSessions() }) {
                        is NetworkResult.Success -> res.data.eligibleCount
                        else -> null
                    }
                }
            } catch (_: Exception) {
                null
            }
            deferred.complete(count)
        }
        detectedSessionId = "----"
        detectedSessionSalt = "------"
        gameStartsAtIso = null
        gameEndsAtIso = null
        serverTimeOffsetMs = 0L
        studentJoinInProgress = false
        studentPhase = StudentPhase.LISTENING_FOR_TEACHER
        onSwitchScanLatency?.invoke(true)
        ensureListeningWatchdog()
        listeningCapJob?.cancel()
        listeningCapJob = viewModelScope.launch {
            delay(10 * 60 * 1000L)
            if (studentPhase == StudentPhase.LISTENING_FOR_TEACHER) {
                withContext(Dispatchers.Main) {
                    onStopScanning?.invoke()
                    onStopBroadcasting?.invoke()
                    studentStatusMessage = "No session found"
                    studentPhase = StudentPhase.STANDBY
                }
            }
        }
        onStartScanning?.invoke()
    }

    // Stop Scanning
    fun stopStudentScanning() {
        stopStudentScheduleJobs()
        releaseProbingWakeLock()
        studentDiscoverySecondsRemaining = 0
        auditPollingJob?.cancel()
        auditPollingJob = null
        studentStatusMessage = null
        studentPhase = StudentPhase.STANDBY
        onStopScanning?.invoke()
        onStopBroadcasting?.invoke()
    }

    // Reset Student
    fun resetStudentSession() {
        stopStudentScheduleJobs()
        releaseProbingWakeLock()
        studentDiscoverySecondsRemaining = 0
        auditPollingJob?.cancel()
        auditPollingJob = null
        rawDiscoveredPeers.clear()
        studentStatusMessage = null
        capturedFaceBase64 = null
        capturedFaceBytes = null
        capturedBackupFaceBase64 = null
        earlyFaceVerified = false
        chimpScore = null
        chimpChallengeFailed = false
        isChimpChallengeActive = false
        deferredStudentPhase = null
        deferredStudentStatusMessage = null
        deferredStopScanning = false
        deferredStopBroadcasting = false
        deferredStartScanning = false
        faceProxyDetected = false
        auditedRecord = null
        gameStartsAtIso = null
        gameEndsAtIso = null
        serverTimeOffsetMs = 0L
        studentJoinInProgress = false
        detectedSessionId = "----"
        detectedSessionSalt = "------"
        invalidateBeaconLatch()
        studentPhase = StudentPhase.STANDBY
        onStopScanning?.invoke()
        onStopBroadcasting?.invoke()
    }

    // Proceed Next — triggers post-game upload if needed before polling audit
    fun proceedStudentToNext() {
        val sessId = detectedSessionId.takeIf { it.isNotBlank() && it != "----" } ?: backendSessionId ?: ""
        if (sessId.isBlank()) return
        val ge = gameEndsMs()
        if (ge != null && serverNowMs() >= ge) {
            maybeTriggerPostGameUpload()
        }
        if (studentPhase == StudentPhase.WAITING_FOR_AUDIT ||
            studentPhase == StudentPhase.VERIFIED_PRESENT ||
            studentPhase == StudentPhase.UNVERIFIED_FLAGGED
        ) {
            startPollingForAudit(sessId)
        }
    }

    // Beacon Latch — waits 1.5s to pick strongest RSSI when adjacent classes overlap
    private val latchDecisionWindowMs = 1_500L

    // Legacy Delay — retained for UI compatibility while server drives timing
    var chimpStartDelayMs by mutableStateOf(0L)
        private set

    private data class BeaconCandidate(
        val sessionId: String,
        val sessionSalt: String,
        var peakRssi: Int
    )

    private val beaconCandidates = LinkedHashMap<String, BeaconCandidate>()

    // Latch Epoch — invalidates pending latch timers across resets
    private var latchEpoch = 0

    // Invalidate Latch
    private fun invalidateBeaconLatch() {
        latchEpoch++
        beaconCandidates.clear()
        chimpStartDelayMs = 0L
    }

    // Watchdog State — restarts stalled scans every 12s while staying under Android 5/30s limit
    private var lastBlePacketHeardElapsedMs = 0L
    private var lastWatchdogRestartElapsedMs = 0L
    private var listeningWatchdogJob: Job? = null

    // Scan Watchdog — enforces 15s restart cooldown to avoid Android scan throttle
    private fun ensureListeningWatchdog() {
        listeningWatchdogJob?.cancel()
        lastBlePacketHeardElapsedMs = android.os.SystemClock.elapsedRealtime()
        lastWatchdogRestartElapsedMs = 0L
        listeningWatchdogJob = viewModelScope.launch(Dispatchers.Main) {
            while (studentPhase == StudentPhase.LISTENING_FOR_TEACHER) {
                delay(12_000L)
                if (studentPhase != StudentPhase.LISTENING_FOR_TEACHER) return@launch
                val now = android.os.SystemClock.elapsedRealtime()
                if (lastBlePacketHeardElapsedMs > 0L && now - lastBlePacketHeardElapsedMs < 12_000L) {
                    continue
                }
                if (now - lastWatchdogRestartElapsedMs < 15_000L) {
                    continue
                }
                lastWatchdogRestartElapsedMs = now
                onStartScanning?.invoke()
            }
        }
    }

    // Collect Beacon — opens RSSI arbitration window on first candidate
    private fun collectBeaconCandidate(sessionId: String, sessionSalt: String, rssi: Int) {
        if (studentJoinInProgress || studentPhase != StudentPhase.LISTENING_FOR_TEACHER) return
        val existing = beaconCandidates[sessionId]
        if (existing != null) {
            if (rssi > existing.peakRssi) existing.peakRssi = rssi
            return
        }
        beaconCandidates[sessionId] = BeaconCandidate(sessionId, sessionSalt, rssi)
        if (beaconCandidates.size == 1) {
            val epoch = ++latchEpoch
            val firstBeaconElapsed = android.os.SystemClock.elapsedRealtime()
            viewModelScope.launch {
                val targetWindowMs = withTimeoutOrNull(latchDecisionWindowMs) {
                    computeLatchDelayMs(eligibleCountDeferred?.await(), latchDecisionWindowMs)
                } ?: latchDecisionWindowMs
                val elapsed = android.os.SystemClock.elapsedRealtime() - firstBeaconElapsed
                val remainingDelayMs = (targetWindowMs - elapsed).coerceAtLeast(0L)
                if (remainingDelayMs > 0L) delay(remainingDelayMs)
                resolveBeaconLatch(epoch)
            }
        }
    }

    // Parse Timestamp
    private fun parseIsoToEpochMs(iso: String?): Long? =
        AttendanceBleProtocol.parseIsoToEpochMs(iso)

    // Latch Session — starts radio probing immediately while fail-closed join runs in parallel
    private fun resolveBeaconLatch(epoch: Int) {
        if (epoch != latchEpoch || studentJoinInProgress || studentPhase != StudentPhase.LISTENING_FOR_TEACHER) return
        val chosen = beaconCandidates.values
            .sortedWith(compareBy<BeaconCandidate> { -it.peakRssi }.thenBy { it.sessionId })
            .firstOrNull() ?: return
        invalidateBeaconLatch()
        detectedSessionId = chosen.sessionId
        detectedSessionSalt = chosen.sessionSalt

        studentJoinInProgress = true
        studentStatusMessage = "Joining session…"
        rawDiscoveredPeers.clear()
        acquireProbingWakeLock()
        onSwitchScanLatency?.invoke(true)
        onStartScanning?.invoke()
        if (currentRollNumber != defaultLocalId) {
            onStartBroadcasting?.invoke("$detectedSessionId$studentShortId", AdvertiseSettings.ADVERTISE_TX_POWER_LOW)
        }

        val sessId = detectedSessionId
        val salt = detectedSessionSalt
        viewModelScope.launch(Dispatchers.IO) {
            val joinResult = try {
                kotlinx.coroutines.withTimeout(8000L) {
                    safeApiCall { api.joinSession(sessId, SessionJoinRequest(sessionSalt = salt)) }
                }
            } catch (_: Exception) {
                null
            }
            withContext(Dispatchers.Main) {
                if (studentPhase == StudentPhase.STANDBY || detectedSessionId != sessId) return@withContext
                studentJoinInProgress = false
                val ok = (joinResult as? com.college.core.network.NetworkResult.Success)?.data
                val joinData = ok?.takeIf { it.eligible || it.gameStartsAt != null || it.gameEndsAt != null }
                if (joinData == null) {
                    val reason = when (joinResult) {
                        is com.college.core.network.NetworkResult.Error ->
                            joinResult.errorPayload?.detail ?: joinResult.message
                        is com.college.core.network.NetworkResult.Exception ->
                            "Network error — check connection"
                        else -> ok?.reason ?: "Join failed or timed out"
                    }
                    abortStudentSession(reason)
                    return@withContext
                }
                val serverNow = parseIsoToEpochMs(joinData.serverTime) ?: System.currentTimeMillis()
                serverTimeOffsetMs = serverNow - System.currentTimeMillis()
                gameStartsAtIso = joinData.gameStartsAt
                gameEndsAtIso = joinData.gameEndsAt
                activeRssiCutoff = (joinData.rssiCutoff ?: DEFAULT_RSSI_CUTOFF).coerceIn(-88, -84)
                listeningCapJob?.cancel(); listeningCapJob = null
                studentStatusMessage = null
                studentPhase = StudentPhase.PROBING_NEIGHBORS
                startStudentScheduleLoop()
                // Safety Teardown — ends radio phases 5min after session end while preserving verdict UI
                teardownJob?.cancel()
                teardownJob = viewModelScope.launch {
                    val gs = gameStartsMs()
                    if (gs != null) {
                        val delayMs = (gs + 330_000L - serverNowMs()).coerceAtLeast(0L)
                        delay(delayMs)
                        withContext(Dispatchers.Main) {
                            if (studentPhase == StudentPhase.PROBING_NEIGHBORS ||
                                studentPhase == StudentPhase.DISCOVERY_COMPLETE
                            ) {
                                stopStudentScanning()
                                studentStatusMessage = studentStatusMessage ?: "Session ended"
                            }
                        }
                    }
                }
            }
        }
    }

    // Abort Session
    private fun abortStudentSession(reason: String) {
        studentJoinInProgress = false
        stopStudentScheduleJobs()
        releaseProbingWakeLock()
        auditPollingJob?.cancel(); auditPollingJob = null
        onStopScanning?.invoke()
        onStopBroadcasting?.invoke()
        studentPhase = StudentPhase.STANDBY
        studentStatusMessage = reason
        activeRssiCutoff = DEFAULT_RSSI_CUTOFF
        detectedSessionId = "----"; detectedSessionSalt = "------"
        isChimpChallengeActive = false
    }

    // Stop Jobs
    private fun stopStudentScheduleJobs() {
        uploadJob?.cancel(); uploadJob = null
        postGameFallbackJob?.cancel(); postGameFallbackJob = null
        scheduleTickJob?.cancel(); scheduleTickJob = null
        listeningCapJob?.cancel(); listeningCapJob = null
        teardownJob?.cancel(); teardownJob = null
        eligibleCountJob?.cancel(); eligibleCountJob = null
        eligibleCountDeferred?.complete(null); eligibleCountDeferred = null
        earlyFaceUploadJob?.cancel(); earlyFaceUploadJob = null
    }

    // Schedule Clock
    private fun serverNowMs(): Long = System.currentTimeMillis() + serverTimeOffsetMs
    fun currentServerTimeOffsetMs(): Long = serverTimeOffsetMs
    fun gameStartsAtMsValue(): Long? = parseIsoToEpochMs(gameStartsAtIso)
    private fun gameStartsMs(): Long? = gameStartsAtMsValue()
    private fun gameEndsMs(): Long? = parseIsoToEpochMs(gameEndsAtIso)

    // Schedule Loop — stops probing radio at game end and schedules fallback upload
    private fun startStudentScheduleLoop() {
        postGameUploadTriggered = false
        scheduleTickJob?.cancel()
        scheduleTickJob = viewModelScope.launch(Dispatchers.Main) {
            while (isActive && studentPhase != StudentPhase.STANDBY) {
                val gs = gameStartsMs()
                val ge = gameEndsMs()
                val now = serverNowMs()
                if (ge != null && now >= ge) {
                    studentDiscoverySecondsRemaining = 0
                    onSwitchScanLatency?.invoke(false)
                    onStopScanning?.invoke()
                    onStopBroadcasting?.invoke()
                    postGameFallbackJob?.cancel()
                    postGameFallbackJob = viewModelScope.launch {
                        delay(1500L)
                        withContext(Dispatchers.Main) { maybeTriggerPostGameUpload() }
                    }
                    break
                }
                studentDiscoverySecondsRemaining = if (gs != null && now < gs) ((gs - now) / 1000L).toInt().coerceAtLeast(0) else 0
                delay(500L)
            }
        }
    }

    // One-Shot Upload — jitters start and awaits early face check before retrying inside 8s tail
    private fun scheduleOneShotUpload() {
        if (uploadJob?.isActive == true) return
        uploadJob = viewModelScope.launch(Dispatchers.Main) {
            val jitter = (0..1500).random().toLong()
            delay(jitter)
            if (!earlyFaceVerified && earlyFaceUploadJob?.isActive == true) {
                withTimeoutOrNull(1_500L) { earlyFaceUploadJob?.await() }
            }
            var attempts = 0
            while (attempts < 4 && studentPhase != StudentPhase.STANDBY) {
                attempts++
                val ok = submitNeighborsOnceAwaitingVerdict()
                if (ok) {
                    onStopBroadcasting?.invoke()
                    startPollingForAudit(detectedSessionId.takeIf { it != "----" } ?: backendSessionId ?: return@launch)
                    break
                }
                delay(800L)
            }
            if (studentPhase == StudentPhase.PROBING_NEIGHBORS) {
                onSwitchScanLatency?.invoke(false)
                onStartScanning?.invoke()
                studentPhase = if (hasLocalDefenseFailed) StudentPhase.UNVERIFIED_FLAGGED else StudentPhase.WAITING_FOR_AUDIT
                startPollingForAudit(detectedSessionId.takeIf { it != "----" } ?: backendSessionId ?: return@launch)
            }
        }
    }

    // Packet Handler — ignores teacher mode and routes verdicts, beacons, and peer probes
    fun onPacketReceived(rssi: Int, messageText: String) {
        val cleanMsg = messageText.trim()

        if (isTeacherMode) return
        // Watchdog Heartbeat
        lastBlePacketHeardElapsedMs = android.os.SystemClock.elapsedRealtime()

        // Air Verdict — confirms immediately offline or notes match while online poll verifies
        val verdictTarget = AttendanceBleProtocol.parseVerdictTarget(cleanMsg)
        if (verdictTarget != null) {
            if (AttendanceBleProtocol.matchesVerdictTarget(verdictTarget, studentShortId, currentRollNumber)) {
                val isPollingOnline = auditPollingJob?.isActive == true
                if (!isPollingOnline) {
                    applyOrDeferStudentPhase(
                        StudentPhase.VERIFIED_PRESENT,
                        "Attendance Confirmed",
                        stopScan = true,
                        stopBcast = true
                    )
                } else {
                    studentStatusMessage = "Air verdict detected; confirming with server"
                }
                return
            }
            if (cleanMsg.startsWith("\\")) return
        } else if (cleanMsg.startsWith("\\")) {
            return
        }

        // Teacher Beacon — pre-filters mismatched semester for UX before server gate checks
        val beacon = AttendanceBleProtocol.parseTeacherBeacon(cleanMsg)
        if (beacon != null && studentPhase == StudentPhase.LISTENING_FOR_TEACHER && !studentJoinInProgress) {
            val profileSemester = SessionManager.default.currentUser?.semester
            if (beacon.semester != null && profileSemester != null && beacon.semester != profileSemester) {
                studentStatusMessage = "Nearby class is Semester ${beacon.semester} — your profile says Semester $profileSemester"
                return
            }
            collectBeaconCandidate(beacon.token, beacon.salt, rssi)
            return
        }

        // Peer Probe
        val peerId = if (studentPhase == StudentPhase.PROBING_NEIGHBORS) {
            AttendanceBleProtocol.parsePeerProbe(cleanMsg, detectedSessionId, studentShortId)
        } else null
        if (peerId != null) {
            val existing = rawDiscoveredPeers[peerId]
            val updatedPeer = if (existing != null) {
                existing.withSample(rssi)
            } else {
                PeerData(peerId).withSample(rssi)
            }
            rawDiscoveredPeers[peerId] = updatedPeer
            return
        }
    }

    // Audit Poll — polls up to 3min for completion and holds false failure during cognitive rescue
    fun startPollingForAudit(sessionId: String) {
        if (sessionId.isBlank() || sessionId == "----") return
        auditPollingJob?.cancel()
        auditPollingJob = viewModelScope.launch(Dispatchers.IO) {
            var attempts = 0
            var postCompletedAttempts = 0
            var nextDelayMs = 2000L
            while (isActive && attempts < 90) {
                attempts++
                delay(nextDelayMs)
                try {
                    val res = api.getSessionDetails(sessionId)
                    if (res.isSuccessful) {
                        val session = res.body()
                        if (session != null && session.status == "COMPLETED") {
                            postCompletedAttempts++
                            val currentUserId = SessionManager.default.currentUser?.id
                            val myRecord = session.records?.firstOrNull { rec ->
                                rec.bleDeviceId.equals(studentShortId, ignoreCase = true) ||
                                rec.bleDeviceId.endsWith(studentShortId, ignoreCase = true) ||
                                (rec.rollNumber != null && rec.rollNumber.equals(currentRollNumber, ignoreCase = true)) ||
                                (rec.rollNumber != null && rec.rollNumber.endsWith(studentShortId, ignoreCase = true)) ||
                                (currentUserId != null && rec.studentId == currentUserId)
                            }
                            val pendingCognitiveRescue = myRecord != null &&
                                myRecord.status == "COGNITIVE_CHALLENGE_FAILED" &&
                                chimpScore != null && (chimpScore as Int) >= 15 &&
                                postCompletedAttempts < 5
                            withContext(Dispatchers.Main) {
                                auditedRecord = myRecord
                                if (myRecord != null) {
                                    if (isVerified(myRecord.status)) {
                                        applyOrDeferStudentPhase(
                                            StudentPhase.VERIFIED_PRESENT,
                                            "Attendance Confirmed",
                                            stopScan = true,
                                            stopBcast = true
                                        )
                                    } else if (pendingCognitiveRescue) {
                                        // Cognitive Rescue — waits for late check-in when teacher finalized mid-game
                                        applyOrDeferStudentPhase(StudentPhase.WAITING_FOR_AUDIT, null)
                                    } else {
                                        val msg = when {
                                            myRecord.status == "COGNITIVE_CHALLENGE_FAILED" -> "Cognitive challenge failed"
                                            myRecord.status == "DIVIDED_ATTENTION_PROXY" -> "Divided attention proxy detected"
                                            myRecord.status == "CO_LOCATED_SAME_DESK_PROXY" -> "Desk co-location rejected"
                                            myRecord.status == "DUPLICATE_FACE_PROXY" -> "Duplicate face biometric rejected"
                                            myRecord.status == "NO_FACE_DETECTED" -> "No face detected in check-in"
                                            myRecord.status == "SALT_REJECTED" -> "In-room beacon verification failed"
                                            myRecord.status == "SPOOFER_REJECTED" && myRecord.verificationMethod == "SALT_REJECTED" -> "In-room beacon verification failed"
                                            myRecord.status == "SPOOFER_REJECTED" -> "Peer claims unconfirmed — please ask your instructor to review"
                                            myRecord.status == "UNVERIFIED" -> "Attendance not confirmed — instructor will verify"
                                            myRecord.status == "ISOLATED_FLAGGED" -> "Needs instructor confirmation"
                                            myRecord.status == "FLAGGED_WITNESSED" -> "Verified classmates witnessed you — instructor confirmation needed"
                                            else -> myRecord.remarks ?: "Attendance not confirmed"
                                        }
                                        applyOrDeferStudentPhase(StudentPhase.UNVERIFIED_FLAGGED, msg, startScan = true)
                                    }
                                } else {
                                    applyOrDeferStudentPhase(StudentPhase.UNVERIFIED_FLAGGED, "Attendance not confirmed", startScan = true)
                                }
                            }
                            if (isVerified(myRecord?.status)) {
                                break
                            }
                            if (pendingCognitiveRescue) {
                                nextDelayMs = 2000L
                            } else if (postCompletedAttempts >= 3) {
                                break
                            } else {
                                // Override Window — slows poll before stopping so immediate teacher overrides appear
                                nextDelayMs = 5000L
                            }
                        } else if (session?.status == "CANCELLED") {
                            withContext(Dispatchers.Main) {
                                handleSessionCancelled()
                            }
                            break
                        } else if (session?.status == "EXPIRED") {
                            withContext(Dispatchers.Main) {
                                handleSessionExpired()
                            }
                            break
                        }
                    }
                } catch (_: Exception) { }
            }
            // Poll Timeout — surfaces flagged state instead of spinning forever
            withContext(Dispatchers.Main) {
                if (studentPhase == StudentPhase.WAITING_FOR_AUDIT) {
                    studentPhase = StudentPhase.UNVERIFIED_FLAGGED
                    studentStatusMessage = "Audit confirmation timed out — please ask your instructor"
                    onStartScanning?.invoke()
                }
            }
        }
    }

    // Session Cancelled — resets capture state and resumes listening
    private fun handleSessionCancelled() {
        studentDiscoverySecondsRemaining = 0
        onStopBroadcasting?.invoke()
        rawDiscoveredPeers.clear()
        capturedFaceBase64 = null
        capturedFaceBytes = null
        capturedBackupFaceBase64 = null
        earlyFaceVerified = false
        chimpScore = null
        chimpChallengeFailed = false
        auditedRecord = null
        invalidateBeaconLatch()
        detectedSessionId = "----"
        detectedSessionSalt = "------"
        studentPhase = StudentPhase.LISTENING_FOR_TEACHER
        studentStatusMessage = "Session cancelled by instructor — waiting for a new session"
        onSwitchScanLatency?.invoke(true)
        ensureListeningWatchdog()
        onStartScanning?.invoke()
    }

    // Session Expired — resumes listening so students do not hang on expired sessions
    private fun handleSessionExpired() {
        studentDiscoverySecondsRemaining = 0
        onStopBroadcasting?.invoke()
        rawDiscoveredPeers.clear()
        capturedFaceBase64 = null
        capturedFaceBytes = null
        capturedBackupFaceBase64 = null
        earlyFaceVerified = false
        chimpScore = null
        chimpChallengeFailed = false
        auditedRecord = null
        invalidateBeaconLatch()
        detectedSessionId = "----"
        detectedSessionSalt = "------"
        studentPhase = StudentPhase.LISTENING_FOR_TEACHER
        studentStatusMessage = "Session expired before the audit completed — please ask your instructor"
        onSwitchScanLatency?.invoke(true)
        ensureListeningWatchdog()
        onStartScanning?.invoke()
    }

    // Teardown — cancels timers/jobs and nulls Activity-bound radio lambdas to prevent leaks
    override fun onCleared() {
        super.onCleared()
        teacherTimer?.cancel()
        teacherTimer = null
        listeningCapJob?.cancel()
        listeningCapJob = null
        scheduleTickJob?.cancel()
        scheduleTickJob = null
        uploadJob?.cancel()
        uploadJob = null
        postGameFallbackJob?.cancel()
        postGameFallbackJob = null
        teardownJob?.cancel()
        teardownJob = null
        heatmapFetchJob?.cancel()
        heatmapFetchJob = null
        teacherStudentsJob?.cancel()
        teacherStudentsJob = null
        teacherStudentHeatmapJob?.cancel()
        teacherStudentHeatmapJob = null
        detailFetchJob?.cancel()
        detailFetchJob = null
        finalizedRefreshJob?.cancel()
        finalizedRefreshJob = null
        stopAirVerdicts()
        auditPollingJob?.cancel()
        auditPollingJob = null
        releaseProbingWakeLock()
        onStartBroadcasting = null
        onStopBroadcasting = null
        onStartScanning = null
        onStopScanning = null
        onSwitchScanLatency = null
    }
}

// Finalize Recovery — retries transient drops and reads session details if timer already completed it
internal suspend fun finalizeSessionWithRecovery(
    retryDelaysMs: List<Long> = listOf(1200L, 2500L, 4000L),
    isCancelled: () -> Boolean = { false },
    onRetryAttempt: suspend (attemptNumber: Int) -> Unit = {},
    delayFn: suspend (Long) -> Unit = { ms -> delay(ms) },
    runAuditAndFinalize: suspend () -> NetworkResult<AttendanceSessionResponse>,
    fetchSessionDetails: suspend () -> NetworkResult<AttendanceSessionResponse>
): NetworkResult<AttendanceSessionResponse> {
    var result = runAuditAndFinalize()
    for ((index, waitMs) in retryDelaysMs.withIndex()) {
        if (isCancelled() || !isTransientFinalizationFailure(result)) break
        onRetryAttempt(index + 1)
        delayFn(waitMs)
        if (isCancelled()) return result
        result = runAuditAndFinalize()
    }

    if (!isCancelled() && isTransientFinalizationFailure(result)) {
        val detailsResult = fetchSessionDetails()
        if (detailsResult is NetworkResult.Success) {
            if (detailsResult.data.status.equals("COMPLETED", ignoreCase = true)) {
                return detailsResult
            }
            if (!isCancelled()) {
                return runAuditAndFinalize()
            }
        }
    }
    return result
}

// Transient Check
private fun <T> isTransientFinalizationFailure(result: NetworkResult<T>): Boolean {
    return result is NetworkResult.Exception ||
        (result as? NetworkResult.Error)?.code?.let { it in 500..599 || it == 408 || it == 429 } == true
}
