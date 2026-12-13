// Profile Palette — provided at app root so glass surfaces tint without per-island params

package com.college.core.ui.components

import androidx.compose.runtime.staticCompositionLocalOf
import com.college.core.model.DefaultProfilePalette
import com.college.core.model.ProfilePalette

val LocalProfilePalette = staticCompositionLocalOf<ProfilePalette?> { DefaultProfilePalette }
