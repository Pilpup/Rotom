package com.college.core.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.college.core.model.Role
import com.college.core.model.User
import com.college.core.ui.theme.AppTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// Centered header area displaying page title and optional subtitle.
// When areaHeight is provided (matching HomeScreen's viewingAreaHeight = 28% screen height),
// the title aligns vertically with HomeScreen's "Rotom" and content starts right below.
@Composable
fun AppHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    areaHeight: Dp? = null
) {
    val containerModifier = if (areaHeight != null) {
        modifier
            .fillMaxWidth()
            .height(areaHeight)
    } else {
        modifier
            .fillMaxWidth()
            .padding(top = 22.dp, bottom = 14.dp)
    }
    Box(
        modifier = containerModifier,
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = title,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                color = AppTheme.colors.textPrimary,
                letterSpacing = (-0.6).sp
            )
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    color = AppTheme.colors.textSecondary
                )
            }
        }
    }
}

// User account card with title on left and avatar initial badge on right
@Composable
fun AppProfileCard(
    name: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    initial: String? = null,
    avatarBg: Color = AppTheme.colors.accentOrange,
    photoUrl: String? = null,
    onPhotoClick: (() -> Unit)? = null,
    avatarIcon: ImageVector? = null,
    border: BorderStroke? = BorderStroke(1.dp, AppTheme.colors.surfaceBorder),
    glass: Boolean = false
) {
    @Composable
    fun Content() {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    fontSize = 17.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppTheme.colors.textPrimary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    color = AppTheme.colors.textSecondary
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            if (!photoUrl.isNullOrBlank()) {
                ProfileAvatar(
                    url = photoUrl,
                    name = initial ?: name,
                    fallbackColor = avatarBg,
                    size = 46.dp,
                    onClick = onPhotoClick,
                    contentDescription = name
                )
            } else {
                // Circular avatar container
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .background(avatarBg, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (!initial.isNullOrBlank()) {
                        Text(
                            text = initial.take(1).uppercase(),
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        Icon(
                            imageVector = avatarIcon ?: Icons.Default.Person,
                            contentDescription = name,
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }

    if (glass) {
        GlassSurface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            border = border,
            onClick = onClick
        ) { Content() }
    } else {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(22.dp),
            color = AppTheme.colors.surface,
            border = border,
            modifier = modifier.fillMaxWidth()
        ) { Content() }
    }
}

// Formats department short forms (e.g. CSE, ME) to full names
fun formatDepartmentName(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    val trimmed = raw.trim()
    return when (trimmed.uppercase()) {
        "CSE", "CS", "C.S.E.", "C.S.E", "C.S." -> "Computer Science"
        "ME", "M.E.", "M.E" -> "Mechanical Engineering"
        "IT", "I.T.", "I.T" -> "Information Technology"
        "ECE", "E.C.E.", "E.C.E" -> "Electronics & Communication"
        "CE", "C.E.", "C.E", "CIVIL" -> "Civil Engineering"
        "EE", "E.E.", "E.E", "ELECTRICAL" -> "Electrical Engineering"
        "EEE", "E.E.E.", "E.E.E" -> "Electrical & Electronics"
        "BCA" -> "Computer Applications"
        "MCA" -> "Computer Applications"
        else -> {
            when {
                trimmed.equals("B-Tech CSE", ignoreCase = true) || trimmed.equals("B.Tech CSE", ignoreCase = true) -> "Computer Science"
                trimmed.equals("B-Tech ME", ignoreCase = true) || trimmed.equals("B.Tech ME", ignoreCase = true) -> "Mechanical Engineering"
                trimmed.equals("B-Tech IT", ignoreCase = true) || trimmed.equals("B.Tech IT", ignoreCase = true) -> "Information Technology"
                trimmed.equals("B-Tech ECE", ignoreCase = true) || trimmed.equals("B.Tech ECE", ignoreCase = true) -> "Electronics & Communication"
                trimmed.equals("B-Tech CE", ignoreCase = true) || trimmed.equals("B.Tech CE", ignoreCase = true) -> "Civil Engineering"
                trimmed.equals("B-Tech EE", ignoreCase = true) || trimmed.equals("B.Tech EE", ignoreCase = true) -> "Electrical Engineering"
                else -> trimmed
            }
        }
    }
}

// Pokemon 2D Game inspired Trainer Card profile component
@Composable
fun PokemonTrainerCard(
    user: User?,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onRoleClick: (() -> Unit)? = null,
    onPhotoClick: (() -> Unit)? = null,
    onPhotoDoubleClick: (() -> Unit)? = null,
    onPhotoLongClick: (() -> Unit)? = null,
    onAvatarTouchActive: ((Boolean) -> Unit)? = null
) {
    val gymBadgeColors = listOf(
        Color(0xFF64748B), // 1: Boulder / Slate
        Color(0xFF0284C7), // 2: Cascade / Blue
        Color(0xFFF59E0B), // 3: Thunder / Amber
        Color(0xFF10B981), // 4: Rainbow / Green
        Color(0xFFEC4899), // 5: Soul / Pink
        Color(0xFFF97316), // 6: Marsh / Orange
        Color(0xFFEF4444), // 7: Volcano / Red
        Color(0xFF8B5CF6)  // 8: Earth / Violet
    )

    val totalSemesters = (user?.collegeConfig?.semesterCountFor(user.program) ?: 8).coerceIn(1, 12)
    val currentSem = (user?.semester ?: if (user != null) minOf(4, totalSemesters) else 0)
    val primaryRole = user?.primaryRole
    val roleTitle = when {
        user == null -> null
        primaryRole != null -> primaryRole.name.uppercase()
        user.roles.isNotEmpty() -> user.roles.first().name.uppercase()
        else -> "STUDENT"
    }
    val avatarColor = when (primaryRole) {
        Role.TEACHER -> AppTheme.colors.primaryPurple
        Role.HOD -> AppTheme.colors.primaryPurple
        Role.DEVELOPER -> AppTheme.colors.warningAmber
        Role.STAFF -> AppTheme.colors.infoBlue
        else -> AppTheme.colors.accentOrange
    }

    GlassSurface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        frosted = true,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header: PROFILE CARD + minimal translucent ROLE tag
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(AppTheme.colors.primaryPurple)
                    )
                    Text(
                        text = "PROFILE CARD",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Black,
                        fontSize = 14.sp,
                        letterSpacing = 2.2.sp,
                        color = AppTheme.colors.textPrimary
                    )
                }
                if (!roleTitle.isNullOrBlank() && roleTitle != "GUEST") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (AppTheme.colors.isDark) Color.White.copy(alpha = 0.06f)
                                else Color.Black.copy(alpha = 0.04f)
                            )
                            .border(
                                width = 0.75.dp,
                                color = if (AppTheme.colors.isDark) Color.White.copy(alpha = 0.16f)
                                else AppTheme.colors.surfaceBorder,
                                shape = CircleShape
                            )
                            .then(
                                if (onRoleClick != null) Modifier.clickable(onClick = onRoleClick) else Modifier
                            )
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(AppTheme.colors.textSecondary.copy(alpha = 0.7f))
                        )
                        Text(
                            text = roleTitle,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Medium,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 0.8.sp,
                            color = AppTheme.colors.textSecondary
                        )
                        if (onRoleClick != null) {
                            Icon(
                                imageVector = Icons.Default.SwapHoriz,
                                contentDescription = "Change Role",
                                tint = AppTheme.colors.textSecondary,
                                modifier = Modifier.size(11.dp)
                            )
                        }
                    }
                }
            }

            // Middle: Sprite color box + Name, Roll, Dept
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                // Fixed 1:1 avatar: tap to preview, double-tap to change, hold to remove.
                ProfileAvatar(
                    url = user?.profilePhotoUrl,
                    name = user?.name,
                    fallbackColor = avatarColor,
                    size = 70.dp,
                    onClick = onPhotoClick,
                    onDoubleClick = onPhotoDoubleClick,
                    onLongClick = onPhotoLongClick,
                    onTouchActive = onAvatarTouchActive,
                    contentDescription = "Profile photo"
                )

                // Info lines (no labels/prefixes)
                Column(
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = user?.name ?: "Student",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppTheme.colors.textPrimary
                    )
                    val roll = user?.rollNumber ?: user?.email
                    if (!roll.isNullOrBlank()) {
                        Text(
                            text = roll,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            color = AppTheme.colors.textSecondary
                        )
                    }
                    val dept = formatDepartmentName(user?.department ?: user?.program)
                    if (dept.isNotBlank()) {
                        Text(
                            text = dept,
                            fontSize = 12.sp,
                            color = AppTheme.colors.textSecondary.copy(alpha = 0.75f)
                        )
                    }
                }
            }

            GlassDivider()

            // Gym badge dots (semesters 1 to 8 with number inside)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                (1..totalSemesters).forEach { sem ->
                    val isEarned = sem <= currentSem
                    val badgeColor = gymBadgeColors[(sem - 1) % gymBadgeColors.size]

                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .background(
                                color = if (isEarned) badgeColor else AppTheme.colors.surface,
                                shape = CircleShape
                            )
                            .border(
                                width = 1.5.dp,
                                color = if (isEarned) badgeColor else AppTheme.colors.surfaceBorder,
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "$sem",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = if (isEarned) Color.White else AppTheme.colors.textSecondary.copy(alpha = 0.4f)
                        )
                    }
                }
            }
        }
    }
}

// Connected slice shape so LazyColumn items visually form one unified grouped card island.
fun connectedCardSliceShape(index: Int, totalCount: Int, radius: Dp = 22.dp): Shape = when {
    totalCount <= 1 -> RoundedCornerShape(radius)
    index == 0 -> RoundedCornerShape(topStart = radius, topEnd = radius)
    index == totalCount - 1 -> RoundedCornerShape(bottomStart = radius, bottomEnd = radius)
    else -> RectangleShape
}

// Rounded container for grouping menu rows
@Composable
fun AppCardGroup(
    modifier: Modifier = Modifier,
    border: BorderStroke? = null,
    glass: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    if (glass) {
        GlassSurface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            border = border
        ) {
            Column(modifier = Modifier.fillMaxWidth(), content = content)
        }
    } else {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = AppTheme.colors.surface,
            border = border,
            modifier = modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth(), content = content)
        }
    }
}

// Menu row item with icon badge, title, subtitle, and chevron
@Composable
fun AppCardItem(
    icon: ImageVector,
    iconTint: Color,
    iconBg: Color,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    glassIcon: Boolean = false,
    trailing: (@Composable () -> Unit)? = null
) {
    val colors = AppTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by rememberLatchedPressedState(interactionSource)
    val density = LocalDensity.current
    val chevronTargetShiftPx = with(density) { 4.dp.toPx() }

    val rowScale by animateFloatAsState(
        targetValue = if (isPressed) 0.980f else 1f,
        animationSpec = OneUiPressSpring,
        label = "card_row_scale"
    )
    val badgeScale by animateFloatAsState(
        targetValue = if (isPressed) 1.14f else 1f,
        animationSpec = OneUiPressSpring,
        label = "card_badge_scale"
    )
    val innerScale by animateFloatAsState(
        targetValue = if (isPressed) 1.032f else 1f,
        animationSpec = OneUiPressSpring,
        label = "card_inner_scale"
    )
    val chevronShiftPx by animateFloatAsState(
        targetValue = if (isPressed) chevronTargetShiftPx else 0f,
        animationSpec = OneUiPressSpring,
        label = "card_chevron_shift"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = rowScale
                scaleY = rowScale
            }
            .clip(RoundedCornerShape(18.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = if (subtitle != null) 12.dp else 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Icon badge scaling up cleanly on tap & hold
        if (glassIcon) {
            GlassSurface(
                shape = CircleShape,
                nested = true,
                modifier = Modifier
                    .size(36.dp)
                    .graphicsLayer {
                        scaleX = badgeScale
                        scaleY = badgeScale
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind {
                            drawCircle(color = Color.White.copy(alpha = if (colors.isDark) 0.05f else 0.34f))
                            drawCircle(
                                brush = Brush.verticalGradient(
                                    0.0f to Color.White.copy(alpha = if (colors.isDark) 0.16f else 0.38f),
                                    0.48f to Color.Transparent
                                )
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = iconBg,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .graphicsLayer {
                        scaleX = badgeScale
                        scaleY = badgeScale
                    }
                    .background(iconBg, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = iconTint,
                    modifier = Modifier.size(19.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(14.dp))

        // Title and optional subtitle scaling gently inward/up under touch
        Column(
            modifier = Modifier
                .weight(1f)
                .graphicsLayer {
                    scaleX = innerScale
                    scaleY = innerScale
                }
        ) {
            Text(
                text = title,
                fontSize = 16.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary
            )
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = colors.textSecondary
                )
            }
        }

        // Trailing content or arrow chevron
        if (trailing != null) {
            Box(
                modifier = Modifier.graphicsLayer {
                    scaleX = innerScale
                    scaleY = innerScale
                }
            ) {
                trailing()
            }
        } else {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.textMuted.copy(alpha = 0.6f),
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer {
                        scaleX = innerScale
                        scaleY = innerScale
                        translationX = chevronShiftPx
                    }
            )
        }
    }
}

// Inset divider separating row items using the cached palette primary color
@Composable
fun AppDivider(
    modifier: Modifier = Modifier,
    glass: Boolean = false,
    startIndent: Dp = 66.dp
) {
    val colors = AppTheme.colors
    val palette = LocalProfilePalette.current
    val dividerColor = remember(palette, colors) {
        GlassRenderCache.getOrBuild(palette, colors).dividerColor
    }
    HorizontalDivider(
        color = dividerColor.copy(alpha = if (glass) 0.55f else 0.40f),
        thickness = 1.dp,
        modifier = modifier.padding(start = startIndent, end = 0.dp)
    )
}

// Floating interactive search pill pinned at bottom
@Composable
fun AppSearchPill(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Search",
    focusRequester: FocusRequester = remember { FocusRequester() },
    keyboardOptions: KeyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    onSearch: (() -> Unit)? = null,
    glass: Boolean = false
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val pillModifier = modifier
        .imePadding()
        .padding(bottom = 16.dp)
        .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null
        ) {
            focusRequester.requestFocus()
        }

    @Composable
    fun Content() {
        Row(
            modifier = Modifier
                .height(46.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Search icon on left
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = "Search",
                tint = AppTheme.colors.textSecondary,
                modifier = Modifier.size(18.dp)
            )

            Spacer(modifier = Modifier.width(8.dp))

            // Centered input field
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier
                    .widthIn(min = 52.dp, max = 240.dp)
                    .focusRequester(focusRequester),
                singleLine = true,
                keyboardOptions = keyboardOptions,
                keyboardActions = KeyboardActions(onSearch = {
                    onSearch?.invoke()
                    keyboardController?.hide()
                }),
                textStyle = TextStyle(
                    color = AppTheme.colors.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Normal,
                    textAlign = TextAlign.Center
                ),
                cursorBrush = SolidColor(AppTheme.colors.primaryPurple),
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.Center) {
                        if (value.isEmpty()) {
                            Text(
                                text = placeholder,
                                color = AppTheme.colors.textSecondary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Normal,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        innerTextField()
                    }
                }
            )

            // Right slot for clear button or symmetrical spacer
            if (value.isNotEmpty()) {
                Spacer(modifier = Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            onValueChange("")
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Clear",
                        tint = AppTheme.colors.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            } else {
                Spacer(modifier = Modifier.width(26.dp))
            }
        }
    }

    if (glass) {
        val isDark = AppTheme.colors.isDark
        GlassSurface(
            modifier = pillModifier,
            shape = RoundedCornerShape(24.dp),
            nested = true
        ) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawBehind {
                        drawRect(
                            color = if (isDark) Color(0xFF0A0E1B).copy(alpha = 0.84f)
                            else Color(0xFFF7F9FC).copy(alpha = 0.88f)
                        )
                        drawRect(
                            brush = GlassStaticAssets.bgNoiseBrush,
                            alpha = if (isDark) 0.06f else 0.035f
                        )
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.White.copy(alpha = if (isDark) 0.08f else 0.24f),
                                0.55f to Color.Transparent
                            )
                        )
                    }
            )
            Content()
        }
    } else {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = AppTheme.colors.surface,
            border = BorderStroke(1.dp, AppTheme.colors.surfaceBorder),
            shadowElevation = if (AppTheme.colors.isDark) 0.dp else 4.dp,
            modifier = pillModifier
        ) { Content() }
    }
}

// Text field color styling matching active theme (with optional Crystal Glass mode)
@Composable
fun appTextFieldColors(
    unfocusedBorderColor: Color = AppTheme.colors.surfaceBorder,
    focusedBorderColor: Color = AppTheme.colors.primaryPurple,
    glass: Boolean = false
): TextFieldColors {
    val resolvedUnfocusedBorder = if (glass) Color.White.copy(alpha = 0.16f) else unfocusedBorderColor
    val resolvedFocusedBorder = if (glass) Color.White.copy(alpha = 0.45f) else focusedBorderColor
    val resolvedFocusedLabel = if (glass) AppTheme.colors.textPrimary else AppTheme.colors.primaryPurple
    val resolvedCursor = if (glass) AppTheme.colors.textPrimary else AppTheme.colors.primaryPurple
    val resolvedContainer = if (glass) Color.White.copy(alpha = 0.04f) else AppTheme.colors.surface
    val resolvedFocusedContainer = if (glass) Color.White.copy(alpha = 0.08f) else AppTheme.colors.surface
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = AppTheme.colors.textPrimary,
        unfocusedTextColor = AppTheme.colors.textPrimary,
        focusedContainerColor = resolvedFocusedContainer,
        unfocusedContainerColor = resolvedContainer,
        focusedBorderColor = resolvedFocusedBorder,
        unfocusedBorderColor = resolvedUnfocusedBorder,
        focusedLabelColor = resolvedFocusedLabel,
        unfocusedLabelColor = AppTheme.colors.textSecondary,
        cursorColor = resolvedCursor
    )
}

@Composable
private fun rememberOverlayDropdownPositionProvider(): PopupPositionProvider {
    val density = LocalDensity.current
    val safeTopPx = (8f * density.density).toInt()
    return remember(density) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize
            ): IntOffset {
                val maxY = (windowSize.height - popupContentSize.height - safeTopPx).coerceAtLeast(safeTopPx)
                val y = anchorBounds.top.coerceIn(safeTopPx, maxY)
                return IntOffset(x = anchorBounds.left, y = y)
            }
        }
    }
}

// Compact Crystal Glass dropdown selector matching Teacher setup & Auth forms.
@Composable
fun GlassDropdownField(
    label: String,
    selectedValue: String,
    options: List<String>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Select $label",
    scrollable: Boolean = true,
    maxDropdownHeight: Dp = 200.dp,
    onBeforeExpand: (() -> Boolean)? = null
) {
    var expanded by remember { mutableStateOf(false) }
    var anchorWidthPx by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var pendingOpenJob by remember { mutableStateOf<Job?>(null) }

    val accent = profileAccentColor()
    val shape = RoundedCornerShape(22.dp)

    Box(
        modifier = modifier.onGloballyPositioned { coordinates ->
            if (coordinates.size.width != anchorWidthPx) anchorWidthPx = coordinates.size.width
        }
    ) {
        GlassSurface(
            shape = shape,
            onClick = {
                pendingOpenJob?.cancel()
                pendingOpenJob = null
                if (expanded) {
                    expanded = false
                } else {
                    val didSnap = onBeforeExpand?.invoke() ?: false
                    if (didSnap) {
                        pendingOpenJob = scope.launch {
                            delay(150)
                            expanded = true
                            pendingOpenJob = null
                        }
                    } else {
                        expanded = true
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .defaultMinSize(minHeight = 32.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (expanded) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary
                    )
                    Spacer(modifier = Modifier.height(1.dp))
                    Text(
                        text = selectedValue.ifEmpty { placeholder },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selectedValue.isNotEmpty()) AppTheme.colors.textPrimary else AppTheme.colors.textMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                Icon(
                    imageVector = Icons.Filled.ArrowDropDown,
                    contentDescription = "Select $label",
                    tint = if (expanded) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary,
                    modifier = Modifier
                        .size(20.dp)
                        .rotate(if (expanded) 180f else 0f)
                )
            }
        }

        if (expanded) {
            val density = LocalDensity.current
            val positionProvider = rememberOverlayDropdownPositionProvider()

            Popup(
                popupPositionProvider = positionProvider,
                onDismissRequest = { expanded = false },
                properties = PopupProperties(
                    focusable = true,
                    dismissOnBackPress = true,
                    dismissOnClickOutside = true
                )
            ) {
                val anchorWidthDp = with(density) { anchorWidthPx.toDp() }
                GlassSurface(
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.48f)),
                    frosted = true,
                    backdropBlur = true,
                    modifier = Modifier.width(if (anchorWidthDp > 0.dp) anchorWidthDp else 280.dp)
                ) {
                    val columnModifier = if (scrollable) {
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = maxDropdownHeight)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                    }

                    val itemShape = RoundedCornerShape(16.dp)
                    Column(
                        modifier = columnModifier,
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        options.forEach { option ->
                            val isSelected = option == selectedValue
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(itemShape)
                                    .oneUiSpringClickable(pressScale = 0.96f) {
                                        onSelect(option)
                                        expanded = false
                                    }
                                    .background(
                                        color = if (isSelected) accent.copy(alpha = 0.22f) else Color.Transparent,
                                        shape = itemShape
                                    )
                                    .padding(horizontal = 12.dp, vertical = 11.dp)
                            ) {
                                Text(
                                    text = option,
                                    fontSize = 14.5.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = AppTheme.colors.textPrimary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// Reusable dropdown popup field matching OutlinedTextField / AppTextField styling with
// screen-clamped frosted popup menu and optional header snap callback.
@Composable
fun AppDropdownField(
    label: String,
    selectedValue: String,
    options: List<String>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Select $label",
    allowEmpty: Boolean = true,
    glass: Boolean = false,
    colors: TextFieldColors = appTextFieldColors(glass = glass),
    fieldShape: Shape = RoundedCornerShape(if (glass) 18.dp else 12.dp),
    scrollable: Boolean = true,
    onBeforeExpand: (() -> Boolean)? = null
) {
    var expanded by remember { mutableStateOf(false) }
    var anchorWidthPx by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var pendingOpenJob by remember { mutableStateOf<Job?>(null) }
    val accent = profileAccentColor()

    val allOptions = remember(options, allowEmpty) {
        if (allowEmpty && !options.contains("")) listOf("") + options else options
    }

    val toggleDropdown: () -> Unit = {
        pendingOpenJob?.cancel()
        pendingOpenJob = null
        if (expanded) {
            expanded = false
        } else {
            val didSnap = onBeforeExpand?.invoke() ?: false
            if (didSnap) {
                pendingOpenJob = scope.launch {
                    delay(150)
                    expanded = true
                    pendingOpenJob = null
                }
            } else {
                expanded = true
            }
        }
    }

    Box(
        modifier = modifier.onGloballyPositioned { coordinates ->
            if (coordinates.size.width != anchorWidthPx) anchorWidthPx = coordinates.size.width
        }
    ) {
        OutlinedTextField(
            value = selectedValue,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            placeholder = { Text(placeholder, color = AppTheme.colors.textSecondary) },
            colors = colors,
            shape = fieldShape,
            trailingIcon = {
                IconButton(onClick = toggleDropdown) {
                    Icon(
                        imageVector = Icons.Filled.ArrowDropDown,
                        contentDescription = "Select $label",
                        tint = if (expanded) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary,
                        modifier = Modifier.rotate(if (expanded) 180f else 0f)
                    )
                }
            },
            modifier = Modifier.fillMaxWidth()
        )

        // Transparent overlay consuming clicks across the read-only OutlinedTextField
        Surface(
            onClick = toggleDropdown,
            color = Color.Transparent,
            modifier = Modifier.matchParentSize()
        ) {}

        if (expanded) {
            val density = LocalDensity.current
            val positionProvider = rememberOverlayDropdownPositionProvider()

            Popup(
                popupPositionProvider = positionProvider,
                onDismissRequest = { expanded = false },
                properties = PopupProperties(
                    focusable = true,
                    dismissOnBackPress = true,
                    dismissOnClickOutside = true
                )
            ) {
                val anchorWidthDp = with(density) { anchorWidthPx.toDp() }
                val popupProgress = remember { Animatable(0f) }
                LaunchedEffect(Unit) {
                    popupProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing)
                    )
                }
                val menuModifier = Modifier
                    .width(if (anchorWidthDp > 0.dp) anchorWidthDp else 280.dp)
                    .graphicsLayer {
                        val s = 0.94f + 0.06f * popupProgress.value
                        scaleX = s
                        scaleY = s
                        alpha = popupProgress.value
                        transformOrigin = TransformOrigin(0.5f, 0f)
                    }
                val itemShape = RoundedCornerShape(16.dp)
                val menuContent: @Composable () -> Unit = {
                    val colModifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = if (scrollable) 196.dp else 440.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                    Column(
                        modifier = colModifier,
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        allOptions.forEach { option ->
                            val isSelected = option == selectedValue
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(itemShape)
                                    .oneUiSpringClickable(pressScale = 0.96f) {
                                        onSelect(option)
                                        expanded = false
                                    }
                                    .background(
                                        color = if (isSelected) accent.copy(alpha = 0.22f) else Color.Transparent,
                                        shape = itemShape
                                    )
                                    .padding(horizontal = 12.dp, vertical = 11.dp)
                            ) {
                                Text(
                                    text = if (option.isEmpty()) "— None (Empty) —" else option,
                                    fontSize = 14.5.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (option.isEmpty()) {
                                        AppTheme.colors.textSecondary
                                    } else {
                                        AppTheme.colors.textPrimary
                                    }
                                )
                            }
                        }
                    }
                }
                val isDark = AppTheme.colors.isDark
                if (glass) {
                    GlassSurface(
                        shape = RoundedCornerShape(22.dp),
                        frosted = true,
                        backdropBlur = true,
                        modifier = menuModifier
                            .background(
                                color = if (isDark) Color.White.copy(alpha = 0.04f) else Color.White.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(22.dp)
                            )
                    ) {
                        menuContent()
                    }
                } else {
                    val menuBg = if (isDark) {
                        lerp(Color(0xFF141822), accent, 0.08f)
                    } else {
                        lerp(Color(0xFFF7F9FC), accent, 0.05f)
                    }
                    val menuBorder = accent.copy(alpha = if (isDark) 0.28f else 0.24f)
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = menuBg,
                        shadowElevation = if (isDark) 10.dp else 6.dp,
                        border = BorderStroke(1.dp, menuBorder),
                        modifier = menuModifier
                    ) {
                        menuContent()
                    }
                }
            }
        }
    }
}

// Text input field with smooth edge auto-scrolling when dragging cursor
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current.copy(
        color = AppTheme.colors.textPrimary,
        fontSize = 15.5.sp
    ),
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    supportingText: @Composable (() -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = true,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    shape: Shape = RoundedCornerShape(12.dp),
    glass: Boolean = false,
    colors: TextFieldColors = appTextFieldColors(glass = glass)
) {
    // Track cursor selection state
    var textFieldValue by remember {
        mutableStateOf(TextFieldValue(text = value, selection = TextRange(value.length)))
    }

    // Synchronize selection when incoming text changes
    if (textFieldValue.text != value) {
        val newEnd = textFieldValue.selection.end.coerceIn(0, value.length)
        val newStart = textFieldValue.selection.start.coerceIn(0, value.length)
        textFieldValue = textFieldValue.copy(
            text = value,
            selection = TextRange(newStart, newEnd)
        )
    }

    val scrollState = rememberScrollState()
    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val edgeThresholdPx = with(density) { 36.dp.toPx() }

    // Auto-scroll when dragging cursor or typing near edges
    LaunchedEffect(textFieldValue.selection, textFieldValue.text, viewportWidthPx, textLayoutResult) {
        val layout = textLayoutResult ?: return@LaunchedEffect
        if (viewportWidthPx <= 0) return@LaunchedEffect

        // Guard against stale text layout result when typing fast
        val transformed = visualTransformation.filter(AnnotatedString(textFieldValue.text))
        val layoutLength = layout.layoutInput.text.length
        if (layoutLength != transformed.text.length) {
            return@LaunchedEffect
        }

        val rawCursor = textFieldValue.selection.start.coerceIn(0, textFieldValue.text.length)
        val transformedCursor = try {
            transformed.offsetMapping.originalToTransformed(rawCursor).coerceIn(0, layoutLength)
        } catch (_: Throwable) {
            rawCursor.coerceIn(0, layoutLength)
        }

        while (isActive) {
            val cursorRect = try {
                layout.getCursorRect(transformedCursor)
            } catch (_: Throwable) {
                break
            }
            val cursorX = cursorRect.left
            val viewStart = scrollState.value.toFloat()
            val viewEnd = viewStart + viewportWidthPx

            if (cursorX > viewEnd - edgeThresholdPx && scrollState.canScrollForward) {
                val distance = (cursorX - (viewEnd - edgeThresholdPx)).coerceAtLeast(1f)
                val step = (distance / edgeThresholdPx * 18f).coerceIn(6f, 28f)
                scrollState.scrollBy(step)
                delay(16L)
            } else if (cursorX < viewStart + edgeThresholdPx && scrollState.canScrollBackward) {
                val distance = ((viewStart + edgeThresholdPx) - cursorX).coerceAtLeast(1f)
                val step = (distance / edgeThresholdPx * 18f).coerceIn(6f, 28f)
                scrollState.scrollBy(-step)
                delay(16L)
            } else {
                break
            }
        }
    }

    // Input component wrapped in horizontal scroller
    BasicTextField(
        value = textFieldValue,
        onValueChange = { newValue ->
            val sanitized = if (singleLine) {
                newValue.copy(text = newValue.text.replace("\n", "").replace("\r", ""))
            } else {
                newValue
            }
            textFieldValue = sanitized
            if (sanitized.text != value) {
                onValueChange(sanitized.text)
            }
        },
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = false,
        maxLines = if (singleLine) 1 else Int.MAX_VALUE,
        visualTransformation = visualTransformation,
        onTextLayout = { textLayoutResult = it },
        interactionSource = interactionSource,
        cursorBrush = SolidColor(if (glass) AppTheme.colors.textPrimary else AppTheme.colors.primaryPurple),
        decorationBox = @Composable { innerTextField ->
            OutlinedTextFieldDefaults.DecorationBox(
                value = textFieldValue.text,
                innerTextField = {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { coordinates ->
                                viewportWidthPx = coordinates.size.width
                            }
                            .horizontalScroll(scrollState)
                    ) {
                        innerTextField()
                    }
                },
                enabled = enabled,
                singleLine = singleLine,
                visualTransformation = visualTransformation,
                interactionSource = interactionSource,
                isError = isError,
                label = label,
                placeholder = placeholder,
                supportingText = supportingText,
                leadingIcon = leadingIcon,
                trailingIcon = trailingIcon,
                colors = colors,
                container = {
                    OutlinedTextFieldDefaults.ContainerBox(
                        enabled = enabled,
                        isError = isError,
                        interactionSource = interactionSource,
                        colors = colors,
                        shape = shape
                    )
                }
            )
        }
    )
}

// Subtle vertical scrollbar indicator drawn on right edge when scrollable
fun Modifier.appScrollbar(
    state: ScrollState,
    color: Color = Color.Gray.copy(alpha = 0.35f),
    width: Dp = 4.dp
): Modifier = drawWithContent {
    drawContent()
    if (state.maxValue > 0) {
        val totalHeight = size.height
        val barHeight = (totalHeight * (totalHeight / (state.maxValue + totalHeight))).coerceAtLeast(32.dp.toPx())
        val barOffset = (state.value.toFloat() / state.maxValue) * (totalHeight - barHeight)
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width - width.toPx() - 2.dp.toPx(), barOffset),
            size = Size(width.toPx(), barHeight),
            cornerRadius = CornerRadius(width.toPx() / 2, width.toPx() / 2)
        )
    }
}

// Liquid Glass pull-to-refresh container: activates only on downward overscroll from top,
// snaps to a frosted orb spinner while loading completes, and stays clear on initial load.
@Composable
fun GlassPullToRefreshContainer(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    indicatorColor: Color = profileAccentColor(),
    content: @Composable BoxScope.() -> Unit
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val triggerPx = with(density) { 72.dp.toPx() }
    val maxPullPx = with(density) { 116.dp.toPx() }
    val restingPx = with(density) { 52.dp.toPx() }

    var pullOffsetPx by remember { mutableFloatStateOf(0f) }
    var isPullRefreshing by remember { mutableStateOf(false) }
    var crossedTrigger by remember { mutableStateOf(false) }

    LaunchedEffect(enabled) {
        if (!enabled) {
            isPullRefreshing = false
            pullOffsetPx = 0f
            crossedTrigger = false
        }
    }

    LaunchedEffect(isRefreshing) {
        if (!isRefreshing) {
            pullOffsetPx = 0f
            crossedTrigger = false
            isPullRefreshing = false
        }
    }

    LaunchedEffect(isPullRefreshing, isRefreshing) {
        if (isPullRefreshing && !isRefreshing) {
            delay(380)
            if (!isRefreshing) {
                isPullRefreshing = false
                pullOffsetPx = 0f
                crossedTrigger = false
            }
        }
    }

    val nestedScrollConnection = remember(triggerPx, maxPullPx, enabled) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!enabled || isPullRefreshing) return Offset.Zero
                if (source == NestedScrollSource.Drag && available.y < 0f && pullOffsetPx > 0f) {
                    val consumedY = (-available.y).coerceAtMost(pullOffsetPx)
                    pullOffsetPx = (pullOffsetPx - consumedY).coerceAtLeast(0f)
                    if (pullOffsetPx < triggerPx) crossedTrigger = false
                    return Offset(0f, -consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (!enabled || isPullRefreshing) return Offset.Zero
                if (source == NestedScrollSource.Drag && available.y > 0f) {
                    val next = (pullOffsetPx + available.y * 0.45f).coerceIn(0f, maxPullPx)
                    if (next >= triggerPx && !crossedTrigger) {
                        crossedTrigger = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    } else if (next < triggerPx && crossedTrigger) {
                        crossedTrigger = false
                    }
                    pullOffsetPx = next
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!enabled) {
                    pullOffsetPx = 0f
                    crossedTrigger = false
                    return Velocity.Zero
                }
                if (!isPullRefreshing && pullOffsetPx >= triggerPx) {
                    isPullRefreshing = true
                    crossedTrigger = false
                    onRefresh()
                } else if (!isPullRefreshing) {
                    pullOffsetPx = 0f
                    crossedTrigger = false
                }
                return Velocity.Zero
            }
        }
    }

    val targetOffset = when {
        isPullRefreshing -> restingPx
        else -> pullOffsetPx
    }
    val animatedOffset by animateFloatAsState(
        targetValue = targetOffset,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "glass_pull_offset"
    )
    val fraction = ((animatedOffset) / triggerPx).coerceIn(0f, 1f)

    Box(
        modifier = modifier.nestedScroll(nestedScrollConnection)
    ) {
        content()

        if (animatedOffset > 2f || isPullRefreshing) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset { IntOffset(0, (animatedOffset - with(density) { 26.dp.toPx() }).roundToInt()) }
                    .alpha(fraction.coerceIn(0.15f, 1f))
            ) {
                GlassSurface(
                    shape = CircleShape,
                    frosted = true,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isPullRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = indicatorColor
                            )
                        } else {
                            CircularProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = indicatorColor
                            )
                        }
                    }
                }
            }
        }
    }
}
