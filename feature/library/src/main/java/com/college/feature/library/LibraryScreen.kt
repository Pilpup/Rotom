package com.college.feature.library

import android.content.res.Configuration
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import com.college.core.ui.components.AppCardGroup
import com.college.core.ui.components.GlassDivider
import com.college.core.ui.components.GlassGlowButton
import com.college.core.ui.components.GlassSurface
import com.college.core.ui.components.OneUiPressSpring
import com.college.core.ui.components.glassButtonTransition
import com.college.core.ui.components.profileAccentColor
import com.college.core.ui.components.rememberLatchedPressedState
import com.college.core.ui.components.AppDivider
import com.college.core.ui.components.AppSearchPill
import com.college.core.ui.components.AppTextField
import com.college.core.ui.components.CollapsingHeaderScaffold
import com.college.core.ui.components.appTextFieldColors
import com.college.core.ui.components.connectedCardSliceShape
import com.college.core.ui.components.connectedSliceEdge
import com.college.core.ui.components.rememberCollapsingHeaderState
import com.college.core.ui.components.verticalEdgeFade
import com.college.core.ui.theme.AppTheme
import com.college.feature.library.model.Book
import com.college.feature.library.model.LibraryTab
import com.college.feature.library.scanner.BarcodeScannerModal
import com.college.feature.library.viewmodel.LibraryCatalogStore
import com.college.feature.library.viewmodel.LibraryViewModel

// Library explorer supporting catalogue browsing, staff inventory, and developer maintenance
@Composable
fun LibraryScreen(
    onBack: () -> Unit
) {
    val viewModel: LibraryViewModel = viewModel()

    // Role-dependent tab set (catalogue is for everyone, extra tiers are gated)
    val tabsEnabled = buildList {
        add(LibraryTab.CATALOGUE)
        if (viewModel.canUseStaffTools) add(LibraryTab.STAFF_INVENTORY)
        if (viewModel.isDeveloper) add(LibraryTab.DEV_MAINTENANCE)
    }
    var currentTab by remember { mutableStateOf(LibraryTab.CATALOGUE) }
    val activeTab = tabsEnabled.firstOrNull { it == currentTab } ?: LibraryTab.CATALOGUE

    var showAddBookDialog by remember { mutableStateOf(false) }
    var editingBook by remember { mutableStateOf<Book?>(null) }
    var toolsMenuExpanded by remember { mutableStateOf(false) }

    if (showAddBookDialog) {
        AddEditBookDialog(
            viewModel = viewModel,
            initial = null,
            onDismiss = { showAddBookDialog = false },
            onConfirm = { title, author, isbn, category, totalCopies, _, shelf, edition, overview, tableOfContents ->
                viewModel.addBook(
                    title = title,
                    author = author,
                    isbn = isbn,
                    category = category,
                    copies = totalCopies,
                    shelfLocation = shelf,
                    edition = edition,
                    overview = overview,
                    tableOfContents = tableOfContents
                )
                showAddBookDialog = false
            }
        )
    }

    editingBook?.let { target ->
        AddEditBookDialog(
            viewModel = viewModel,
            initial = target,
            onDismiss = { editingBook = null },
            onConfirm = { title, author, isbn, category, totalCopies, availableCopies, shelf, edition, overview, tableOfContents ->
                viewModel.editBook(
                    target.copy(
                        title = title.trim(),
                        author = author.trim(),
                        isbn = isbn.trim().replace("-", "").uppercase(),
                        category = category.trim().uppercase(),
                        totalCopies = totalCopies,
                        availableCopies = availableCopies,
                        shelfLocation = shelf.trim(),
                        edition = edition,
                        overview = overview,
                        tableOfContents = tableOfContents
                    )
                )
                editingBook = null
            }
        )
    }

    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
    ) {
        val viewingAreaHeight = if (isLandscape) 0.dp else (maxHeight * 0.28f).coerceIn(180.dp, 250.dp)

        @Composable
        fun LibraryDeveloperActions() {
            if (!viewModel.isDeveloper) return
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = AppTheme.colors.surface,
                border = null
            ) {
                Text(
                    text = "DEV",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppTheme.colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            Box {
                IconButton(onClick = { toolsMenuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Tools",
                        tint = AppTheme.colors.textSecondary
                    )
                }
                if (toolsMenuExpanded) {
                    val density = LocalDensity.current
                    val menuPositionProvider = remember(density) {
                        object : PopupPositionProvider {
                            override fun calculatePosition(
                                anchorBounds: IntRect,
                                windowSize: IntSize,
                                layoutDirection: LayoutDirection,
                                popupContentSize: IntSize
                            ): IntOffset {
                                val gapPx = with(density) { 4.dp.roundToPx() }
                                return IntOffset(
                                    x = (anchorBounds.right - popupContentSize.width).coerceAtLeast(0),
                                    y = anchorBounds.bottom + gapPx
                                )
                            }
                        }
                    }
                    Popup(
                        popupPositionProvider = menuPositionProvider,
                        onDismissRequest = { toolsMenuExpanded = false },
                        properties = PopupProperties(
                            focusable = true,
                            dismissOnBackPress = true,
                            dismissOnClickOutside = true
                        )
                    ) {
                        GlassSurface(
                            shape = RoundedCornerShape(22.dp),
                            frosted = true,
                            backdropBlur = true,
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.20f)),
                            modifier = Modifier.width(210.dp)
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            viewModel.seedSampleData()
                                            toolsMenuExpanded = false
                                        }
                                        .padding(horizontal = 16.dp, vertical = 14.dp)
                                ) {
                                    Text(
                                        text = "Seed Sample Books",
                                        fontSize = 14.sp,
                                        color = AppTheme.colors.textPrimary
                                    )
                                }
                                AppDivider(glass = true, startIndent = 16.dp)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            viewModel.clearCatalogueCache()
                                            toolsMenuExpanded = false
                                        }
                                        .padding(horizontal = 16.dp, vertical = 14.dp)
                                ) {
                                    Text(
                                        text = "Clear Catalogue Cache",
                                        fontSize = 14.sp,
                                        color = AppTheme.colors.dangerRed
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        @Composable
        fun LibraryBodyColumn(topSpacerHeight: Dp) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
                    .imePadding()
            ) {
                if (isLandscape) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            IconButton(onClick = onBack) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Back",
                                    tint = AppTheme.colors.textPrimary,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            Text(
                                text = "Library",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppTheme.colors.textPrimary
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            LibraryDeveloperActions()
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.height(topSpacerHeight))
                }

                // Cloud status notice banner
                viewModel.cloudStatusMessage?.let { notice ->
                    val isWarning = notice.contains("taken") || notice.contains("refused") || notice.contains("rejected")
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp, bottom = 8.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = if (isWarning) AppTheme.colors.warningAmberBg else AppTheme.colors.infoBlueBg,
                        border = BorderStroke(
                            1.dp,
                            if (isWarning) AppTheme.colors.warningAmber.copy(alpha = 0.5f) else AppTheme.colors.infoBlue.copy(alpha = 0.5f)
                        )
                    ) {
                        Text(
                            text = notice,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (isWarning) AppTheme.colors.warningAmber else AppTheme.colors.infoBlue,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                }

                // Segmented pill tab switcher
                if (tabsEnabled.size > 1) {
                    GlassSurface(
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp, bottom = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            tabsEnabled.forEach { tab ->
                                val isSelected = activeTab == tab
                                val tabShape = RoundedCornerShape(18.dp)
                                val tabInteraction = remember { MutableInteractionSource() }
                                val tabPressed by rememberLatchedPressedState(tabInteraction)
                                val tabOuterScale by animateFloatAsState(
                                    targetValue = if (tabPressed) 0.97f else 1f,
                                    animationSpec = OneUiPressSpring,
                                    label = "lib_tab_outer_scale"
                                )
                                val tabLabelScale by animateFloatAsState(
                                    targetValue = if (tabPressed) 1.06f else 1f,
                                    animationSpec = OneUiPressSpring,
                                    label = "lib_tab_label_scale"
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .graphicsLayer {
                                            scaleX = tabOuterScale
                                            scaleY = tabOuterScale
                                        }
                                        .clip(tabShape)
                                        .background(
                                            color = if (isSelected) AppTheme.colors.featureLibrary else Color.Transparent,
                                            shape = tabShape
                                        )
                                        .clickable(
                                            interactionSource = tabInteraction,
                                            indication = null
                                        ) { currentTab = tab }
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = when (tab) {
                                            LibraryTab.CATALOGUE -> "Catalogue"
                                            LibraryTab.STAFF_INVENTORY -> "Inventory"
                                            LibraryTab.DEV_MAINTENANCE -> "Maintenance"
                                        },
                                        fontSize = 13.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) Color.White else AppTheme.colors.textSecondary,
                                        modifier = Modifier.graphicsLayer {
                                            scaleX = tabLabelScale
                                            scaleY = tabLabelScale
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // Content Area (top & bottom alpha fade occlusion so scrolled cards dissolve cleanly)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalEdgeFade(topEdgeHeight = 18.dp, bottomEdgeHeight = 72.dp)
                ) {
                    when (activeTab) {
                        LibraryTab.CATALOGUE -> CatalogueTabContent(viewModel = viewModel)
                        LibraryTab.STAFF_INVENTORY -> StaffInventoryTabContent(
                            viewModel = viewModel,
                            onEdit = { editingBook = it }
                        )
                        LibraryTab.DEV_MAINTENANCE -> DevMaintenanceTabContent(viewModel)
                    }
                }
            }
        }

        if (isLandscape) {
            LibraryBodyColumn(topSpacerHeight = 0.dp)
        } else {
            val headerState = rememberCollapsingHeaderState(
                expandedHeight = viewingAreaHeight,
                collapsedHeight = 56.dp
            )
            CollapsingHeaderScaffold(
                title = "Library",
                state = headerState,
                onBack = onBack,
                collapsedHeight = 56.dp,
                topRightContent = {
                    LibraryDeveloperActions()
                }
            ) { headerSpacerHeight ->
                LibraryBodyColumn(topSpacerHeight = headerSpacerHeight)
            }
        }

        // Floating search bar pinned at bottom center in Catalogue (types directly, aligns with keyboard)
        if (activeTab == LibraryTab.CATALOGUE) {
            AppSearchPill(
                value = viewModel.searchQuery,
                onValueChange = { viewModel.searchQuery = it },
                placeholder = "Search library",
                modifier = Modifier.align(Alignment.BottomCenter),
                glass = true
            )
        }

        // Floating "Add Book" Pill pinned at bottom center in Staff Inventory
        if (viewModel.canUseStaffTools && activeTab == LibraryTab.STAFF_INVENTORY) {
            GlassGlowButton(
                onClick = { showAddBookDialog = true },
                shape = CircleShape,
                minHeight = 46.dp,
                glowColor = profileAccentColor(),
                glowActive = true,
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Add Book",
                        tint = profileAccentColor(),
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Add Book",
                        color = AppTheme.colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

// Catalogue tab content displaying available books in a lazy connected glass card island
@Composable
private fun CatalogueTabContent(
    viewModel: LibraryViewModel
) {
    val books = viewModel.filteredBooks

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 18.dp, bottom = 84.dp)
    ) {
        if (books.isEmpty()) {
            item(key = "catalogue_empty") {
                GlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Box(
                        modifier = Modifier.padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Text(
                                text = when {
                                    viewModel.isLoading && viewModel.searchQuery.isBlank() ->
                                        "Syncing library catalogue..."
                                    viewModel.searchQuery.isBlank() ->
                                        "The catalogue is empty."
                                    else ->
                                        "No books match your search."
                                },
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppTheme.colors.textSecondary
                            )
                            if (viewModel.catalogueSize == 0 && viewModel.isDeveloper) {
                                Text(
                                    text = "Use top-right Tools → Seed Sample Books to refill the test catalogue.",
                                    fontSize = 12.sp,
                                    color = AppTheme.colors.textMuted,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        } else {
            itemsIndexed(
                items = books,
                key = { _, book -> book.id }
            ) { index, book ->
                BookSliceItem(
                    book = book,
                    index = index,
                    totalCount = books.size,
                    staffControls = false,
                    isReserving = viewModel.isReserving(book.id),
                    onReserve = { viewModel.reserveBook(book.id) }
                )
            }
        }
    }
}

// Staff inventory tab content with holding stats and lazy book management
@Composable
private fun StaffInventoryTabContent(
    viewModel: LibraryViewModel,
    onEdit: (Book) -> Unit
) {
    val books = LibraryCatalogStore.books

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 18.dp, bottom = 84.dp)
    ) {
        item(key = "inventory_stats") {
            AppCardGroup(
                glass = true,
                modifier = Modifier.padding(bottom = 12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    InventoryStatItem(label = "Titles", value = "${viewModel.catalogueSize}")
                    InventoryStatItem(label = "On Shelf", value = "${viewModel.availableCount}")
                    InventoryStatItem(
                        label = "Borrowed",
                        value = "${viewModel.catalogueSize - viewModel.availableCount}"
                    )
                }
            }
        }

        if (books.isEmpty()) {
            item(key = "inventory_empty") {
                GlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Box(
                        modifier = Modifier.padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Catalogue is empty. Use '+ Add Book' below to start intake.",
                            color = AppTheme.colors.textMuted,
                            fontSize = 13.5.sp
                        )
                    }
                }
            }
        } else {
            itemsIndexed(
                items = books,
                key = { _, book -> book.id }
            ) { index, book ->
                BookSliceItem(
                    book = book,
                    index = index,
                    totalCount = books.size,
                    staffControls = true,
                    isReserving = viewModel.isReserving(book.id),
                    onReserve = { viewModel.reserveBook(book.id) },
                    onEdit = onEdit,
                    onDelete = { viewModel.removeBook(book.id) }
                )
            }
        }
    }
}

@Composable
private fun InventoryStatItem(label: String, value: String) {
    Column {
        Text(
            text = value,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            color = AppTheme.colors.textPrimary
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            color = AppTheme.colors.textSecondary
        )
    }
}

// Developer maintenance tab content for seeding sample data and diagnostics
@Composable
private fun DevMaintenanceTabContent(viewModel: LibraryViewModel) {
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(top = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Actions Card
        AppCardGroup(glass = true) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                GlassSurface(
                    shape = RoundedCornerShape(18.dp),
                    nested = true
                ) {
                    Text(
                        text = "DEV · CATALOGUE MAINTENANCE",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppTheme.colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
                Text(
                    text = "These actions rebuild the in-memory test catalogue. Everyday staff circulation is unaffected.",
                    fontSize = 12.5.sp,
                    color = AppTheme.colors.textSecondary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    GlassGlowButton(
                        onClick = { viewModel.seedSampleData() },
                        fillMaxWidth = true,
                        minHeight = 44.dp,
                        shape = RoundedCornerShape(22.dp),
                        glowColor = profileAccentColor(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Seed Sample Books",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppTheme.colors.textPrimary
                        )
                    }
                    GlassGlowButton(
                        onClick = { viewModel.clearCatalogueCache() },
                        fillMaxWidth = true,
                        minHeight = 44.dp,
                        shape = RoundedCornerShape(22.dp),
                        glowColor = AppTheme.colors.dangerRed,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Clear Cache",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppTheme.colors.dangerRed
                        )
                    }
                }
            }
        }

        // Diagnostics Card
        AppCardGroup(glass = true) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "DIAGNOSTICS",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppTheme.colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
                DiagnosticItem(label = "Books catalogued", value = "${viewModel.catalogueSize}")
                AppDivider()
                DiagnosticItem(label = "Copies on shelf", value = "${viewModel.availableCount}")
                AppDivider()
                DiagnosticItem(
                    label = "Copies checked out",
                    value = "${viewModel.catalogueSize - viewModel.availableCount}"
                )
                AppDivider()
                DiagnosticItem(
                    label = "Categories",
                    value = viewModel.categories.joinToString(", ").ifBlank { "—" }
                )
                AppDivider()
                DiagnosticItem(
                    label = "Backend endpoint",
                    value = "GET /api/v1/library/books",
                    isCode = true
                )
                AppDivider()
                DiagnosticItem(
                    label = "Fallback mode",
                    value = "In-memory catalogue · cloud sync best-effort"
                )
            }
        }

        Spacer(modifier = Modifier.height(76.dp))
    }
}

@Composable
private fun DiagnosticItem(
    label: String,
    value: String,
    isCode: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = AppTheme.colors.textSecondary
        )
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = AppTheme.colors.textPrimary,
            fontFamily = if (isCode) FontFamily.Monospace else FontFamily.Default,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 16.dp)
        )
    }
}

// Connected glass slice wrapper for library books matching HomeScreen & Older Sessions press shrink
@Composable
private fun BookSliceItem(
    book: Book,
    index: Int,
    totalCount: Int,
    staffControls: Boolean,
    isReserving: Boolean,
    onReserve: () -> Unit,
    onEdit: (Book) -> Unit = {},
    onDelete: (Book) -> Unit = {}
) {
    val view = LocalView.current
    var expanded by remember(book.id) { mutableStateOf(false) }
    val rowInteraction = remember { MutableInteractionSource() }
    val rowPressed by rememberLatchedPressedState(rowInteraction)
    val badgeScale by animateFloatAsState(
        targetValue = if (rowPressed) 1.12f else 1f,
        animationSpec = OneUiPressSpring,
        label = "book_badge_scale"
    )

    GlassSurface(
        shape = connectedCardSliceShape(index, totalCount, 22.dp),
        sliceEdge = connectedSliceEdge(index, totalCount),
        sliceCornerRadius = 22.dp,
        interactionSource = rowInteraction,
        onClick = {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            expanded = !expanded
        },
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (index > 0) {
                AppDivider(glass = true, startIndent = 68.dp)
            }
            BookRow(
                book = book,
                expanded = expanded,
                badgeScale = badgeScale,
                staffControls = staffControls,
                isReserving = isReserving,
                onReserve = onReserve,
                onEdit = onEdit,
                onDelete = onDelete
            )
        }
    }
}

// Single book row displaying availability badge, details, and action controls
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BookRow(
    book: Book,
    expanded: Boolean,
    badgeScale: Float,
    staffControls: Boolean = false,
    isReserving: Boolean = false,
    onReserve: () -> Unit,
    onEdit: (Book) -> Unit = {},
    onDelete: (Book) -> Unit = {}
) {
    val view = LocalView.current
    val colors = AppTheme.colors
    val badgeAccent = if (book.availableCopies > 0) colors.featureLibrary else colors.accentOrange

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        // Top Row: Glassy copies badge on left, dynamic full Title & Author in middle, Chevron on right
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            GlassSurface(
                shape = CircleShape,
                nested = true,
                modifier = Modifier
                    .size(40.dp)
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
                    Text(
                        text = "${book.availableCopies}",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = badgeAccent
                    )
                }
            }

            // Title & Author (dynamic height fitting full name and author cleanly)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = book.title,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary
                )
                Text(
                    text = book.author,
                    fontSize = 12.5.sp,
                    color = colors.textSecondary
                )
            }

            // Expand/collapse chevron indicator
            Icon(
                imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = if (expanded) "Collapse details" else "Expand details",
                tint = colors.textSecondary,
                modifier = Modifier.size(20.dp)
            )
        }

        // Expanded Details Section ("collapse box"): AnimatedVisibility avoids LazyColumn
        // Modifier.animateContentSize() node-reuse stale-height bugs when scrolling off-screen.
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)) +
                fadeIn(animationSpec = tween(durationMillis = 180)),
            exit = shrinkVertically(animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)) +
                fadeOut(animationSpec = tween(durationMillis = 140))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
            GlassDivider()

            // Metadata Section: Category, Shelf, ISBN, Edition (responsive FlowRow)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Category Pill (nested glass island)
                    GlassSurface(
                        shape = RoundedCornerShape(8.dp),
                        nested = true
                    ) {
                        Text(
                            text = book.category,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppTheme.colors.textPrimary,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }

                    // Shelf Location Pill
                    GlassSurface(
                        shape = RoundedCornerShape(8.dp),
                        nested = true
                    ) {
                        Text(
                            text = "Shelf: ${book.shelfLocation}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppTheme.colors.textPrimary,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }

                    // ISBN Pill
                    GlassSurface(
                        shape = RoundedCornerShape(8.dp),
                        nested = true
                    ) {
                        Text(
                            text = "ISBN: ${book.isbn}",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                            color = AppTheme.colors.textPrimary,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }

                    // Edition Pill (if present)
                    book.edition?.let { ed ->
                        GlassSurface(
                            shape = RoundedCornerShape(8.dp),
                            nested = true
                        ) {
                            Text(
                                text = "Edition: $ed",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppTheme.colors.textSecondary,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            // Overview section
            if (!book.overview.isNullOrBlank()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Overview",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppTheme.colors.textPrimary
                    )
                    Text(
                        text = book.overview,
                        fontSize = 12.5.sp,
                        color = AppTheme.colors.textSecondary,
                        lineHeight = 17.sp
                    )
                }
            }

            // Table of Contents section
            val tocLines = remember(book.id, book.tableOfContents) {
                book.tableOfContents
                    ?.lines()
                    ?.mapNotNull { it.trim().takeIf(String::isNotEmpty) }
                    .orEmpty()
            }
            if (tocLines.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Table of Contents",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppTheme.colors.textPrimary
                    )

                    GlassSurface(
                        shape = RoundedCornerShape(14.dp),
                        nested = true,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            tocLines.forEach { line ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Text(
                                        text = "•",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = AppTheme.colors.textSecondary
                                    )
                                    Text(
                                        text = line,
                                        fontSize = 12.sp,
                                        color = AppTheme.colors.textPrimary,
                                        lineHeight = 16.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Actions Footer
            if (staffControls || book.isAvailable) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (staffControls) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    onEdit(book)
                                },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, AppTheme.colors.surfaceBorder),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Edit,
                                    contentDescription = null,
                                    tint = AppTheme.colors.textPrimary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Edit",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppTheme.colors.textPrimary
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                    onDelete(book)
                                },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, AppTheme.colors.dangerRed.copy(alpha = 0.6f)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Delete,
                                    contentDescription = null,
                                    tint = AppTheme.colors.dangerRed,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Delete",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppTheme.colors.dangerRed
                                )
                            }
                        }
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }

                    if (book.isAvailable) {
                        GlassGlowButton(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                onReserve()
                            },
                            enabled = !isReserving,
                            minWidth = 126.dp,
                            minHeight = 38.dp,
                            shape = RoundedCornerShape(12.dp),
                            glowColor = if (isReserving) AppTheme.colors.accentOrange else profileAccentColor(),
                            glowActive = true,
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = "Reserve Copy",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.Transparent
                            )
                            AnimatedContent(
                                targetState = isReserving,
                                transitionSpec = glassButtonTransition(),
                                label = "reserve_copy_state"
                            ) { reserving ->
                                if (reserving) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(13.dp),
                                            strokeWidth = 2.dp,
                                            color = AppTheme.colors.accentOrange
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Reserving…",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = AppTheme.colors.textPrimary
                                        )
                                    }
                                } else {
                                    Text(
                                        text = "Reserve Copy",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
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
    }
}

// Dialog for adding or editing library book details and scanning barcodes
@Composable
private fun AddEditBookDialog(
    viewModel: LibraryViewModel,
    initial: Book?,
    onDismiss: () -> Unit,
    onConfirm: (
        title: String,
        author: String,
        isbn: String,
        category: String,
        totalCopies: Int,
        availableCopies: Int,
        shelfLocation: String,
        edition: String?,
        overview: String?,
        tableOfContents: String?
    ) -> Unit
) {
    val isEdit = initial != null
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var author by remember { mutableStateOf(initial?.author ?: "") }
    var isbn by remember { mutableStateOf(initial?.isbn ?: "") }
    var category by remember { mutableStateOf(initial?.category ?: "") }
    var copiesText by remember { mutableStateOf(initial?.totalCopies?.toString() ?: "1") }
    var availableText by remember { mutableStateOf(initial?.availableCopies?.toString() ?: "1") }
    var shelfText by remember { mutableStateOf(initial?.shelfLocation ?: "") }
    var edition by remember { mutableStateOf(initial?.edition ?: "") }
    var overview by remember { mutableStateOf(initial?.overview ?: "") }
    var tableOfContents by remember { mutableStateOf(initial?.tableOfContents ?: "") }

    var showBarcodeScanner by remember { mutableStateOf(false) }
    var lookupBanner by remember { mutableStateOf<String?>(null) }

    val total = copiesText.toIntOrNull()
    val available = availableText.toIntOrNull()
    val inputsValid = title.isNotBlank() && author.isNotBlank() && isbn.isNotBlank() &&
        category.isNotBlank() && total != null &&
        ((isEdit && available != null) || !isEdit)

    if (showBarcodeScanner) {
        BarcodeScannerModal(
            onDismiss = { showBarcodeScanner = false },
            onBarcodeScanned = { scannedIsbn ->
                isbn = scannedIsbn
                showBarcodeScanner = false
                viewModel.lookupBook(scannedIsbn) { result ->
                    if (result != null) {
                        title = result.title
                        author = result.author
                        edition = result.edition ?: edition
                        shelfText = result.index ?: shelfText
                        category = result.category
                        overview = result.overview ?: overview
                        tableOfContents = result.tableOfContents ?: ""
                        val tocInfo = if (!result.tableOfContents.isNullOrBlank()) {
                            val count = result.tableOfContents.lines().count { it.isNotBlank() }
                            " · $count TOC chapters found"
                        } else {
                            " · No TOC available online (left empty)"
                        }
                        lookupBanner = "Populated via ${result.source ?: "API"}$tocInfo"
                    } else {
                        lookupBanner = "Barcode: $scannedIsbn (Enter details manually or tap Auto-Fill)"
                    }
                }
            }
        )
    }

    val accent = profileAccentColor()
    val glassFieldColors = appTextFieldColors(glass = true)
    val bookFieldShape = RoundedCornerShape(18.dp)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setDimAmount(0.32f)
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onDismiss() },
            contentAlignment = Alignment.Center
        ) {
            GlassSurface(
                shape = RoundedCornerShape(22.dp),
                frosted = true,
                backdropBlur = true,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.20f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 24.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = if (isEdit) "Edit Book Details" else "Add Book",
                        fontWeight = FontWeight.Bold,
                        fontSize = 19.sp,
                        color = AppTheme.colors.textPrimary
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Barcode scanner trigger at top of intake dialog
                        if (!isEdit) {
                            GlassSurface(
                                shape = RoundedCornerShape(22.dp),
                                nested = true,
                                onClick = { showBarcodeScanner = true },
                                border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(accent.copy(alpha = 0.14f))
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.QrCodeScanner,
                                        contentDescription = null,
                                        tint = accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Scan Barcode",
                                        fontWeight = FontWeight.Bold,
                                        color = AppTheme.colors.textPrimary,
                                        fontSize = 13.5.sp
                                    )
                                }
                            }

                            lookupBanner?.let { banner ->
                                GlassSurface(
                                    shape = RoundedCornerShape(16.dp),
                                    nested = true,
                                    border = BorderStroke(
                                        1.dp,
                                        if (banner.startsWith("Populated")) accent.copy(alpha = 0.55f) else AppTheme.colors.warningAmber.copy(alpha = 0.55f)
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = banner,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (banner.startsWith("Populated")) accent else AppTheme.colors.warningAmber,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }

                        // ISBN with Auto-Fill button (placed above title for fast intake)
                        AppTextField(
                            value = isbn,
                            onValueChange = { isbn = it },
                            placeholder = { Text("ISBN *") },
                            singleLine = true,
                            shape = bookFieldShape,
                            glass = true,
                            colors = glassFieldColors,
                            trailingIcon = {
                                if (viewModel.isLookingUpBook) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = accent
                                    )
                                } else {
                                    TextButton(
                                        onClick = {
                                            viewModel.lookupBook(isbn) { result ->
                                                if (result != null) {
                                                    title = result.title
                                                    author = result.author
                                                    edition = result.edition ?: edition
                                                    shelfText = result.index ?: shelfText
                                                    category = result.category
                                                    overview = result.overview ?: overview
                                                    tableOfContents = result.tableOfContents ?: ""
                                                    val tocInfo = if (!result.tableOfContents.isNullOrBlank()) {
                                                        val count = result.tableOfContents.lines().count { it.isNotBlank() }
                                                        " · $count TOC chapters found"
                                                    } else {
                                                        " · No TOC available online (left empty)"
                                                    }
                                                    lookupBanner = "Populated via ${result.source ?: "API"}$tocInfo"
                                                } else {
                                                    lookupBanner = "No metadata found for ISBN $isbn"
                                                }
                                            }
                                        },
                                        enabled = isbn.trim().length >= 8
                                    ) {
                                        Text(
                                            text = "Auto-Fill",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = accent
                                        )
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Book Title
                        AppTextField(
                            value = title,
                            onValueChange = { title = it },
                            placeholder = { Text("Book Title *") },
                            singleLine = true,
                            shape = bookFieldShape,
                            glass = true,
                            colors = glassFieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Author
                        AppTextField(
                            value = author,
                            onValueChange = { author = it },
                            placeholder = { Text("Author *") },
                            singleLine = true,
                            shape = bookFieldShape,
                            glass = true,
                            colors = glassFieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Category
                        AppTextField(
                            value = category,
                            onValueChange = { category = it },
                            placeholder = { Text("Category *") },
                            singleLine = true,
                            shape = bookFieldShape,
                            glass = true,
                            colors = glassFieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Copies (placed above edition)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppTextField(
                                value = copiesText,
                                onValueChange = { copiesText = it.filter { c -> c.isDigit() } },
                                placeholder = { Text(if (isEdit) "Total Copies *" else "Copies *") },
                                singleLine = true,
                                shape = bookFieldShape,
                                glass = true,
                                colors = glassFieldColors,
                                modifier = Modifier.weight(1f)
                            )
                            if (isEdit) {
                                AppTextField(
                                    value = availableText,
                                    onValueChange = { availableText = it.filter { c -> c.isDigit() } },
                                    placeholder = { Text("Available *") },
                                    singleLine = true,
                                    shape = bookFieldShape,
                                    glass = true,
                                    colors = glassFieldColors,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        // Edition
                        AppTextField(
                            value = edition,
                            onValueChange = { edition = it },
                            placeholder = { Text("Edition") },
                            singleLine = true,
                            shape = bookFieldShape,
                            glass = true,
                            colors = glassFieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Index / Shelf Location
                        AppTextField(
                            value = shelfText,
                            onValueChange = { shelfText = it },
                            placeholder = { Text("Shelf Location") },
                            singleLine = true,
                            shape = bookFieldShape,
                            glass = true,
                            colors = glassFieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Overview
                        AppTextField(
                            value = overview,
                            onValueChange = { overview = it },
                            placeholder = { Text("Overview") },
                            singleLine = false,
                            shape = bookFieldShape,
                            glass = true,
                            colors = glassFieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Table of Contents
                        AppTextField(
                            value = tableOfContents,
                            onValueChange = { tableOfContents = it },
                            placeholder = { Text("Table of Contents") },
                            singleLine = false,
                            shape = bookFieldShape,
                            glass = true,
                            colors = glassFieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onDismiss) {
                            Text("Cancel", color = AppTheme.colors.textSecondary)
                        }
                        GlassGlowButton(
                            onClick = {
                                onConfirm(
                                    title,
                                    author,
                                    isbn,
                                    category,
                                    total ?: 0,
                                    available ?: 0,
                                    shelfText,
                                    edition.ifBlank { null },
                                    overview.ifBlank { null },
                                    tableOfContents.ifBlank { null }
                                )
                            },
                            enabled = inputsValid,
                            minHeight = 44.dp,
                            shape = RoundedCornerShape(22.dp),
                            glowColor = accent,
                            glowActive = inputsValid,
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = if (isEdit) "Save" else "Add Book",
                                fontWeight = FontWeight.Bold,
                                color = if (inputsValid) AppTheme.colors.textPrimary else AppTheme.colors.textMuted
                            )
                        }
                    }
                }
            }
        }
    }
}

