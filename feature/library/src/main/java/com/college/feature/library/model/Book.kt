package com.college.feature.library.model

import androidx.compose.runtime.Immutable

// Book Model — kept module-local so :core:model stays feature-agnostic
@Immutable
data class Book(
    val id: String,
    val title: String,
    val author: String,
    val isbn: String,
    val category: String,
    val totalCopies: Int,
    val availableCopies: Int,
    val shelfLocation: String = "Main Hall",
    val edition: String? = null,
    val overview: String? = null,
    val tableOfContents: String? = null
) {
    val isAvailable: Boolean get() = availableCopies > 0
}
