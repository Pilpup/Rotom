package com.attendance.ble.shell

import android.os.Build
import android.os.SystemClock
import android.util.Base64
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.EventNote
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.college.core.model.Role
import com.college.core.model.User
import com.college.core.network.NetworkResult
import com.college.core.network.ServerConfigManager
import com.college.core.network.SessionManager
import com.college.core.network.repository.AuthRepository
import com.college.core.ui.components.AppDivider
import com.college.core.ui.components.AppProfileCard
import com.college.core.ui.components.AppSearchPill
import com.college.core.ui.components.GlassJewelBadge
import com.college.core.ui.components.GlassSurface
import com.college.core.ui.components.pauseBackgroundWhileScrolling
import com.college.core.ui.components.profileAccentColor
import com.college.core.ui.components.OneUiPressSpring
import com.college.core.ui.components.clearAvatarCache
import com.college.core.ui.components.clearGlassCache
import com.college.core.ui.components.connectedCardSliceShape
import com.college.core.ui.components.connectedSliceEdge
import com.college.core.ui.components.rememberLatchedPressedState
import com.college.core.ui.components.ProfilePhotoPreviewDialog
import com.college.core.ui.components.PokemonTrainerCard
import com.college.core.ui.components.GlassDivider
import com.college.core.ui.components.DialogDimEffect
import com.college.core.ui.components.PauseBackgroundWhileMounted
import com.college.core.ui.components.TopDangerAmbientOverlay
import com.college.core.ui.components.rememberHoldDragController
import com.college.core.ui.theme.AppTheme
import com.college.feature.attendance.AttendanceDashboardCard
import com.college.feature.attendance.network.AttendanceApiClient
import com.college.feature.library.LibraryDashboardCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Main dashboard home screen
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    user: User?,
    onNavigate: (String) -> Unit,
    // R8: sign-out is routed through the ViewModel logout so the server-side
    // token revocation (chunk 7 route) actually fires; the direct endSession
    // fallback keeps the shell usable standalone
    onRequestSignOut: (() -> Unit)? = null
) {
    var showAccountDialog by remember { mutableStateOf(false) }
    var isAboutExpanded by remember { mutableStateOf(false) }
    var aboutSecretTaps by remember { mutableIntStateOf(0) }
    var aboutGraphTaps by remember { mutableIntStateOf(0) }
    var lastAboutGraphTapMs by remember { mutableLongStateOf(0L) }
    var showServerUrlDialog by remember { mutableStateOf(false) }
    var showGraphEngineDialog by remember { mutableStateOf(false) }
    var showDevActingDialog by remember { mutableStateOf(false) }
    var showPhotoPreview by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    // R8 (review §3.3): the unmasked account is collected state now — the old
    // direct getter re-parsed Gson JSON from prefs on every recomposition and
    // could render a stale developer badge.
    val realUser by SessionManager.default.realUser.collectAsState()

    val colors = AppTheme.colors
    val featureItems = remember(user, colors) {
        buildList {
            add(
                FeatureItem("Attendance", Icons.AutoMirrored.Filled.FactCheck, colors.featureAttendance) {
                    if (user != null) onNavigate(AttendanceDashboardCard.NAV_ROUTE) else onNavigate("auth")
                }
            )
            if (user?.hasRole(Role.STUDENT) == true) {
                add(
                    FeatureItem("My Attendance", Icons.Default.CalendarMonth, colors.featureMyAttendance) {
                        onNavigate(AttendanceDashboardCard.MY_ATTENDANCE_ROUTE)
                    }
                )
            }
            if (user?.canTakeAttendance() == true) {
                add(
                    FeatureItem("Older Sessions", Icons.Default.History, colors.featureOlderSessions) {
                        onNavigate("${AttendanceDashboardCard.NAV_ROUTE}/older")
                    }
                )
                add(
                    FeatureItem("Students", Icons.Default.Groups, colors.featureStudents) {
                        onNavigate(AttendanceDashboardCard.TEACHER_STUDENTS_ROUTE)
                    }
                )
                // HOD-only: the department queue endpoint rejects every other
                // role with 403 ("Only the HOD can view leave applications"),
                // so teachers landing here only ever saw an error banner.
                if (user.hasRole(Role.HOD)) {
                    add(
                        FeatureItem("Leave Approvals", Icons.Default.EventAvailable, colors.featureLeaveApprovals) {
                            onNavigate("leave_approvals")
                        }
                    )
                }
            }
            if (user?.hasRole(Role.STUDENT) == true) {
                add(
                    FeatureItem("Leave Application", Icons.AutoMirrored.Filled.EventNote, colors.featureLeaveApplication) {
                        onNavigate("leave_application")
                    }
                )
            }
            add(
                FeatureItem("Library", Icons.AutoMirrored.Filled.MenuBook, colors.featureLibrary) {
                    if (user != null) onNavigate(LibraryDashboardCard.NAV_ROUTE) else onNavigate("auth")
                }
            )
            add(
                FeatureItem("Account", Icons.Default.Person, colors.featureAccount) {
                    if (user != null) {
                        showAccountDialog = true
                    } else {
                        onNavigate("auth")
                    }
                }
            )
        }
    }

    val visibleFeatures = remember(searchQuery, featureItems) {
        if (searchQuery.isBlank()) {
            featureItems.filter { it.title != "Account" }
        } else {
            featureItems.filter {
                it.title.contains(searchQuery, ignoreCase = true)
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
    ) {
        val screenHeight = maxHeight
        val viewingAreaHeight = (screenHeight * 0.28f).coerceIn(180.dp, 250.dp)
        val homeScrollState = rememberScrollState()

        // Main content column shifted down for one-handed reach without scrolling
        Column(
            modifier = Modifier
                .fillMaxSize()
                .pauseBackgroundWhileScrolling(homeScrollState)
                .padding(horizontal = 16.dp)
                .verticalScroll(homeScrollState),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Viewing area displaying Rotom title
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(viewingAreaHeight),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Rotom",
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppTheme.colors.textPrimary,
                    letterSpacing = (-0.6).sp
                )
            }

            val activeRole = user?.primaryRole ?: user?.roles?.firstOrNull() ?: Role.STUDENT
            val activeRoleLabel = when (activeRole) {
                Role.TEACHER -> "Teacher"
                Role.HOD -> "HOD"
                Role.STUDENT -> "Student"
                Role.STAFF -> "Staff"
                Role.DEVELOPER -> "Developer"
            }

            // User account profile card opening account modal when authenticated or auth screen when logged out
            AppProfileCard(
                name = user?.name ?: "Account",
                subtitle = if (user != null) {
                    "$activeRoleLabel • ${user.collegeCode ?: "ITG"} • ${user.rollNumber ?: user.email}"
                } else {
                    "Sign in or create profile"
                },
                initial = user?.name,
                avatarBg = if (user != null) AppTheme.colors.accentOrange else AppTheme.colors.primaryPurple,
                photoUrl = user?.profilePhotoUrl,
                onPhotoClick = { if (user?.profilePhotoUrl != null) showPhotoPreview = true },
                border = null,
                glass = true,
                onClick = {
                    if (user != null) {
                        showAccountDialog = true
                    } else {
                        onNavigate("auth")
                    }
                }
            )

            // Campus features card group rendered as connected slices so pressing/holding
            // any item shrinks that slice horizontally inside the island (matching Older Sessions).
            Column(modifier = Modifier.fillMaxWidth()) {
                if (visibleFeatures.isEmpty()) {
                    GlassSurface(
                        shape = RoundedCornerShape(28.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No matching features",
                                fontSize = 14.sp,
                                color = AppTheme.colors.textSecondary
                            )
                        }
                    }
                } else {
                    visibleFeatures.forEachIndexed { index, item ->
                        val rowInteraction = remember { MutableInteractionSource() }
                        val rowPressed by rememberLatchedPressedState(rowInteraction)
                        val iconBadgeScale by animateFloatAsState(
                            targetValue = if (rowPressed) 1.12f else 1f,
                            animationSpec = OneUiPressSpring,
                            label = "home_feature_badge_scale"
                        )
                        GlassSurface(
                            shape = connectedCardSliceShape(index, visibleFeatures.size, 28.dp),
                            sliceEdge = connectedSliceEdge(index, visibleFeatures.size),
                            sliceCornerRadius = 28.dp,
                            interactionSource = rowInteraction,
                            onClick = item.onClick,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (index > 0) AppDivider(glass = true)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 13.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val badgeMod = if (rowPressed || iconBadgeScale != 1f) {
                                        Modifier.graphicsLayer {
                                            scaleX = iconBadgeScale
                                            scaleY = iconBadgeScale
                                        }
                                    } else {
                                        Modifier
                                    }
                                    GlassJewelBadge(
                                        accent = item.iconBg,
                                        size = 36.dp,
                                        modifier = badgeMod
                                    ) {
                                        Icon(
                                            imageVector = item.icon,
                                            contentDescription = item.title,
                                            tint = item.iconBg,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(14.dp))
                                    Text(
                                        text = item.title,
                                        fontSize = 16.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.textPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = colors.textSecondary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Expandable application information group
            val aboutChevronRotation by animateFloatAsState(
                targetValue = if (isAboutExpanded) 180f else 0f,
                animationSpec = tween(durationMillis = 150),
                label = "about_chevron_rotation"
            )
            val aboutInteraction = remember { MutableInteractionSource() }
            val aboutPressed by rememberLatchedPressedState(aboutInteraction)
            val aboutBadgeScale by animateFloatAsState(
                targetValue = if (aboutPressed) 1.12f else 1f,
                animationSpec = OneUiPressSpring,
                label = "home_about_badge_scale"
            )

            GlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                interactionSource = aboutInteraction,
                onClick = {
                    if (user?.canTakeAttendance() == true) {
                        val now = SystemClock.elapsedRealtime()
                        aboutGraphTaps = if (now - lastAboutGraphTapMs > 2500L) 1 else aboutGraphTaps + 1
                        lastAboutGraphTapMs = now
                        if (aboutGraphTaps >= 3) {
                            aboutGraphTaps = 0
                            isAboutExpanded = false
                            aboutSecretTaps = 0
                            showGraphEngineDialog = true
                        } else {
                            isAboutExpanded = !isAboutExpanded
                            if (!isAboutExpanded) aboutSecretTaps = 0
                        }
                    } else {
                        isAboutExpanded = !isAboutExpanded
                        if (!isAboutExpanded) aboutSecretTaps = 0
                    }
                }
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val aboutBadgeMod = if (aboutPressed || aboutBadgeScale != 1f) {
                            Modifier.graphicsLayer {
                                scaleX = aboutBadgeScale
                                scaleY = aboutBadgeScale
                            }
                        } else {
                            Modifier
                        }
                        GlassJewelBadge(
                            accent = colors.featureAbout,
                            size = 36.dp,
                            modifier = aboutBadgeMod
                        ) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = "About",
                                tint = colors.featureAbout,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "About",
                                fontSize = 16.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "v1.0",
                                fontSize = 12.sp,
                                color = colors.textSecondary
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = if (isAboutExpanded) "Collapse" else "Expand",
                            tint = colors.textSecondary,
                            modifier = Modifier
                                .size(22.dp)
                                .rotate(aboutChevronRotation)
                        )
                    }

                    AnimatedVisibility(
                        visible = isAboutExpanded,
                        enter = expandVertically(animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)) +
                            fadeIn(animationSpec = tween(durationMillis = 180)),
                        exit = shrinkVertically(animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)) +
                            fadeOut(animationSpec = tween(durationMillis = 140))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp, top = 2.dp)
                        ) {
                            GlassDivider(modifier = Modifier.padding(bottom = 12.dp))

                            // Gratitude message (5 taps or long-press opens hidden server URL override)
                            val secretInteraction = remember { MutableInteractionSource() }
                            Text(
                                text = "Thank you for using our app",
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppTheme.colors.textSecondary,
                                modifier = Modifier.combinedClickable(
                                    interactionSource = secretInteraction,
                                    indication = null,
                                    onClick = {
                                        aboutSecretTaps++
                                        if (aboutSecretTaps >= 5) {
                                            aboutSecretTaps = 0
                                            showServerUrlDialog = true
                                        }
                                    },
                                    onLongClick = {
                                        aboutSecretTaps = 0
                                        showServerUrlDialog = true
                                    }
                                )
                            )
                        }
                    }
                }
            }

            // Bottom clearance above floating search bar
            Spacer(modifier = Modifier.height(72.dp))
        }

        // Floating search pill pinned at bottom
        AppSearchPill(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = "Search feature",
            modifier = Modifier.align(Alignment.BottomCenter),
            glass = true
        )
    }

    // Modal dialogs
    if (showAccountDialog) {
        PokemonTrainerCardDialog(
            user = user,
            onDismiss = { showAccountDialog = false },
            onNavigateAuth = {
                showAccountDialog = false
                onNavigate("auth")
            },
            onSignOut = {
                clearAvatarCache()
                clearGlassCache()
                onRequestSignOut?.invoke() ?: SessionManager.default.endSession()
                showAccountDialog = false
            },
            onRoleClick = if (realUser?.isDeveloper() == true) {
                { showDevActingDialog = true }
            } else null,
            onPhotoClick = if (user?.profilePhotoUrl != null) {
                { showPhotoPreview = true }
            } else null
        )
    }

    if (showDevActingDialog) {
        DevActingDialog(
            onDismiss = { showDevActingDialog = false }
        )
    }

    if (showServerUrlDialog) {
        TemporaryServerUrlDialog(
            onDismiss = { showServerUrlDialog = false }
        )
    }

    if (showGraphEngineDialog && user?.canTakeAttendance() == true) {
        GraphEngineDialog(
            onDismiss = { showGraphEngineDialog = false }
        )
    }

    if (showPhotoPreview && user?.profilePhotoUrl != null) {
        ProfilePhotoPreviewDialog(
            url = user.profilePhotoUrl,
            name = user.name,
            onDismiss = { showPhotoPreview = false }
        )
    }
}

// Pokemon 2D Game inspired Trainer Card modal popup with hold-to-drag sign-out drop zone
@Composable
private fun PokemonTrainerCardDialog(
    user: User?,
    onDismiss: () -> Unit,
    onNavigateAuth: () -> Unit,
    onSignOut: () -> Unit,
    onRoleClick: (() -> Unit)? = null,
    onPhotoClick: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var isUploading by remember { mutableStateOf(false) }
    var photoError by remember { mutableStateOf<String?>(null) }
    var cropBytes by remember { mutableStateOf<ByteArray?>(null) }

    var isAvatarTouched by remember { mutableStateOf(false) }
    var isDraggingCard by remember { mutableStateOf(false) }
    var inDropZone by remember { mutableStateOf(false) }
    val dragController = rememberHoldDragController()
    val cardScale by animateFloatAsState(
        targetValue = when {
            isDraggingCard && inDropZone -> 0.92f
            isDraggingCard -> 1.04f
            else -> 1f
        },
        animationSpec = tween(durationMillis = 140),
        label = "trainer_card_drag_scale"
    )

    fun uploadPhoto(bytes: ByteArray) {
        isUploading = true
        photoError = null
        scope.launch(Dispatchers.IO) {
            try {
                val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                val result = AuthRepository.default.uploadProfilePhoto(base64)
                withContext(Dispatchers.Main) {
                    isUploading = false
                    when (result) {
                        is NetworkResult.Success<*> -> photoError = null
                        is NetworkResult.Error -> photoError = result.message
                        is NetworkResult.Exception ->
                            photoError = result.throwable.message ?: "Upload failed"
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    isUploading = false
                    photoError = e.message ?: "Upload failed"
                }
            }
        }
    }

    fun deletePhoto() {
        isUploading = true
        photoError = null
        scope.launch(Dispatchers.IO) {
            try {
                val result = AuthRepository.default.deleteProfilePhoto()
                withContext(Dispatchers.Main) {
                    isUploading = false
                    when (result) {
                        is NetworkResult.Success<*> -> {
                            clearAvatarCache()
                            clearGlassCache()
                            photoError = null
                        }
                        is NetworkResult.Error -> photoError = result.message
                        is NetworkResult.Exception ->
                            photoError = result.throwable.message ?: "Failed to remove photo"
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    isUploading = false
                    photoError = e.message ?: "Failed to remove photo"
                }
            }
        }
    }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        photoError = null
        scope.launch(Dispatchers.IO) {
            try {
                val maxBytes = 20L * 1024L * 1024L
                val declaredLen = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
                if (declaredLen > maxBytes) {
                    throw IllegalStateException("Image is too large (20 MB limit)")
                }
                val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val read = stream.read(buf)
                        if (read < 0) break
                        total += read
                        if (total > maxBytes) {
                            throw IllegalStateException("Image is too large (20 MB limit)")
                        }
                        out.write(buf, 0, read)
                    }
                    out.toByteArray()
                } ?: throw IllegalStateException("Could not read the selected image")
                withContext(Dispatchers.Main) { cropBytes = bytes }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { photoError = e.message ?: "Could not read image" }
            }
        }
    }

    PauseBackgroundWhileMounted()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val dialogView = LocalView.current
        DisposableEffect(dialogView) {
            val window = (dialogView.parent as? DialogWindowProvider)?.window
            if (window != null) {
                WindowCompat.setDecorFitsSystemWindows(window, false)
                @Suppress("DEPRECATION")
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                @Suppress("DEPRECATION")
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
                window.setDimAmount(0.78f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    window.attributes = window.attributes.apply {
                        blurBehindRadius = 48
                    }
                }
            }
            onDispose {}
        }

        BoxWithConstraints(
            modifier = Modifier.fillMaxSize()
        ) {
            val dropThresholdPx = -(constraints.maxHeight * 0.35f)

            // Constant-enabled sibling dismiss layer so drag state changes never reset pointer modifiers
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        if (!isDraggingCard) onDismiss()
                    }
            )

            // Reactive red ambient occlusion glow along top edge while holding & dragging up
            TopDangerAmbientOverlay(
                visible = isDraggingCard,
                pullFraction = { ((-dragController.offset.y) / (-dropThresholdPx)).coerceIn(0f, 1f) }
            )

            // Centered draggable trainer card: pointerInput stays on the stationary outer Box
            // while translation/scale animate strictly on the inner graphicsLayer Box.
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .widthIn(max = 420.dp)
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(user != null, dropThresholdPx) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                if (isAvatarTouched) return@awaitEachGesture

                                // Signed-out guests just tap to dismiss cleanly
                                if (user == null) {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (change.changedToUp()) {
                                            if (!change.isConsumed) onDismiss()
                                            break
                                        }
                                    }
                                    return@awaitEachGesture
                                }

                                // Forgiving 260ms hold (with 24.dp thumb-wobble tolerance) vs quick tap-to-dismiss
                                val holdMs = 260L
                                val maxPreHoldSlopPx = 24.dp.toPx()
                                val startTimeMs = System.currentTimeMillis()
                                var aborted = false

                                while (System.currentTimeMillis() - startTimeMs < holdMs) {
                                    val remainingMs = (holdMs - (System.currentTimeMillis() - startTimeMs)).coerceAtLeast(1L)
                                    val event = withTimeoutOrNull(remainingMs) { awaitPointerEvent() } ?: break
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                    if (change == null || !change.pressed) {
                                        if (change != null && !change.isConsumed &&
                                            (change.position - down.position).getDistance() < 16.dp.toPx()
                                        ) {
                                            onDismiss()
                                        }
                                        aborted = true
                                        break
                                    }
                                    if ((change.position - down.position).getDistance() > maxPreHoldSlopPx || isAvatarTouched) {
                                        aborted = true
                                        break
                                    }
                                }

                                if (aborted || isAvatarTouched) return@awaitEachGesture

                                isDraggingCard = true
                                inDropZone = false
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                var currentDrag = dragController.offset
                                dragController.beginDrag(currentDrag)

                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) {
                                            change.consume()
                                            break
                                        }
                                        val delta = change.positionChange()
                                        change.consume()
                                        if (delta != Offset.Zero) {
                                            currentDrag = Offset(
                                                x = (currentDrag.x + delta.x).coerceIn(-220f, 220f),
                                                y = currentDrag.y + delta.y
                                            )
                                            dragController.updateDrag(currentDrag)
                                            val inside = currentDrag.y <= dropThresholdPx
                                            if (inside != inDropZone) {
                                                inDropZone = inside
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        }
                                    }
                                } finally {
                                    val shouldSignOut = inDropZone
                                    isDraggingCard = false
                                    inDropZone = false
                                    if (shouldSignOut) {
                                        dragController.snapZeroImmediate()
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onSignOut()
                                    } else {
                                        scope.launch {
                                            dragController.springBack()
                                        }
                                    }
                                }
                            }
                        }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                translationX = dragController.offset.x
                                translationY = dragController.offset.y
                                scaleX = cardScale
                                scaleY = cardScale
                                rotationZ = (dragController.offset.x / 42f).coerceIn(-6f, 6f)
                            }
                    ) {
                        PokemonTrainerCard(
                            user = user,
                            onClick = null,
                            onRoleClick = onRoleClick,
                            onPhotoClick = onPhotoClick,
                            onPhotoDoubleClick = if (user != null && !isUploading) {
                                { pickPhoto.launch("image/*") }
                            } else {
                                null
                            },
                            onPhotoLongClick = if (user?.profilePhotoUrl != null && !isUploading) {
                                { deletePhoto() }
                            } else {
                                null
                            },
                            onAvatarTouchActive = { active -> isAvatarTouched = active }
                        )
                    }
                }

                if (user != null) {
                    if (isUploading) {
                        CircularProgressIndicator(
                            color = AppTheme.colors.primaryPurple,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    photoError?.let { message ->
                        Text(text = message, color = AppTheme.colors.dangerRed, fontSize = 12.sp)
                    }
                } else {
                    Button(
                        onClick = onNavigateAuth,
                        colors = ButtonDefaults.buttonColors(containerColor = AppTheme.colors.primaryPurple),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Sign In", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    cropBytes?.let { bytes ->
        PhotoCropDialog(
            sourceBytes = bytes,
            onCancel = { cropBytes = null },
            onConfirm = { cropped ->
                cropBytes = null
                uploadPhoto(cropped)
            }
        )
    }
}


// DEVELOPER-only acting-role selector: wears a role on the client lens so
// developer accounts can preview student, teacher and staff flows end to end.
// Server-side sees the real account (DEVELOPER clears require_* everywhere),
// so no student data holes open — this is purely a UI lens.
@Composable
private fun DevActingDialog(onDismiss: () -> Unit) {
    val colors = AppTheme.colors
    val accent = profileAccentColor()
    val acting by SessionManager.default.actingRole.collectAsState()
    val real by SessionManager.default.realUser.collectAsState()
    val roles = listOf(Role.STUDENT, Role.TEACHER, Role.HOD, Role.STAFF, Role.DEVELOPER)

    PauseBackgroundWhileMounted()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        DialogDimEffect(0.32f)

        GlassSurface(
            shape = RoundedCornerShape(28.dp),
            frosted = true,
            backdropBlur = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Dev: act as role",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = "Local preview only — the server continues to authorize your real DEVELOPER account.",
                    fontSize = 12.sp,
                    color = colors.textSecondary
                )

                Column(modifier = Modifier.fillMaxWidth()) {
                    roles.forEachIndexed { index, role ->
                        val isActive = acting == role
                        GlassSurface(
                            shape = connectedCardSliceShape(index, roles.size, 28.dp),
                            sliceEdge = connectedSliceEdge(index, roles.size),
                            sliceCornerRadius = 28.dp,
                            nested = true,
                            onClick = {
                                SessionManager.default.setActingRole(role)
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (index > 0) AppDivider(glass = true, startIndent = 16.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (isActive) Modifier.background(accent.copy(alpha = 0.16f))
                                            else Modifier
                                        )
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    val label = role.name.lowercase().replaceFirstChar { it.uppercase() }
                                    Text(
                                        text = if (isActive) "Acting: $label" else "Act as $label",
                                        fontSize = 14.5.sp,
                                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isActive) accent else colors.textPrimary
                                    )
                                    if (isActive) {
                                        Text(
                                            text = "✓",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = accent
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Text(
                    text = "Real account: ${real?.primaryRole?.name?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "unknown"}",
                    fontSize = 11.5.sp,
                    color = colors.textSecondary
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Close", color = colors.textSecondary)
                    }
                    TextButton(onClick = {
                        SessionManager.default.setActingRole(null)
                        onDismiss()
                    }) {
                        Text("Back to real role", color = accent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun TemporaryServerUrlDialog(onDismiss: () -> Unit) {
    val colors = AppTheme.colors
    val accent = profileAccentColor()
    val currentUrl by ServerConfigManager.default.activeBaseUrlFlow.collectAsState()
    var urlInput by remember(currentUrl) {
        mutableStateOf(if (ServerConfigManager.default.isOverrideActive) currentUrl else "")
    }
    var errorText by remember { mutableStateOf<String?>(null) }

    PauseBackgroundWhileMounted()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        DialogDimEffect(0.32f)

        GlassSurface(
            shape = RoundedCornerShape(28.dp),
            frosted = true,
            backdropBlur = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Server URL (Temporary)",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = if (ServerConfigManager.default.isOverrideActive) {
                        "Custom override active (falls back to Render if unavailable). Default: ${ServerConfigManager.DEFAULT_BASE_URL}"
                    } else {
                        "Default: Render server. Enter an https:// tunnel URL below (falls back to Render if unreachable)."
                    },
                    fontSize = 12.sp,
                    color = colors.textSecondary
                )

                OutlinedTextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it
                        errorText = null
                    },
                    singleLine = true,
                    placeholder = { Text("https://....trycloudflare.com", fontSize = 13.sp) },
                    isError = errorText != null,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = accent,
                        unfocusedBorderColor = colors.textSecondary.copy(alpha = 0.35f),
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary,
                        cursorColor = accent
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                errorText?.let { err ->
                    Text(
                        text = err,
                        fontSize = 12.sp,
                        color = Color(0xFFF87171)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = {
                        ServerConfigManager.default.clearOverrideUrl()
                        clearAvatarCache()
                        onDismiss()
                    }) {
                        Text("Reset", color = colors.textSecondary)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onDismiss) {
                            Text("Cancel", color = colors.textSecondary)
                        }
                        Button(
                            onClick = {
                                val res = ServerConfigManager.default.setOverrideUrl(urlInput)
                                if (res.isSuccess) {
                                    clearAvatarCache()
                                    onDismiss()
                                } else {
                                    errorText = res.exceptionOrNull()?.message ?: "Invalid URL"
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = accent)
                        ) {
                            Text("Save", color = Color.Black, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

private data class GraphEngineOption(
    val version: String,
    val title: String,
    val subtitle: String
)

private val GRAPH_ENGINE_OPTIONS = listOf(
    GraphEngineOption("4.2", "Graph Engine v4.2", "Dual-regime Louvain + Spatial Grid (default)"),
    GraphEngineOption("3.1", "Graph Engine v3.1", "Legacy Louvain mesh baseline")
)

@Composable
private fun GraphEngineDialog(onDismiss: () -> Unit) {
    val colors = AppTheme.colors
    val accent = profileAccentColor()
    val scope = rememberCoroutineScope()

    var activeVersion by remember { mutableStateOf<String?>(null) }
    var configuredVersion by remember { mutableStateOf<String?>(null) }
    var runtimeOverride by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var statusText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        isLoading = true
        errorText = null
        when (val res = AttendanceApiClient.getGraphEngine()) {
            is NetworkResult.Success -> {
                activeVersion = res.data.activeVersion
                configuredVersion = res.data.configuredVersion
                runtimeOverride = res.data.runtimeOverride
            }
            is NetworkResult.Error -> {
                errorText = res.message
            }
            is NetworkResult.Exception -> {
                errorText = res.throwable.message ?: "Unable to reach server"
            }
        }
        isLoading = false
    }

    fun selectVersion(targetVersion: String?) {
        if (isLoading || isSaving) return
        scope.launch {
            isSaving = true
            errorText = null
            statusText = null
            when (val res = AttendanceApiClient.switchGraphEngine(targetVersion)) {
                is NetworkResult.Success -> {
                    activeVersion = res.data.activeVersion
                    configuredVersion = res.data.configuredVersion
                    runtimeOverride = res.data.runtimeOverride
                    statusText = if (res.data.runtimeOverride != null) {
                        "Backend switched to v${res.data.activeVersion}"
                    } else {
                        "Using server default v${res.data.activeVersion}"
                    }
                }
                is NetworkResult.Error -> {
                    errorText = res.message
                }
                is NetworkResult.Exception -> {
                    errorText = res.throwable.message ?: "Switch failed"
                }
            }
            isSaving = false
        }
    }

    PauseBackgroundWhileMounted()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        DialogDimEffect(0.32f)

        GlassSurface(
            shape = RoundedCornerShape(28.dp),
            frosted = true,
            backdropBlur = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Graph Engine",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    if (isLoading || isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = accent
                        )
                    }
                }

                Text(
                    text = if (activeVersion != null) {
                        "Server active: v$activeVersion" +
                            (configuredVersion?.let { " (default v$it)" } ?: "")
                    } else {
                        "Select backend BLE mesh verification engine for upcoming audits."
                    },
                    fontSize = 12.sp,
                    color = colors.textSecondary
                )

                Column(modifier = Modifier.fillMaxWidth()) {
                    GRAPH_ENGINE_OPTIONS.forEachIndexed { index, option ->
                        val isActive = activeVersion == option.version
                        GlassSurface(
                            shape = connectedCardSliceShape(index, GRAPH_ENGINE_OPTIONS.size, 28.dp),
                            sliceEdge = connectedSliceEdge(index, GRAPH_ENGINE_OPTIONS.size),
                            sliceCornerRadius = 28.dp,
                            nested = true,
                            onClick = { selectVersion(option.version) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (index > 0) AppDivider(glass = true, startIndent = 16.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (isActive) Modifier.background(accent.copy(alpha = 0.16f))
                                            else Modifier
                                        )
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = option.title,
                                            fontSize = 14.5.sp,
                                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isActive) accent else colors.textPrimary
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = option.subtitle,
                                            fontSize = 11.5.sp,
                                            color = colors.textSecondary
                                        )
                                    }
                                    if (isActive) {
                                        Text(
                                            text = "✓",
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = accent
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                statusText?.let { msg ->
                    Text(
                        text = msg,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = accent
                    )
                }

                errorText?.let { err ->
                    Text(
                        text = err,
                        fontSize = 12.sp,
                        color = Color(0xFFF87171)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = { selectVersion(null) },
                        enabled = !isLoading && !isSaving && runtimeOverride != null
                    ) {
                        Text(
                            text = "Reset default",
                            color = if (!isLoading && !isSaving && runtimeOverride != null) {
                                colors.textSecondary
                            } else {
                                colors.textSecondary.copy(alpha = 0.4f)
                            }
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Close", color = accent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

// Feature item for the campus features island
private data class FeatureItem(
    val title: String,
    val icon: ImageVector,
    val iconBg: Color,
    val onClick: () -> Unit
)
