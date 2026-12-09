package com.attendance.ble.shell

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalTextInputService
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.college.core.model.CollegeAcademicConfig
import com.college.core.model.Role
import com.college.core.network.NetworkResult
import com.college.core.network.model.RegisterCompleteRequest
import com.college.core.network.model.RegisterRequest
import com.college.core.network.model.TokenResponse
import com.college.core.network.repository.AuthRepository
import com.college.core.network.repository.CollegeRepository
import com.college.core.ui.components.AppDropdownField
import com.college.core.ui.components.AppHeader
import com.college.core.ui.components.CollapsingHeaderScaffold
import com.college.core.ui.components.GlassGlowButton
import com.college.core.ui.components.GlassSurface
import com.college.core.ui.components.glassButtonTransition
import com.college.core.ui.components.oneUiSpringClickable
import com.college.core.ui.components.profileAccentColor
import com.college.core.ui.components.AppTextField
import com.college.core.ui.components.appScrollbar
import com.college.core.ui.components.appTextFieldColors
import com.college.core.ui.components.rememberCollapsingHeaderState
import com.college.core.ui.components.verticalEdgeFade
import com.college.core.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// Authentication flow steps
private enum class AuthStep {
    CREDENTIALS,
    OTP_VERIFICATION,
    REGISTER_PROFILE
}

private enum class OtpVisualStatus {
    IDLE,
    VERIFYING,
    SUCCESS,
    ERROR
}

// Dedicated full-screen authentication interface
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun AuthScreen(
    onBack: () -> Unit,
    onAuthSuccess: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    var currentStep by remember { mutableStateOf(AuthStep.CREDENTIALS) }
    var isRegisterMode by remember { mutableStateOf(false) }
    var isAuthLoading by remember { mutableStateOf(false) }
    var authErrorText by remember { mutableStateOf<String?>(null) }
    var pendingEmail by remember { mutableStateOf("") }
    var emailInput by remember { mutableStateOf("") }
    var otpInput by remember { mutableStateOf("") }
    var otpStatus by remember { mutableStateOf(OtpVisualStatus.IDLE) }
    var pendingVerifiedSession by remember { mutableStateOf<TokenResponse?>(null) }
    var pendingRegistrationToken by remember { mutableStateOf<String?>(null) }
    var otpErrorPulseKey by remember { mutableIntStateOf(0) }
    var verifiedBoxCount by remember { mutableIntStateOf(0) }
    var resendCooldown by remember { mutableIntStateOf(0) }
    var cooldownJob by remember { mutableStateOf<Job?>(null) }

    var publicColleges by remember {
        mutableStateOf(CollegeRepository.default.cachedPublicColleges())
    }
    LaunchedEffect(Unit) {
        val fresh = withContext(Dispatchers.IO) {
            CollegeRepository.default.fetchPublicColleges()
        }
        if (fresh is NetworkResult.Success && fresh.data.isNotEmpty()) {
            publicColleges = fresh.data
        }
    }

    // BOOKMARK(college-auth): Approach #3 — automatically resolve college from student/faculty
    // institutional email domain when `email_domains` are configured; fall back to default college.
    val activeEmailDomain = remember(emailInput, pendingEmail) {
        val candidate = pendingEmail.ifBlank { emailInput }.trim().lowercase()
        candidate.substringAfter("@", "").trim()
    }
    val selectedCollege = remember(publicColleges, activeEmailDomain) {
        if (activeEmailDomain.isNotBlank()) {
            publicColleges.firstOrNull { college ->
                college.academicConfig.emailDomains.any { it.equals(activeEmailDomain, ignoreCase = true) }
            } ?: publicColleges.firstOrNull()
        } else {
            publicColleges.firstOrNull()
        }
    }

    fun submitOtpVerification(rawCode: String) {
        val code = rawCode.trim()
        if (code.length != 6 || isAuthLoading || otpStatus == OtpVisualStatus.SUCCESS) return
        isAuthLoading = true
        otpStatus = OtpVisualStatus.VERIFYING
        authErrorText = null
        val targetCollegeCode = selectedCollege?.code
        scope.launch(Dispatchers.IO) {
            if (isRegisterMode) {
                val result = AuthRepository.default.verifyRegisterOtp(
                    pendingEmail,
                    code,
                    collegeCode = targetCollegeCode,
                    applySession = false
                )
                withContext(Dispatchers.Main) {
                    isAuthLoading = false
                    when (result) {
                        is NetworkResult.Success -> {
                            val body = result.data
                            if (body.requiresProfileCompletion && !body.registrationToken.isNullOrBlank()) {
                                pendingRegistrationToken = body.registrationToken
                                pendingVerifiedSession = null
                                otpStatus = OtpVisualStatus.SUCCESS
                            } else if (body.accessToken != null && body.user != null) {
                                pendingRegistrationToken = null
                                pendingVerifiedSession = TokenResponse(body.accessToken!!, body.user!!)
                                otpStatus = OtpVisualStatus.SUCCESS
                            } else {
                                otpStatus = OtpVisualStatus.ERROR
                                otpErrorPulseKey += 1
                                authErrorText = "Unexpected verification response. Please try again."
                            }
                        }
                        is NetworkResult.Error -> {
                            otpStatus = OtpVisualStatus.ERROR
                            otpErrorPulseKey += 1
                            authErrorText = result.message
                        }
                        is NetworkResult.Exception -> {
                            otpStatus = OtpVisualStatus.ERROR
                            otpErrorPulseKey += 1
                            authErrorText = result.throwable.localizedMessage ?: "Network error while verifying code"
                        }
                    }
                }
            } else {
                val result = AuthRepository.default.verifyLoginOtp(
                    pendingEmail,
                    code,
                    collegeCode = targetCollegeCode,
                    applySession = false
                )
                withContext(Dispatchers.Main) {
                    isAuthLoading = false
                    when (result) {
                        is NetworkResult.Success -> {
                            pendingRegistrationToken = null
                            pendingVerifiedSession = result.data
                            otpStatus = OtpVisualStatus.SUCCESS
                        }
                        is NetworkResult.Error -> {
                            otpStatus = OtpVisualStatus.ERROR
                            otpErrorPulseKey += 1
                            authErrorText = result.message
                        }
                        is NetworkResult.Exception -> {
                            otpStatus = OtpVisualStatus.ERROR
                            otpErrorPulseKey += 1
                            authErrorText = result.throwable.localizedMessage ?: "Network error while verifying code"
                        }
                    }
                }
            }
        }
    }

    // Sequential 1-second left-to-right green digit wave; only commit session / advance after completion.
    LaunchedEffect(otpStatus) {
        if (otpStatus == OtpVisualStatus.SUCCESS) {
            verifiedBoxCount = 0
            delay(40L)
            for (step in 1..6) {
                verifiedBoxCount = step
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                if (step < 6) {
                    delay(145L)
                }
            }
            delay(235L)
            val completedSession = pendingVerifiedSession
            val completionToken = pendingRegistrationToken
            if (completedSession != null) {
                AuthRepository.default.commitAuthenticatedSession(completedSession)
                pendingVerifiedSession = null
                onAuthSuccess()
            } else if (completionToken != null) {
                otpStatus = OtpVisualStatus.IDLE
                verifiedBoxCount = 0
                otpInput = ""
                authErrorText = null
                currentStep = AuthStep.REGISTER_PROFILE
            }
        }
    }

    fun startCooldownTimer() {
        // Cancel any previous loop: a second invocation must not spawn a second
        // ticker decrementing the same state twice as fast.
        cooldownJob?.cancel()
        resendCooldown = 45
        cooldownJob = scope.launch {
            while (resendCooldown > 0) {
                delay(1000L)
                resendCooldown -= 1
            }
        }
    }

    var nameInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var rollNumberInput by remember { mutableStateOf("") }
    var courseInput by remember { mutableStateOf("") }
    var branchInput by remember { mutableStateOf("") }
    var semesterInput by remember { mutableStateOf("") }
    var roleInput by remember { mutableStateOf("") }
    var secretTokenInput by remember { mutableStateOf("") }

    val activeCollegeConfig = selectedCollege?.academicConfig ?: remember {
        CollegeAcademicConfig()
    }
    val collegeProgramOptions = remember(activeCollegeConfig) {
        activeCollegeConfig.programOptions().ifEmpty { listOf("B-Tech", "BCA") }
    }
    val numericOnlyRoll = remember(activeCollegeConfig) {
        val ruleRegex = activeCollegeConfig.rollNumberRule?.regex
        val example = activeCollegeConfig.rollNumberRule?.example
        when {
            !example.isNullOrBlank() -> example.all { it.isDigit() }
            !ruleRegex.isNullOrBlank() -> !ruleRegex.any { it.isLetter() && it != 'd' && it != 's' && it != 'w' } && ruleRegex.contains("\\d")
            else -> false
        }
    }

    val selectedRole = when (roleInput) {
        "Student" -> Role.STUDENT
        "Teacher" -> Role.TEACHER
        "Staff" -> Role.STAFF
        else -> null
    }

    var passwordVisible by remember { mutableStateOf(false) }

    val crystalAccent = profileAccentColor()
    val fieldColors = appTextFieldColors(glass = true)
    val formScrollState = rememberScrollState()
    val density = LocalDensity.current
    // Read IME visibility & animation target before BoxWithConstraints(.imePadding()) consumes it
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val imeTargetBottomPx = WindowInsets.imeAnimationTarget.getBottom(density)
    val isImeVisible = imeBottomPx > 0
    val imeShrinkThresholdPx = with(density) { 8.dp.roundToPx() }
    var peakImeBottomPx by remember { mutableIntStateOf(0) }
    val isImeShrinking = imeBottomPx > 0 && imeTargetBottomPx > 0 &&
        peakImeBottomPx > 0 && (peakImeBottomPx - imeBottomPx) > imeShrinkThresholdPx

    var isImeSettledOpen by remember { mutableStateOf(false) }
    SideEffect {
        if (imeBottomPx == 0 || imeTargetBottomPx == 0) {
            if (peakImeBottomPx != 0) peakImeBottomPx = 0
        } else if (imeBottomPx > peakImeBottomPx) {
            peakImeBottomPx = imeBottomPx
        }
        if ((imeBottomPx == 0 || imeTargetBottomPx == 0 || isImeShrinking) && isImeSettledOpen) {
            isImeSettledOpen = false
        }
    }
    LaunchedEffect(imeBottomPx, imeTargetBottomPx, isImeShrinking) {
        if (imeBottomPx > 0 && imeTargetBottomPx > 0 && imeBottomPx >= imeTargetBottomPx && !isImeShrinking) {
            delay(20L)
            isImeSettledOpen = true
        }
    }
    val dockPillAboveIme = isImeSettledOpen

    // Live registration format validation driven by selected college's academic rules
    val cleanPassword = passwordInput.trimEnd()
    val studentRollError = if (selectedRole == Role.STUDENT) {
        if (activeCollegeConfig.rollNumberRule?.regex != null) {
            activeCollegeConfig.rollRuleError(rollNumberInput)
        } else {
            rollNumberInput.trim().takeIf { it.length < 2 }?.let { "Enter at least 2 characters" }
        }
    } else null
    val normalizedEmail = normalizeCollegeEmail(emailInput, activeCollegeConfig.emailDomains)
    val emailError = if (emailInput.isNotBlank() && !isEmailValid(normalizedEmail))
        "Invalid email" else null
    val passwordError = if (cleanPassword.isNotEmpty() && cleanPassword.length < 6)
        "Password must be at least 6 characters" else null

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
    ) {
        val viewingAreaHeight = (maxHeight * 0.28f).coerceIn(180.dp, 250.dp)
        val otpViewingAreaHeight = (maxHeight * 0.16f).coerceIn(88.dp, 132.dp)
        val keyboardController = LocalSoftwareKeyboardController.current
        val focusManager = LocalFocusManager.current
        val clipboardManager = LocalClipboardManager.current
        val authHeaderCollapseSpec = remember {
            spring<Float>(
                stiffness = 210f,
                dampingRatio = Spring.DampingRatioNoBouncy
            )
        }

        LaunchedEffect(currentStep) {
            if (currentStep == AuthStep.OTP_VERIFICATION) {
                otpStatus = OtpVisualStatus.IDLE
                verifiedBoxCount = 0
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
            }
        }

        AnimatedContent(
            targetState = currentStep,
            transitionSpec = {
                val forward = targetState.ordinal >= initialState.ordinal
                (slideInHorizontally(
                    animationSpec = tween(260, easing = FastOutSlowInEasing)
                ) { width -> if (forward) width / 5 else -width / 5 } +
                    fadeIn(tween(220)))
                    .togetherWith(
                        slideOutHorizontally(
                            animationSpec = tween(200, easing = FastOutSlowInEasing)
                        ) { width -> if (forward) -width / 6 else width / 6 } +
                            fadeOut(tween(150))
                    )
            },
            label = "auth_step_transition",
            modifier = Modifier.fillMaxSize()
        ) { step ->
        when (step) {
        AuthStep.CREDENTIALS -> {
            val headerState = rememberCollapsingHeaderState(
                expandedHeight = viewingAreaHeight,
                collapsedHeight = 56.dp
            )

            // Snap the header up when the keyboard opens on Sign In or Register, and keep it snapped up.
            LaunchedEffect(isImeVisible) {
                if (isImeVisible) {
                    headerState.collapseIfExpanded(authHeaderCollapseSpec)
                }
            }

            val signInFormValid = emailInput.isNotBlank() &&
                cleanPassword.length >= 3 &&
                emailError == null
            val signInCanSubmit = !isAuthLoading && signInFormValid

            val registerFormValid = nameInput.trim().length >= 2 &&
                emailInput.isNotBlank() &&
                cleanPassword.length >= 6 &&
                emailError == null &&
                passwordError == null

            fun submitSignIn() {
                val email = normalizedEmail
                val password = sanitizePasswordSubmit(passwordInput)
                passwordInput = password
                if (email.isNotBlank() && password.isNotBlank()) {
                    focusManager.clearFocus()
                    isAuthLoading = true
                    authErrorText = null
                    val targetCollegeCode = selectedCollege?.code
                    scope.launch(Dispatchers.IO) {
                        val result = AuthRepository.default.login(email, password, collegeCode = targetCollegeCode)
                        withContext(Dispatchers.Main) {
                            isAuthLoading = false
                            when (result) {
                                is NetworkResult.Success -> {
                                    val body = result.data
                                    if (body.requiresOtp) {
                                        pendingEmail = body.email
                                        currentStep = AuthStep.OTP_VERIFICATION
                                        otpInput = ""
                                        authErrorText = null
                                        startCooldownTimer()
                                    } else {
                                        onAuthSuccess()
                                    }
                                }
                                is NetworkResult.Error -> {
                                    authErrorText = "Sign In failed: ${result.message}"
                                }
                                is NetworkResult.Exception -> {
                                    authErrorText = "Network error: ${result.throwable.localizedMessage ?: "Cannot reach server"}"
                                }
                            }
                        }
                    }
                }
            }

            fun submitRegisterPhase1() {
                if (!registerFormValid || isAuthLoading) return
                focusManager.clearFocus()
                val cleanEmail = normalizedEmail
                val finalPassword = sanitizePasswordSubmit(passwordInput)
                passwordInput = finalPassword
                pendingEmail = cleanEmail
                pendingRegistrationToken = null
                val req = RegisterRequest(
                    name = nameInput.trim(),
                    email = cleanEmail,
                    password = finalPassword,
                    collegeCode = selectedCollege?.code
                )
                isAuthLoading = true
                authErrorText = null
                scope.launch(Dispatchers.IO) {
                    val result = AuthRepository.default.register(req)
                    withContext(Dispatchers.Main) {
                        isAuthLoading = false
                        when (result) {
                            is NetworkResult.Success -> {
                                pendingEmail = result.data.email
                                currentStep = AuthStep.OTP_VERIFICATION
                                otpInput = ""
                                authErrorText = null
                                startCooldownTimer()
                            }
                            is NetworkResult.Error -> {
                                authErrorText = "Registration failed: ${result.message}"
                            }
                            is NetworkResult.Exception -> {
                                authErrorText = "Network error: ${result.throwable.localizedMessage ?: "Cannot reach server"}"
                            }
                        }
                    }
                }
            }

            val activeCredsValid = if (!isRegisterMode) signInFormValid else registerFormValid
            val activeCredsLabel = if (!isRegisterMode) "Next" else "Verify"
            val onCredsSubmit = {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                if (!isRegisterMode) submitSignIn() else submitRegisterPhase1()
            }

            CollapsingHeaderScaffold(
                title = if (isRegisterMode) "Create Account" else "Sign In",
                state = headerState,
                onBack = onBack,
                collapsedHeight = 56.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding()
            ) { headerSpacerHeight ->
                val sharedPassFocus = remember { FocusRequester() }
                val regEmailFocus = remember { FocusRequester() }

                var isEmailFocused by remember { mutableStateOf(false) }
                var isPasswordFocused by remember { mutableStateOf(false) }

                AuthFormWithGlidingPill(
                    headerSpacerHeight = headerSpacerHeight,
                    scrollState = formScrollState,
                    dockPillAboveIme = dockPillAboveIme,
                    pillVisible = activeCredsValid,
                    pillLabel = activeCredsLabel,
                    isAuthLoading = isAuthLoading,
                    glowColor = crystalAccent,
                    onPillClick = onCredsSubmit,
                    topContent = {
                        // Matches HomeScreen's 14.dp gap under viewingAreaHeight and clears verticalEdgeFade top fade cleanly.
                        Spacer(modifier = Modifier.height(0.dp))

                        // Sliding Crystal Glass segmented mode switcher
                        GlassSurface(
                            shape = RoundedCornerShape(28.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(4.dp)
                            ) {
                                val pillWidth = maxWidth / 2f
                                val pillOffset by animateDpAsState(
                                    targetValue = if (isRegisterMode) pillWidth else 0.dp,
                                    animationSpec = tween(
                                        durationMillis = 260,
                                        easing = FastOutSlowInEasing
                                    ),
                                    label = "auth_mode_pill_offset"
                                )
                                val signInTextColor by animateColorAsState(
                                    targetValue = if (!isRegisterMode) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary,
                                    animationSpec = tween(220, easing = FastOutSlowInEasing),
                                    label = "auth_signin_tab_color"
                                )
                                val registerTextColor by animateColorAsState(
                                    targetValue = if (isRegisterMode) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary,
                                    animationSpec = tween(220, easing = FastOutSlowInEasing),
                                    label = "auth_register_tab_color"
                                )

                                // Sliding frosted indicator pill (borderless, concentric 24.dp inside 28.dp card)
                                GlassSurface(
                                    shape = RoundedCornerShape(24.dp),
                                    nested = true,
                                    border = BorderStroke(0.dp, Color.Transparent),
                                    modifier = Modifier
                                        .offset(x = pillOffset)
                                        .width(pillWidth)
                                        .height(40.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(crystalAccent.copy(alpha = 0.22f))
                                    )
                                }

                                Row(modifier = Modifier.fillMaxWidth()) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp)
                                            .clip(RoundedCornerShape(24.dp))
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null
                                            ) {
                                                isRegisterMode = false
                                                passwordVisible = false
                                                authErrorText = null
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "Sign In",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                            color = signInTextColor
                                        )
                                    }

                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp)
                                            .clip(RoundedCornerShape(24.dp))
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null
                                            ) {
                                                isRegisterMode = true
                                                passwordVisible = false
                                                authErrorText = null
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "Register",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                            color = registerTextColor
                                        )
                                    }
                                }
                            }
                        }
                    },
                    cardSpaceBy = 0.dp,
                    animateCardSize = false,
                    cardContent = {
                        val fieldShape = RoundedCornerShape(18.dp)
                        // BOOKMARK(college-auth): Approach #3 — no manual college picker on Sign In/Register;
                        // college will be resolved automatically from institutional email domain later.
                        // Register has one extra field (Full Name) above Email & Password; explicit internal
                        // spacing prevents Column spacedBy from snapping 12.dp when exiting composition.
                        AnimatedVisibility(
                            visible = isRegisterMode,
                            enter = expandVertically(
                                animationSpec = tween(260, easing = FastOutSlowInEasing),
                                expandFrom = Alignment.Top,
                                clip = true
                            ) + fadeIn(tween(200, delayMillis = 50, easing = FastOutSlowInEasing)),
                            exit = shrinkVertically(
                                animationSpec = tween(260, easing = FastOutSlowInEasing),
                                shrinkTowards = Alignment.Top,
                                clip = true
                            ) + fadeOut(tween(130, easing = FastOutSlowInEasing))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 12.dp)
                            ) {
                                AppTextField(
                                    value = nameInput,
                                    onValueChange = { nameInput = it },
                                    label = { Text("Full Name") },
                                    placeholder = { Text("e.g. Rahul Sharma") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(
                                        capitalization = KeyboardCapitalization.Words,
                                        imeAction = ImeAction.Next
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onNext = { regEmailFocus.requestFocus() }
                                    ),
                                    glass = true,
                                    colors = fieldColors,
                                    shape = fieldShape,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }

                        AppTextField(
                            value = emailInput,
                            onValueChange = { emailInput = it },
                            label = { Text("Email Address") },
                            placeholder = { Text("qwerty@gmail.com") },
                            singleLine = true,
                            isError = emailError != null && !isEmailFocused,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Email,
                                imeAction = ImeAction.Next
                            ),
                            keyboardActions = KeyboardActions(
                                onNext = { sharedPassFocus.requestFocus() }
                            ),
                            glass = true,
                            colors = fieldColors,
                            shape = fieldShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(regEmailFocus)
                                .onFocusChanged { isEmailFocused = it.isFocused }
                        )
                        AnimatedVisibility(
                            visible = emailError != null && !isEmailFocused,
                            enter = expandVertically(tween(180, easing = FastOutSlowInEasing), clip = true) + fadeIn(tween(150)),
                            exit = shrinkVertically(tween(160, easing = FastOutSlowInEasing), clip = true) + fadeOut(tween(120))
                        ) {
                            Box(modifier = Modifier.padding(top = 6.dp)) {
                                InlineFieldError(emailError.orEmpty())
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        AppTextField(
                            value = passwordInput,
                            onValueChange = { incoming ->
                                passwordInput = sanitizePasswordEdit(passwordInput, incoming)
                            },
                            label = { Text("Password") },
                            placeholder = {
                                Text(if (isRegisterMode) "Min. 6 characters" else "Enter your password")
                            },
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            singleLine = true,
                            isError = isRegisterMode && passwordError != null && !isPasswordFocused,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    if (!isRegisterMode && signInCanSubmit) {
                                        submitSignIn()
                                    } else if (isRegisterMode && registerFormValid && !isAuthLoading) {
                                        submitRegisterPhase1()
                                    } else {
                                        focusManager.clearFocus()
                                    }
                                }
                            ),
                            trailingIcon = {
                                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                    Icon(
                                        imageVector = if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                        contentDescription = if (passwordVisible) "Hide password" else "Show password"
                                    )
                                }
                            },
                            glass = true,
                            colors = fieldColors,
                            shape = fieldShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(sharedPassFocus)
                                .onFocusChanged { isPasswordFocused = it.isFocused }
                        )
                        AnimatedVisibility(
                            visible = isRegisterMode && passwordError != null && !isPasswordFocused,
                            enter = expandVertically(tween(180, easing = FastOutSlowInEasing), clip = true) + fadeIn(tween(150)),
                            exit = shrinkVertically(tween(160, easing = FastOutSlowInEasing), clip = true) + fadeOut(tween(120))
                        ) {
                            Box(modifier = Modifier.padding(top = 6.dp)) {
                                InlineFieldError(passwordError.orEmpty())
                            }
                        }

                        AuthErrorText(authErrorText, topPadding = 12.dp)
                    }
                )
            }
        }
        AuthStep.OTP_VERIFICATION -> {
            BackHandler(enabled = otpStatus != OtpVisualStatus.SUCCESS) {
                currentStep = AuthStep.CREDENTIALS
                authErrorText = null
                otpInput = ""
                otpStatus = OtpVisualStatus.IDLE
                verifiedBoxCount = 0
            }

            Box(modifier = Modifier.fillMaxSize()) {
                // OTP step: card above, Telegram-style Crystal Glass keypad docked below.
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding()
                ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AppHeader(
                        title = "Check email",
                        areaHeight = otpViewingAreaHeight
                    )

                    Text(
                        text = pendingEmail,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppTheme.colors.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp)
                    )

                    // OTP Card
                    GlassSurface(
                        shape = RoundedCornerShape(28.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            val shakeOffset = remember { Animatable(0f) }

                            LaunchedEffect(otpErrorPulseKey) {
                                if (otpErrorPulseKey > 0 && otpStatus == OtpVisualStatus.ERROR) {
                                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                    for (target in floatArrayOf(-14f, 14f, -10f, 10f, -4f, 0f)) {
                                        shakeOffset.animateTo(target, tween(45))
                                    }
                                    delay(140L)
                                    // Only clear if the user has not already started entering a fresh code
                                    if (otpStatus == OtpVisualStatus.ERROR) {
                                        otpInput = ""
                                        otpStatus = OtpVisualStatus.IDLE
                                    }
                                }
                            }

                            val cellBaseColor = if (AppTheme.colors.isDark) {
                                Color.White.copy(alpha = 0.06f)
                            } else {
                                Color.Black.copy(alpha = 0.04f)
                            }
                            val cellDefaultBorder = if (AppTheme.colors.isDark) {
                                Color.White.copy(alpha = 0.16f)
                            } else {
                                Color.Black.copy(alpha = 0.14f)
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer { translationX = shakeOffset.value }
                                    .combinedClickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = { },
                                        onLongClick = {
                                            if (otpStatus == OtpVisualStatus.SUCCESS || isAuthLoading) return@combinedClickable
                                            val clip = clipboardManager.getText()?.text.orEmpty()
                                            val digits = clip.filter { it.isDigit() }.take(6)
                                            if (digits.isNotEmpty()) {
                                                otpStatus = OtpVisualStatus.IDLE
                                                authErrorText = null
                                                otpInput = digits
                                                if (digits.length == 6) {
                                                    submitOtpVerification(digits)
                                                }
                                            }
                                        }
                                    ),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                for (idx in 0 until 6) {
                                    val digitChar = otpInput.getOrNull(idx)
                                    var lastDigit by remember(idx) { mutableStateOf(' ') }
                                    SideEffect {
                                        if (digitChar != null && lastDigit != digitChar) {
                                            lastDigit = digitChar
                                        }
                                    }
                                    val isCurrentCell = idx == otpInput.length && otpStatus == OtpVisualStatus.IDLE
                                    val isChecked = otpStatus == OtpVisualStatus.SUCCESS && idx < verifiedBoxCount
                                    val isError = otpStatus == OtpVisualStatus.ERROR

                                    val boxScale = remember(idx) { Animatable(1f) }
                                    LaunchedEffect(isChecked) {
                                        if (isChecked) {
                                            boxScale.snapTo(0.92f)
                                            boxScale.animateTo(
                                                1.08f,
                                                spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessHigh)
                                            )
                                            boxScale.animateTo(1f, tween(110))
                                        } else {
                                            boxScale.snapTo(1f)
                                        }
                                    }

                                    val borderColor by animateColorAsState(
                                        targetValue = when {
                                            isChecked -> AppTheme.colors.successGreen
                                            isError -> AppTheme.colors.dangerRed
                                            isCurrentCell || digitChar != null -> crystalAccent.copy(alpha = 0.80f)
                                            else -> cellDefaultBorder
                                        },
                                        animationSpec = tween(if (otpStatus == OtpVisualStatus.SUCCESS) 220 else 140),
                                        label = "otp_box_border_$idx"
                                    )
                                    val fillTint by animateColorAsState(
                                        targetValue = if (isError) {
                                            AppTheme.colors.dangerRed.copy(alpha = 0.10f)
                                        } else {
                                            cellBaseColor
                                        },
                                        animationSpec = tween(140),
                                        label = "otp_box_fill_$idx"
                                    )
                                    val digitColor by animateColorAsState(
                                        targetValue = if (isError) {
                                            AppTheme.colors.dangerRed
                                        } else {
                                            AppTheme.colors.textPrimary
                                        },
                                        animationSpec = tween(140),
                                        label = "otp_box_digit_$idx"
                                    )

                                    val cellShape = RoundedCornerShape(12.dp)
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                            .graphicsLayer {
                                                scaleX = boxScale.value
                                                scaleY = boxScale.value
                                            }
                                            .clip(cellShape)
                                            .background(fillTint)
                                            .border(
                                                width = if (isChecked || isError || isCurrentCell) 1.4.dp else 1.dp,
                                                color = borderColor,
                                                shape = cellShape
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        androidx.compose.animation.AnimatedVisibility(
                                            visible = digitChar != null,
                                            enter = scaleIn(initialScale = 0.72f, animationSpec = tween(90)) + fadeIn(tween(90)),
                                            exit = fadeOut(tween(70))
                                        ) {
                                            Text(
                                                text = (digitChar ?: lastDigit).toString(),
                                                fontSize = 20.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace,
                                                color = digitColor
                                            )
                                        }
                                        if (digitChar == null && isCurrentCell) {
                                            Box(
                                                modifier = Modifier
                                                    .width(2.dp)
                                                    .height(18.dp)
                                                    .background(crystalAccent, RoundedCornerShape(1.dp))
                                            )
                                        }
                                    }
                                }
                            }

                            // Resend timer or action
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (resendCooldown > 0) {
                                    Text(
                                        text = "Resent in ${resendCooldown}s",
                                        fontSize = 13.sp,
                                        color = AppTheme.colors.textSecondary
                                    )
                                } else {
                                    TextButton(
                                        enabled = !isAuthLoading && otpStatus != OtpVisualStatus.SUCCESS,
                                        onClick = {
                                            isAuthLoading = true
                                            authErrorText = null
                                            otpStatus = OtpVisualStatus.IDLE
                                            scope.launch(Dispatchers.IO) {
                                                val result = AuthRepository.default.resendOtp(
                                                    email = pendingEmail,
                                                    purpose = if (isRegisterMode) "REGISTER" else "LOGIN",
                                                    collegeCode = selectedCollege?.code
                                                )
                                                withContext(Dispatchers.Main) {
                                                    isAuthLoading = false
                                                    when (result) {
                                                        is NetworkResult.Success -> startCooldownTimer()
                                                        is NetworkResult.Error -> authErrorText = result.message
                                                        is NetworkResult.Exception ->
                                                            authErrorText = result.throwable.localizedMessage ?: "Failed to resend code"
                                                    }
                                                }
                                            }
                                        }
                                    ) {
                                        Text(
                                            text = "Resend Code",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = crystalAccent
                                        )
                                    }
                                }
                            }
                        }
                    }

                    AuthErrorText(authErrorText, topPadding = 4.dp)

                    Spacer(modifier = Modifier.height(6.dp))
                }

                CrystalGlassOtpKeypad(
                    enabled = !isAuthLoading && otpStatus != OtpVisualStatus.SUCCESS,
                    canBackspace = otpInput.isNotEmpty(),
                    onDigit = { digit ->
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        if (otpStatus == OtpVisualStatus.ERROR) {
                            otpStatus = OtpVisualStatus.IDLE
                            authErrorText = null
                            otpInput = digit.toString()
                        } else {
                            if (authErrorText != null) authErrorText = null
                            if (otpInput.length < 6) {
                                val next = otpInput + digit
                                otpInput = next
                                if (next.length == 6) {
                                    submitOtpVerification(next)
                                }
                            }
                        }
                    },
                    onBackspace = {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        if (otpStatus == OtpVisualStatus.ERROR) {
                            otpStatus = OtpVisualStatus.IDLE
                            authErrorText = null
                            otpInput = ""
                        } else if (otpInput.isNotEmpty()) {
                            otpInput = otpInput.dropLast(1)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }

            IconButton(
                enabled = otpStatus != OtpVisualStatus.SUCCESS,
                onClick = {
                    currentStep = AuthStep.CREDENTIALS
                    authErrorText = null
                    otpInput = ""
                    otpStatus = OtpVisualStatus.IDLE
                    verifiedBoxCount = 0
                },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = AppTheme.colors.textPrimary,
                    modifier = Modifier.size(26.dp)
                )
            }
            }
        }
        AuthStep.REGISTER_PROFILE -> {
            // Registration Phase 2: Role & academic/staff details after email OTP verification.
            val profileHeaderState = rememberCollapsingHeaderState(
                expandedHeight = viewingAreaHeight,
                collapsedHeight = 56.dp
            )
            val profileScrollState = rememberScrollState()
            val profileSecretFocus = remember { FocusRequester() }
            var isRollFocused by remember { mutableStateOf(false) }
            var showRollNumpad by remember { mutableStateOf(false) }
            var isCustomNumpadSettledOpen by remember { mutableStateOf(false) }
            if (!showRollNumpad) {
                isCustomNumpadSettledOpen = false
            }
            LaunchedEffect(showRollNumpad) {
                if (showRollNumpad) {
                    delay(220L)
                    isCustomNumpadSettledOpen = true
                }
            }

            val snapProfileHeaderForDropdown: () -> Boolean = {
                showRollNumpad = false
                focusManager.clearFocus()
                profileHeaderState.collapseIfExpanded(authHeaderCollapseSpec)
            }

            LaunchedEffect(isImeVisible, showRollNumpad) {
                if (isImeVisible || showRollNumpad) {
                    profileHeaderState.collapseIfExpanded(authHeaderCollapseSpec)
                }
            }

            val returnToCredentials: () -> Unit = {
                showRollNumpad = false
                pendingRegistrationToken = null
                authErrorText = null
                currentStep = AuthStep.CREDENTIALS
            }

            BackHandler {
                returnToCredentials()
            }
            BackHandler(enabled = showRollNumpad) {
                showRollNumpad = false
                focusManager.clearFocus()
            }

            val isRoleValid = selectedRole != null
            val currentProgramBranches = remember(courseInput, activeCollegeConfig) {
                activeCollegeConfig.branchesFor(courseInput)
            }
            val isAcademicValid = if (selectedRole == Role.STUDENT) {
                courseInput.isNotBlank() &&
                    (currentProgramBranches.isEmpty() || branchInput.isNotBlank()) &&
                    semesterInput.isNotBlank()
            } else true
            val isSecretValid = if (selectedRole == Role.TEACHER || selectedRole == Role.STAFF) {
                secretTokenInput.isNotBlank()
            } else true
            val profileFormValid = !pendingRegistrationToken.isNullOrBlank() &&
                rollNumberInput.trim().length >= 2 &&
                studentRollError == null &&
                isRoleValid &&
                isAcademicValid &&
                isSecretValid

            val submitProfileCompletion = {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                focusManager.clearFocus()
                val regToken = pendingRegistrationToken
                if (regToken != null) {
                    val activeRole = selectedRole ?: Role.STUDENT
                    val isStudent = activeRole == Role.STUDENT
                    val semNumber = semesterInput.substringAfter("Semester ").trim().toIntOrNull()
                    val selectedBranches = activeCollegeConfig.branchesFor(courseInput)
                    val chosenDept = if (isStudent) {
                        if (selectedBranches.isNotEmpty()) branchInput else courseInput
                    } else "Faculty"
                    val req = RegisterCompleteRequest(
                        registrationToken = regToken,
                        collegeCode = selectedCollege?.code,
                        role = activeRole.name,
                        rollNumber = rollNumberInput.trim(),
                        department = chosenDept,
                        program = if (isStudent) courseInput else null,
                        semester = if (isStudent) semNumber else null,
                        section = null,
                        facultyCode = if (activeRole == Role.TEACHER || activeRole == Role.STAFF) secretTokenInput.trim() else null
                    )
                    isAuthLoading = true
                    authErrorText = null
                    scope.launch(Dispatchers.IO) {
                        val result = AuthRepository.default.completeRegistration(req, applySession = true)
                        withContext(Dispatchers.Main) {
                            isAuthLoading = false
                            when (result) {
                                is NetworkResult.Success -> {
                                    pendingRegistrationToken = null
                                    onAuthSuccess()
                                }
                                is NetworkResult.Error -> {
                                    authErrorText = result.message
                                }
                                is NetworkResult.Exception -> {
                                    authErrorText = "Network error: ${result.throwable.localizedMessage ?: "Cannot reach server"}"
                                }
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        if (showRollNumpad) {
                            showRollNumpad = false
                            focusManager.clearFocus()
                        }
                    }
            ) {
            CollapsingHeaderScaffold(
                title = "About You",
                state = profileHeaderState,
                onBack = returnToCredentials,
                collapsedHeight = 56.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) { headerSpacerHeight ->
                AuthFormWithGlidingPill(
                    headerSpacerHeight = headerSpacerHeight,
                    scrollState = profileScrollState,
                    dockPillAboveIme = dockPillAboveIme || isCustomNumpadSettledOpen,
                    pillVisible = profileFormValid,
                    pillLabel = "Done",
                    isAuthLoading = isAuthLoading,
                    glowColor = crystalAccent,
                    onPillClick = submitProfileCompletion,
                    topContent = {
                        Spacer(modifier = Modifier.height(0.dp))
                    },
                    cardSpaceBy = 0.dp,
                    animateCardSize = false,
                    cardContent = {
                        val fieldShape = RoundedCornerShape(18.dp)
                        AppDropdownField(
                            label = "Role",
                            selectedValue = roleInput,
                            options = listOf("Student", "Teacher", "Staff"),
                            onSelect = { selectedName ->
                                if (roleInput != selectedName) {
                                    roleInput = selectedName
                                    rollNumberInput = ""
                                    secretTokenInput = ""
                                    authErrorText = null
                                }
                            },
                            placeholder = "Select Role",
                            allowEmpty = false,
                            glass = true,
                            colors = fieldColors,
                            fieldShape = fieldShape,
                            scrollable = false,
                            onBeforeExpand = snapProfileHeaderForDropdown,
                            modifier = Modifier.fillMaxWidth()
                        )

                        AnimatedContent(
                            targetState = selectedRole,
                            transitionSpec = {
                                (fadeIn(tween(200, delayMillis = 40, easing = FastOutSlowInEasing)) +
                                    slideInVertically(
                                        animationSpec = tween(240, easing = FastOutSlowInEasing)
                                    ) { h -> h / 12 })
                                    .togetherWith(
                                        fadeOut(tween(120, easing = FastOutSlowInEasing))
                                    )
                                    .using(
                                        SizeTransform(clip = true) { _, _ ->
                                            tween(240, easing = FastOutSlowInEasing)
                                        }
                                    )
                            },
                            label = "profile_role_fields"
                        ) { roleState ->
                            if (roleState == Role.STUDENT) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 12.dp)
                                ) {
                                    val rollPlaceholder = activeCollegeConfig.rollNumberRule?.example
                                        ?.takeIf { it.isNotBlank() }
                                        ?.let { "e.g. $it" }
                                        ?: "Enter roll number"
                                    val rollExampleLen = activeCollegeConfig.rollNumberRule?.example?.length ?: 16
                                    if (numericOnlyRoll) {
                                        @Suppress("DEPRECATION")
                                        CompositionLocalProvider(LocalTextInputService provides null) {
                                            AppTextField(
                                                value = rollNumberInput,
                                                onValueChange = { incoming ->
                                                    rollNumberInput = incoming.filter { it.isDigit() }.take(rollExampleLen)
                                                },
                                                label = { Text("Roll Number") },
                                                placeholder = { Text(rollPlaceholder) },
                                                singleLine = true,
                                                isError = studentRollError != null && (!isRollFocused || rollNumberInput.length >= rollExampleLen),
                                                keyboardOptions = KeyboardOptions(
                                                    keyboardType = KeyboardType.Number,
                                                    imeAction = ImeAction.Done
                                                ),
                                                keyboardActions = KeyboardActions(
                                                    onDone = {
                                                        showRollNumpad = false
                                                        focusManager.clearFocus()
                                                    }
                                                ),
                                                glass = true,
                                                colors = fieldColors,
                                                shape = fieldShape,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .onFocusChanged { focusState ->
                                                        isRollFocused = focusState.isFocused
                                                        showRollNumpad = focusState.isFocused
                                                        if (focusState.isFocused) {
                                                            keyboardController?.hide()
                                                        }
                                                    }
                                            )
                                        }
                                    } else {
                                        AppTextField(
                                            value = rollNumberInput,
                                            onValueChange = { incoming ->
                                                rollNumberInput = incoming.trim().uppercase().take(32)
                                            },
                                            label = { Text("Roll Number") },
                                            placeholder = { Text(rollPlaceholder) },
                                            singleLine = true,
                                            isError = studentRollError != null && !isRollFocused && rollNumberInput.isNotEmpty(),
                                            keyboardOptions = KeyboardOptions(
                                                capitalization = KeyboardCapitalization.Characters,
                                                imeAction = ImeAction.Done
                                            ),
                                            keyboardActions = KeyboardActions(
                                                onDone = { focusManager.clearFocus() }
                                            ),
                                            glass = true,
                                            colors = fieldColors,
                                            shape = fieldShape,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .onFocusChanged { isRollFocused = it.isFocused }
                                        )
                                    }
                                    AnimatedVisibility(
                                        visible = rollNumberInput.isNotEmpty() && studentRollError != null && (!isRollFocused || (numericOnlyRoll && rollNumberInput.length >= rollExampleLen)),
                                        enter = expandVertically(tween(180, easing = FastOutSlowInEasing), clip = true) + fadeIn(tween(150)),
                                        exit = shrinkVertically(tween(160, easing = FastOutSlowInEasing), clip = true) + fadeOut(tween(120))
                                    ) {
                                        Box(modifier = Modifier.padding(top = 6.dp)) {
                                            InlineFieldError(studentRollError.orEmpty())
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(12.dp))

                                    AppDropdownField(
                                        label = "Course",
                                        selectedValue = courseInput,
                                        options = collegeProgramOptions,
                                        onSelect = { selectedCourse ->
                                            courseInput = selectedCourse
                                            val newBranches = activeCollegeConfig.branchesFor(selectedCourse).map { it.name }
                                            if (newBranches.isEmpty() || branchInput !in newBranches) {
                                                branchInput = ""
                                            }
                                            val maxSemForCourse = activeCollegeConfig.semesterCountFor(selectedCourse)
                                            val currentSem = semesterInput.substringAfter("Semester ").trim().toIntOrNull()
                                            if (currentSem != null && currentSem > maxSemForCourse) {
                                                semesterInput = ""
                                            }
                                        },
                                        placeholder = "Select Course",
                                        allowEmpty = false,
                                        glass = true,
                                        colors = fieldColors,
                                        fieldShape = fieldShape,
                                        scrollable = collegeProgramOptions.size > 4,
                                        onBeforeExpand = snapProfileHeaderForDropdown,
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    val branchNames = remember(courseInput, activeCollegeConfig) {
                                        activeCollegeConfig.branchesFor(courseInput).map { it.name }
                                    }
                                    AnimatedVisibility(
                                        visible = branchNames.isNotEmpty(),
                                        enter = expandVertically(
                                            animationSpec = tween(240, easing = FastOutSlowInEasing),
                                            expandFrom = Alignment.Top,
                                            clip = true
                                        ) + fadeIn(tween(200, delayMillis = 40, easing = FastOutSlowInEasing)),
                                        exit = shrinkVertically(
                                            animationSpec = tween(240, easing = FastOutSlowInEasing),
                                            shrinkTowards = Alignment.Top,
                                            clip = true
                                        ) + fadeOut(tween(130, easing = FastOutSlowInEasing))
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 12.dp)
                                        ) {
                                            AppDropdownField(
                                                label = "Branch",
                                                selectedValue = branchInput,
                                                options = branchNames,
                                                onSelect = { branchInput = it },
                                                placeholder = "Select Branch",
                                                allowEmpty = false,
                                                glass = true,
                                                colors = fieldColors,
                                                fieldShape = fieldShape,
                                                scrollable = branchNames.size > 5,
                                                onBeforeExpand = snapProfileHeaderForDropdown,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(12.dp))

                                    val semesterCount = activeCollegeConfig.semesterCountFor(courseInput)
                                    val availableSemesters = remember(semesterCount) {
                                        (1..semesterCount).map { "Semester $it" }
                                    }
                                    AppDropdownField(
                                        label = "Semester",
                                        selectedValue = semesterInput,
                                        options = availableSemesters,
                                        onSelect = { semesterInput = it },
                                        placeholder = "Select Semester",
                                        allowEmpty = false,
                                        glass = true,
                                        colors = fieldColors,
                                        fieldShape = fieldShape,
                                        scrollable = true,
                                        onBeforeExpand = snapProfileHeaderForDropdown,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            } else if (roleState == Role.TEACHER || roleState == Role.STAFF) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    val isTeacher = roleState == Role.TEACHER
                                    AppTextField(
                                        value = rollNumberInput,
                                        onValueChange = { rollNumberInput = it },
                                        label = { Text(if (isTeacher) "Employee ID" else "Staff ID") },
                                        placeholder = { Text(if (isTeacher) "e.g. EMP-1042" else "e.g. STF-801") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(
                                            capitalization = KeyboardCapitalization.Characters,
                                            imeAction = ImeAction.Next
                                        ),
                                        keyboardActions = KeyboardActions(
                                            onNext = { profileSecretFocus.requestFocus() }
                                        ),
                                        glass = true,
                                        colors = fieldColors,
                                        shape = fieldShape,
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    AppTextField(
                                        value = secretTokenInput,
                                        onValueChange = { secretTokenInput = it },
                                        label = { Text(if (isTeacher) "Faculty Passcode" else "Staff Passcode") },
                                        placeholder = { Text(if (isTeacher) "Enter faculty passcode" else "Enter staff passcode") },
                                        visualTransformation = PasswordVisualTransformation(),
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Password,
                                            imeAction = ImeAction.Done
                                        ),
                                        keyboardActions = KeyboardActions(
                                            onDone = { focusManager.clearFocus() }
                                        ),
                                        glass = true,
                                        colors = fieldColors,
                                        shape = fieldShape,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(profileSecretFocus)
                                    )
                                }
                            }
                        }

                        AuthErrorText(authErrorText, topPadding = 12.dp)
                    }
                )
            }

            AnimatedVisibility(
                visible = showRollNumpad && selectedRole == Role.STUDENT && numericOnlyRoll,
                enter = expandVertically(
                    animationSpec = tween(220, easing = FastOutSlowInEasing),
                    expandFrom = Alignment.Bottom,
                    clip = true
                ) + fadeIn(tween(180)),
                exit = shrinkVertically(
                    animationSpec = tween(200, easing = FastOutSlowInEasing),
                    shrinkTowards = Alignment.Bottom,
                    clip = true
                ) + fadeOut(tween(140))
            ) {
                CrystalGlassOtpKeypad(
                    enabled = !isAuthLoading,
                    canBackspace = rollNumberInput.isNotEmpty(),
                    onDigit = { digit ->
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        if (rollNumberInput.length < 12) {
                            rollNumberInput += digit
                        }
                    },
                    onBackspace = {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        if (rollNumberInput.isNotEmpty()) {
                            rollNumberInput = rollNumberInput.dropLast(1)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
            }
        }
        }
        }
    }
}

/**
 * Scrollable form body with a single oval submit pill that sits docked above the keyboard
 * when open and immediately glides up to sit under the island card the moment IME dismiss begins.
 */
@Composable
private fun AuthFormWithGlidingPill(
    headerSpacerHeight: Dp,
    scrollState: ScrollState,
    dockPillAboveIme: Boolean,
    pillVisible: Boolean,
    pillLabel: String,
    isAuthLoading: Boolean,
    glowColor: Color,
    onPillClick: () -> Unit,
    cardSpaceBy: Dp = 12.dp,
    animateCardSize: Boolean = true,
    topContent: @Composable ColumnScope.() -> Unit,
    cardContent: @Composable ColumnScope.() -> Unit
) {
    val density = LocalDensity.current
    var boxTopInRoot by remember { mutableFloatStateOf(0f) }
    var boxHeightPx by remember { mutableIntStateOf(0) }
    var cardBottomInRoot by remember { mutableFloatStateOf(0f) }
    var pillHeightPx by remember { mutableIntStateOf(with(density) { 48.dp.roundToPx() }) }

    val gapPx = with(density) { 14.dp.roundToPx() }
    val edgePadPx = with(density) { 14.dp.roundToPx() }
    val imeTargetY = if (boxHeightPx > 0) {
        (boxHeightPx - pillHeightPx - edgePadPx).coerceAtLeast(0)
    } else {
        0
    }
    val inlineTargetY = if (cardBottomInRoot > 0f && boxHeightPx > 0) {
        (cardBottomInRoot - boxTopInRoot + gapPx).roundToInt().coerceIn(0, imeTargetY)
    } else {
        0
    }
    val rawTargetY = if (dockPillAboveIme) imeTargetY else inlineTargetY
    val latestPillVisible = rememberUpdatedState(pillVisible)
    val latestDockAboveIme = rememberUpdatedState(dockPillAboveIme)
    val latestTargetY = rememberUpdatedState(rawTargetY)
    val latestReady = rememberUpdatedState(boxHeightPx > 0 && cardBottomInRoot > 0f)

    val pillYAnim = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        coroutineScope {
            var activeGlideJob: Job? = null
            var prevVis = latestPillVisible.value
            var prevDock = latestDockAboveIme.value
            var prevReady = latestReady.value

            snapshotFlow {
                PillPositionSnapshot(
                    visible = latestPillVisible.value,
                    dockedAboveIme = latestDockAboveIme.value,
                    targetY = latestTargetY.value,
                    ready = latestReady.value
                )
            }.collect { snap ->
                if (!snap.ready || !snap.visible) {
                    activeGlideJob?.cancel()
                    activeGlideJob = null
                    pillYAnim.snapTo(snap.targetY.toFloat())
                } else if (!prevReady || !prevVis) {
                    activeGlideJob?.cancel()
                    activeGlideJob = null
                    pillYAnim.snapTo(snap.targetY.toFloat())
                } else if (prevDock != snap.dockedAboveIme || activeGlideJob?.isActive == true) {
                    activeGlideJob?.cancel()
                    activeGlideJob = launch {
                        pillYAnim.animateTo(
                            targetValue = snap.targetY.toFloat(),
                            animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
                        )
                    }
                } else {
                    pillYAnim.snapTo(snap.targetY.toFloat())
                }
                prevVis = snap.visible
                prevDock = snap.dockedAboveIme
                prevReady = snap.ready
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                boxTopInRoot = coords.positionInRoot().y
                boxHeightPx = coords.size.height
            }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Spacer(modifier = Modifier.height(headerSpacerHeight))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalEdgeFade(topEdgeHeight = 14.dp, bottomEdgeHeight = 32.dp)
                    .appScrollbar(scrollState)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                topContent()

                val cardColumnModifier = Modifier
                    .fillMaxWidth()
                    .let { base ->
                        if (animateCardSize) {
                            base.animateContentSize(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            )
                        } else {
                            base
                        }
                    }
                    .padding(20.dp)

                GlassSurface(
                    shape = RoundedCornerShape(28.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { coords ->
                            cardBottomInRoot = coords.positionInRoot().y + coords.size.height
                        }
                ) {
                    Column(
                        modifier = cardColumnModifier,
                        verticalArrangement = if (cardSpaceBy > 0.dp) Arrangement.spacedBy(cardSpaceBy) else Arrangement.Top,
                        content = cardContent
                    )
                }

                Spacer(modifier = Modifier.height(if (dockPillAboveIme) 84.dp else 92.dp))
            }
        }

        AuthSubmitPillVisibility(
            visible = pillVisible && boxHeightPx > 0 && cardBottomInRoot > 0f,
            label = pillLabel,
            isLoading = isAuthLoading,
            glowColor = glowColor,
            onClick = onPillClick,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(horizontal = 16.dp)
                .onGloballyPositioned { coords ->
                    if (coords.size.height > 0) {
                        pillHeightPx = coords.size.height
                    }
                }
                .offset { IntOffset(x = 0, y = pillYAnim.value.roundToInt()) }
        )
    }
}

private data class PillPositionSnapshot(
    val visible: Boolean,
    val dockedAboveIme: Boolean,
    val targetY: Int,
    val ready: Boolean
)

/**
 * Bouncy animated visibility wrapper for oval submit pills (used inline under the island
 * when the keyboard is closed, and docked above the keyboard on the right when open).
 */
@Composable
private fun AuthSubmitPillVisibility(
    visible: Boolean,
    label: String,
    isLoading: Boolean,
    glowColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier) {
        AnimatedVisibility(
            visible = visible,
            enter = scaleIn(
                initialScale = 0.72f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            ) + fadeIn(tween(150)),
            exit = scaleOut(
                targetScale = 0.72f,
                animationSpec = tween(140)
            ) + fadeOut(tween(120))
        ) {
            AuthSubmitButton(
                label = label,
                enabled = !isLoading,
                isLoading = isLoading,
                glowColor = glowColor,
                onClick = onClick
            )
        }
    }
}

/**
 * Springy Liquid Glass oval submit pill (`"Next ->"`, `"Verify ->"`, `"Done ->"`).
 */
@Composable
private fun AuthSubmitButton(
    label: String,
    enabled: Boolean,
    isLoading: Boolean,
    glowColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val contentTint = if (enabled) AppTheme.colors.textPrimary else AppTheme.colors.textMuted

    GlassGlowButton(
        onClick = onClick,
        enabled = enabled,
        minWidth = 0.dp,
        minHeight = 48.dp,
        shape = CircleShape,
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
        glowColor = glowColor,
        glowActive = enabled || isLoading,
        modifier = modifier
    ) {
        AnimatedContent(
            targetState = isLoading,
            transitionSpec = glassButtonTransition(),
            label = "auth_submit_btn"
        ) { loading ->
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = AppTheme.colors.textPrimary,
                    strokeWidth = 2.dp
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = label,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = contentTint
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = label,
                        tint = contentTint,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AuthErrorText(errorText: String?, topPadding: Dp = 0.dp) {
    AnimatedVisibility(
        visible = errorText != null,
        enter = expandVertically(
            animationSpec = tween(180, easing = FastOutSlowInEasing),
            expandFrom = Alignment.Top,
            clip = true
        ) + fadeIn(tween(150)),
        exit = shrinkVertically(
            animationSpec = tween(140, easing = FastOutSlowInEasing),
            shrinkTowards = Alignment.Top,
            clip = true
        ) + fadeOut(tween(120))
    ) {
        Text(
            text = errorText.orEmpty(),
            color = AppTheme.colors.dangerRed,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = topPadding)
        )
    }
}

@Composable
private fun InlineFieldError(message: String) {
    Text(
        text = message,
        color = AppTheme.colors.dangerRed,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 6.dp)
    )
}

// Strips trailing spaces added by Android autofill/paste while keeping intentional manual typing smooth.
private fun sanitizePasswordEdit(previous: String, incoming: String): String =
    if (incoming.length - previous.length > 1) incoming.trimEnd() else incoming

private fun sanitizePasswordSubmit(raw: String): String = raw.trimEnd()

// Minimal Crystal Glass 4x3 numeric keypad matching the live background mesh.
@Composable
private fun CrystalGlassOtpKeypad(
    enabled: Boolean,
    canBackspace: Boolean,
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = AppTheme.colors.isDark
    val keyFill = if (isDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.42f)
    val keyBorder = if (isDark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.55f)
    val keyShape = RoundedCornerShape(16.dp)
    val rows = remember {
        listOf(
            listOf('1', '2', '3'),
            listOf('4', '5', '6'),
            listOf('7', '8', '9')
        )
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        rows.forEach { digits ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                digits.forEach { d ->
                    OtpDigitKey(
                        digit = d,
                        enabled = enabled,
                        fill = keyFill,
                        border = keyBorder,
                        shape = keyShape,
                        onClick = { onDigit(d) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Spacer(modifier = Modifier.weight(1f))
            OtpDigitKey(
                digit = '0',
                enabled = enabled,
                fill = keyFill,
                border = keyBorder,
                shape = keyShape,
                onClick = { onDigit('0') },
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(52.dp)
                    .oneUiSpringClickable(
                        enabled = enabled && canBackspace,
                        pressScale = 0.92f,
                        onClick = onBackspace
                    )
                    .clip(keyShape)
                    .background(keyFill.copy(alpha = if (canBackspace) keyFill.alpha else keyFill.alpha * 0.55f))
                    .border(1.dp, keyBorder.copy(alpha = if (canBackspace) keyBorder.alpha else keyBorder.alpha * 0.5f), keyShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Backspace,
                    contentDescription = "Delete digit",
                    tint = if (canBackspace && enabled) AppTheme.colors.textPrimary else AppTheme.colors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun OtpDigitKey(
    digit: Char,
    enabled: Boolean,
    fill: Color,
    border: Color,
    shape: RoundedCornerShape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(52.dp)
            .oneUiSpringClickable(
                enabled = enabled,
                pressScale = 0.92f,
                onClick = onClick
            )
            .clip(shape)
            .background(fill)
            .border(1.dp, border, shape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = digit.toString(),
            fontSize = 22.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) AppTheme.colors.textPrimary else AppTheme.colors.textMuted
        )
    }
}

// ---- Registration format validation helpers -------------------------------

private fun normalizeCollegeEmail(raw: String, emailDomains: List<String> = emptyList()): String {
    val trimmed = raw.trim()
    val preferredDomain = emailDomains.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: "gmail.com"
    return when {
        trimmed.endsWith("@mgail.com", ignoreCase = true) -> trimmed.replace("@mgail.com", "@gmail.com", ignoreCase = true)
        trimmed.endsWith("@gamil.com", ignoreCase = true) -> trimmed.replace("@gamil.com", "@gmail.com", ignoreCase = true)
        !trimmed.contains('@') && trimmed.isNotEmpty() -> "$trimmed@$preferredDomain"
        else -> trimmed
    }
}

private fun isEmailValid(email: String): Boolean =
    android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()
