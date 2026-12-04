package com.attendance.ble.shell

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.college.core.model.Role
import com.college.core.network.NetworkResult
import com.college.core.network.model.RegisterCompleteRequest
import com.college.core.network.model.RegisterRequest
import com.college.core.network.model.TokenResponse
import com.college.core.network.repository.AuthRepository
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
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
    var otpInput by remember { mutableStateOf("") }
    var otpStatus by remember { mutableStateOf(OtpVisualStatus.IDLE) }
    var pendingVerifiedSession by remember { mutableStateOf<TokenResponse?>(null) }
    var pendingRegistrationToken by remember { mutableStateOf<String?>(null) }
    var otpErrorPulseKey by remember { mutableIntStateOf(0) }
    var verifiedBoxCount by remember { mutableIntStateOf(0) }
    var resendCooldown by remember { mutableIntStateOf(0) }
    var cooldownJob by remember { mutableStateOf<Job?>(null) }

    fun submitOtpVerification(rawCode: String) {
        val code = rawCode.trim()
        if (code.length != 6 || isAuthLoading || otpStatus == OtpVisualStatus.SUCCESS) return
        isAuthLoading = true
        otpStatus = OtpVisualStatus.VERIFYING
        authErrorText = null
        scope.launch(Dispatchers.IO) {
            if (isRegisterMode) {
                val result = AuthRepository.default.verifyRegisterOtp(pendingEmail, code, applySession = false)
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
                            }
                        }
                        is NetworkResult.Error, is NetworkResult.Exception -> {
                            otpStatus = OtpVisualStatus.ERROR
                            otpErrorPulseKey += 1
                        }
                    }
                }
            } else {
                val result = AuthRepository.default.verifyLoginOtp(pendingEmail, code, applySession = false)
                withContext(Dispatchers.Main) {
                    isAuthLoading = false
                    when (result) {
                        is NetworkResult.Success -> {
                            pendingRegistrationToken = null
                            pendingVerifiedSession = result.data
                            otpStatus = OtpVisualStatus.SUCCESS
                        }
                        is NetworkResult.Error, is NetworkResult.Exception -> {
                            otpStatus = OtpVisualStatus.ERROR
                            otpErrorPulseKey += 1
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
    var emailInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var rollNumberInput by remember { mutableStateOf("") }
    var courseInput by remember { mutableStateOf("") }
    var branchInput by remember { mutableStateOf("") }
    var semesterInput by remember { mutableStateOf("") }
    var roleInput by remember { mutableStateOf("") }
    var secretTokenInput by remember { mutableStateOf("") }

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
    // Read IME visibility before BoxWithConstraints(.imePadding()) consumes it
    val isImeVisible = WindowInsets.ime.getBottom(density) > 0

    // Live registration format validation (pure string checks, recomputed on input)
    val cleanPassword = passwordInput.trimEnd()
    val studentRollError = if (selectedRole == Role.STUDENT) rollNumberFormatError(rollNumberInput.trim()) else null
    val normalizedEmail = normalizeCollegeEmail(emailInput)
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

        LaunchedEffect(currentStep) {
            if (currentStep == AuthStep.OTP_VERIFICATION) {
                otpStatus = OtpVisualStatus.IDLE
                verifiedBoxCount = 0
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
            }
        }

        if (currentStep == AuthStep.CREDENTIALS) {
            val headerState = rememberCollapsingHeaderState(
                expandedHeight = viewingAreaHeight,
                collapsedHeight = 56.dp
            )

            // Snap the header up when the keyboard opens on Sign In or Register, and keep it snapped up.
            LaunchedEffect(isImeVisible) {
                if (isImeVisible) {
                    headerState.collapseIfExpanded()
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
                    scope.launch(Dispatchers.IO) {
                        val result = AuthRepository.default.login(email, password)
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
                    password = finalPassword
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

            CollapsingHeaderScaffold(
                title = if (isRegisterMode) "Create Account" else "Sign In",
                state = headerState,
                onBack = onBack,
                collapsedHeight = 56.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding()
            ) { headerSpacerHeight ->
                Box(modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Spacer(modifier = Modifier.height(headerSpacerHeight))

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .verticalEdgeFade(topEdgeHeight = 14.dp, bottomEdgeHeight = 32.dp)
                                .appScrollbar(formScrollState)
                                .verticalScroll(formScrollState)
                                .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                        // Matches HomeScreen's 14.dp gap under viewingAreaHeight and clears verticalEdgeFade top fade cleanly.
                        Spacer(modifier = Modifier.height(0.dp))

                        val fieldShape = RoundedCornerShape(18.dp)
                        // Sliding Crystal Glass segmented mode switcher
                        GlassSurface(
                            shape = RoundedCornerShape(22.dp),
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
                                    animationSpec = spring(
                                        stiffness = Spring.StiffnessMediumLow,
                                        dampingRatio = Spring.DampingRatioNoBouncy
                                    ),
                                    label = "auth_mode_pill_offset"
                                )
                                val signInTextColor by animateColorAsState(
                                    targetValue = if (!isRegisterMode) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary,
                                    animationSpec = tween(180),
                                    label = "auth_signin_tab_color"
                                )
                                val registerTextColor by animateColorAsState(
                                    targetValue = if (isRegisterMode) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary,
                                    animationSpec = tween(180),
                                    label = "auth_register_tab_color"
                                )

                                // Sliding frosted indicator pill (borderless, concentric 18.dp inside 22.dp card)
                                GlassSurface(
                                    shape = RoundedCornerShape(18.dp),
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
                                            .clip(RoundedCornerShape(18.dp))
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
                                            .clip(RoundedCornerShape(18.dp))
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

                        val signInPassFocus = remember { FocusRequester() }
                        val regEmailFocus = remember { FocusRequester() }
                        val regPassFocus = remember { FocusRequester() }

                        var isEmailFocused by remember { mutableStateOf(false) }
                        var isPasswordFocused by remember { mutableStateOf(false) }

                        // Input fields inside card container
                        GlassSurface(
                            shape = RoundedCornerShape(22.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                if (!isRegisterMode) {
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
                                            onNext = { signInPassFocus.requestFocus() }
                                        ),
                                        glass = true,
                                        colors = fieldColors,
                                        shape = fieldShape,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .onFocusChanged { isEmailFocused = it.isFocused }
                                    )
                                    if (emailError != null && !isEmailFocused) {
                                        InlineFieldError(emailError)
                                    }

                                    AppTextField(
                                        value = passwordInput,
                                        onValueChange = { incoming ->
                                            passwordInput = sanitizePasswordEdit(passwordInput, incoming)
                                        },
                                        label = { Text("Password") },
                                        placeholder = { Text("Enter your password") },
                                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Password,
                                            imeAction = ImeAction.Done
                                        ),
                                        keyboardActions = KeyboardActions(
                                            onDone = {
                                                if (signInCanSubmit) {
                                                    submitSignIn()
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
                                            .focusRequester(signInPassFocus)
                                    )
                                } else {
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
                                            onNext = { regPassFocus.requestFocus() }
                                        ),
                                        glass = true,
                                        colors = fieldColors,
                                        shape = fieldShape,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(regEmailFocus)
                                            .onFocusChanged { isEmailFocused = it.isFocused }
                                    )
                                    if (emailError != null && !isEmailFocused) {
                                        InlineFieldError(emailError)
                                    }

                                    AppTextField(
                                        value = passwordInput,
                                        onValueChange = { incoming ->
                                            passwordInput = sanitizePasswordEdit(passwordInput, incoming)
                                        },
                                        label = { Text("Password") },
                                        placeholder = { Text("Min. 6 characters") },
                                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                        singleLine = true,
                                        isError = passwordError != null && !isPasswordFocused,
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Password,
                                            imeAction = ImeAction.Done
                                        ),
                                        keyboardActions = KeyboardActions(
                                            onDone = {
                                                if (registerFormValid && !isAuthLoading) {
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
                                            .focusRequester(regPassFocus)
                                            .onFocusChanged { isPasswordFocused = it.isFocused }
                                    )
                                    if (passwordError != null && !isPasswordFocused) {
                                        InlineFieldError(passwordError)
                                    }
                                }

                                AuthErrorText(authErrorText)
                            }
                        }

                        Spacer(modifier = Modifier.height(84.dp))
                    }
                }

                    FloatingAuthSubmitPill(
                        visible = if (!isRegisterMode) signInFormValid else registerFormValid,
                        label = if (!isRegisterMode) "Next" else "Verify",
                        isLoading = isAuthLoading,
                        glowColor = crystalAccent,
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            if (!isRegisterMode) submitSignIn() else submitRegisterPhase1()
                        },
                        modifier = Modifier.align(Alignment.BottomEnd)
                    )
                }
            }
        } else if (currentStep == AuthStep.OTP_VERIFICATION) {
            // OTP step: card + circular arrow above, Telegram-style Crystal Glass keypad docked below.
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
                        shape = RoundedCornerShape(22.dp),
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
                                    if (digitChar != null) {
                                        lastDigit = digitChar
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
                                                text = lastDigit.toString(),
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
                                                    purpose = if (isRegisterMode) "REGISTER" else "LOGIN"
                                                )
                                                withContext(Dispatchers.Main) {
                                                    isAuthLoading = false
                                                    if (result is NetworkResult.Success) {
                                                        startCooldownTimer()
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
        } else {
            // Registration Phase 2: Role & academic/staff details after email OTP verification.
            val profileHeaderState = rememberCollapsingHeaderState(
                expandedHeight = viewingAreaHeight,
                collapsedHeight = 56.dp
            )
            val profileScrollState = rememberScrollState()
            val profileSecretFocus = remember { FocusRequester() }
            var isRollFocused by remember { mutableStateOf(false) }

            val snapProfileHeaderForDropdown: () -> Boolean = {
                focusManager.clearFocus()
                profileHeaderState.collapseIfExpanded()
            }

            LaunchedEffect(isImeVisible) {
                if (isImeVisible) {
                    profileHeaderState.collapseIfExpanded()
                }
            }

            val returnToCredentials: () -> Unit = {
                pendingRegistrationToken = null
                authErrorText = null
                currentStep = AuthStep.CREDENTIALS
            }

            BackHandler(enabled = currentStep == AuthStep.REGISTER_PROFILE) {
                returnToCredentials()
            }

            val isRoleValid = selectedRole != null
            val isAcademicValid = if (selectedRole == Role.STUDENT) {
                courseInput.isNotBlank() &&
                    (if (courseInput == "BCA") true else branchInput.isNotBlank()) &&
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

            CollapsingHeaderScaffold(
                title = "About You",
                state = profileHeaderState,
                onBack = returnToCredentials,
                collapsedHeight = 56.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding()
            ) { headerSpacerHeight ->
                Box(modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Spacer(modifier = Modifier.height(headerSpacerHeight))

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .verticalEdgeFade(topEdgeHeight = 14.dp, bottomEdgeHeight = 32.dp)
                                .appScrollbar(profileScrollState)
                                .verticalScroll(profileScrollState)
                                .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                        Spacer(modifier = Modifier.height(0.dp))
                        val fieldShape = RoundedCornerShape(18.dp)

                        GlassSurface(
                            shape = RoundedCornerShape(22.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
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
                                    scrollable = false,
                                    onBeforeExpand = snapProfileHeaderForDropdown,
                                    modifier = Modifier.fillMaxWidth()
                                )

                                AnimatedVisibility(
                                    visible = selectedRole != null,
                                    enter = expandVertically(
                                        animationSpec = tween(220, easing = FastOutSlowInEasing),
                                        expandFrom = Alignment.Top,
                                        clip = false
                                    ) + fadeIn(tween(180)),
                                    exit = shrinkVertically(
                                        animationSpec = tween(180, easing = FastOutSlowInEasing),
                                        shrinkTowards = Alignment.Top,
                                        clip = false
                                    ) + fadeOut(tween(140))
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        if (selectedRole == Role.STUDENT) {
                                            AppTextField(
                                                value = rollNumberInput,
                                                onValueChange = { incoming ->
                                                    rollNumberInput = incoming.filter { it.isDigit() }.take(12)
                                                },
                                                label = { Text("Roll Number") },
                                                placeholder = { Text("e.g. 251340101019") },
                                                singleLine = true,
                                                isError = studentRollError != null && (!isRollFocused || rollNumberInput.length == 12),
                                                keyboardOptions = KeyboardOptions(
                                                    keyboardType = KeyboardType.Number,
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
                                            if (rollNumberInput.isNotEmpty() && studentRollError != null && (!isRollFocused || rollNumberInput.length == 12)) {
                                                InlineFieldError(studentRollError)
                                            }

                                            AppDropdownField(
                                                label = "Course",
                                                selectedValue = courseInput,
                                                options = listOf("B-Tech", "BCA"),
                                                onSelect = { selectedCourse ->
                                                    courseInput = selectedCourse
                                                    if (selectedCourse == "BCA") {
                                                        branchInput = ""
                                                    }
                                                },
                                                placeholder = "Select Course",
                                                allowEmpty = false,
                                                glass = true,
                                                colors = fieldColors,
                                                scrollable = false,
                                                onBeforeExpand = snapProfileHeaderForDropdown,
                                                modifier = Modifier.fillMaxWidth()
                                            )

                                            AnimatedVisibility(
                                                visible = courseInput == "B-Tech",
                                                enter = expandVertically(
                                                    animationSpec = tween(200, easing = FastOutSlowInEasing),
                                                    expandFrom = Alignment.Top,
                                                    clip = false
                                                ) + fadeIn(tween(160)),
                                                exit = shrinkVertically(
                                                    animationSpec = tween(160, easing = FastOutSlowInEasing),
                                                    shrinkTowards = Alignment.Top,
                                                    clip = false
                                                ) + fadeOut(tween(120))
                                            ) {
                                                AppDropdownField(
                                                    label = "Branch",
                                                    selectedValue = branchInput,
                                                    options = listOf(
                                                        "Computer Science",
                                                        "Information Technology",
                                                        "Electronics & Communication",
                                                        "Mechanical Engineering",
                                                        "Civil Engineering",
                                                        "Electrical Engineering"
                                                    ),
                                                    onSelect = { branchInput = it },
                                                    placeholder = "Select Branch",
                                                    allowEmpty = false,
                                                    glass = true,
                                                    colors = fieldColors,
                                                    scrollable = true,
                                                    onBeforeExpand = snapProfileHeaderForDropdown,
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }

                                            val availableSemesters = remember { (1..8).map { "Semester $it" } }
                                            AppDropdownField(
                                                label = "Semester",
                                                selectedValue = semesterInput,
                                                options = availableSemesters,
                                                onSelect = { semesterInput = it },
                                                placeholder = "Select Semester",
                                                allowEmpty = false,
                                                glass = true,
                                                colors = fieldColors,
                                                scrollable = true,
                                                onBeforeExpand = snapProfileHeaderForDropdown,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        } else if (selectedRole == Role.TEACHER || selectedRole == Role.STAFF) {
                                            val isTeacher = selectedRole == Role.TEACHER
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

                                AuthErrorText(authErrorText)
                            }
                        }

                        Spacer(modifier = Modifier.height(84.dp))
                    }
                }

                    FloatingAuthSubmitPill(
                        visible = profileFormValid,
                        label = "Done",
                        isLoading = isAuthLoading,
                        glowColor = crystalAccent,
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            focusManager.clearFocus()
                            val regToken = pendingRegistrationToken ?: return@FloatingAuthSubmitPill
                            val activeRole = selectedRole ?: Role.STUDENT
                            val isStudent = activeRole == Role.STUDENT
                            val semNumber = semesterInput.substringAfter("Semester ").trim().toIntOrNull()
                            val req = RegisterCompleteRequest(
                                registrationToken = regToken,
                                role = activeRole.name,
                                rollNumber = rollNumberInput.trim(),
                                department = if (isStudent) (if (courseInput == "BCA") "BCA" else branchInput) else "Faculty",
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
                        },
                        modifier = Modifier.align(Alignment.BottomEnd)
                    )
                }
            }
        }

        BackHandler(enabled = currentStep == AuthStep.OTP_VERIFICATION && otpStatus != OtpVisualStatus.SUCCESS) {
            currentStep = AuthStep.CREDENTIALS
            authErrorText = null
            otpInput = ""
            otpStatus = OtpVisualStatus.IDLE
            verifiedBoxCount = 0
        }

        if (currentStep == AuthStep.OTP_VERIFICATION) {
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
}

/**
 * Bouncy floating oval crystal pill docked above the IME/bottom bar on the right.
 * Pops in once the form's required fields become valid and stays visible while loading.
 */
@Composable
private fun FloatingAuthSubmitPill(
    visible: Boolean,
    label: String,
    isLoading: Boolean,
    glowColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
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
private fun AuthErrorText(errorText: String?) {
    AnimatedVisibility(
        visible = errorText != null,
        enter = expandVertically(
            animationSpec = tween(180, easing = FastOutSlowInEasing),
            expandFrom = Alignment.Top,
            clip = false
        ) + fadeIn(tween(150)),
        exit = shrinkVertically(
            animationSpec = tween(140, easing = FastOutSlowInEasing),
            shrinkTowards = Alignment.Top,
            clip = false
        ) + fadeOut(tween(120))
    ) {
        Text(
            text = errorText.orEmpty(),
            color = AppTheme.colors.dangerRed,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 4.dp)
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

// College roll number: <admission-year xx><college code 13401010><roll xx> = 12
// digits, e.g. 251340101019 = 25 (2025 admission) + 13401010 + roll 19
private const val COLLEGE_ID_CODE = "13401010"

private fun rollNumberFormatError(roll: String): String? {
    return when {
        roll.any { !it.isDigit() } -> "Roll number must contain digits only"
        roll.length != 12 -> "Roll number must be exactly 12 digits"
        roll.substring(2, 10) != COLLEGE_ID_CODE -> "Digits 3-10 must be the college code $COLLEGE_ID_CODE"
        else -> null
    }
}

// Auto-completes bare usernames to Gmail and repairs common typos:
private fun normalizeCollegeEmail(raw: String): String {
    val trimmed = raw.trim()
    return when {
        trimmed.endsWith("@mgail.com", ignoreCase = true) -> trimmed.replace("@mgail.com", "@gmail.com", ignoreCase = true)
        trimmed.endsWith("@gamil.com", ignoreCase = true) -> trimmed.replace("@gamil.com", "@gmail.com", ignoreCase = true)
        !trimmed.contains('@') -> "$trimmed@gmail.com"
        else -> trimmed
    }
}

private fun isEmailValid(email: String): Boolean =
    android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()
