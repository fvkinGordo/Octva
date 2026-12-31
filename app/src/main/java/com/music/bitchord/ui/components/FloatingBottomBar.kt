package com.music.bitchord.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.rememberHaptics
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

data class BottomTab(
    val label: String,
    val icon: ImageVector,
)

/**
 * The gap between the pill's glass edge and the tabs inside it.
 *
 * Apple's selection sits about 4pt in from its tab bar's edge, measured off
 * the WWDC Liquid Glass frames; it was 8 here, then 6.
 *
 * Shared with [GlassNavBar], which is meant to measure the same as this bar
 * rather than merely near it.
 */
internal val PILL_INSET = 4.dp

/**
 * The tab bar's margin at either side of the screen: Apple's is 19pt, wider
 * than the page's own [BAR_GUTTER].
 */
internal val NAV_BAR_GUTTER = 14.dp

/** Horizontal gap between individual tabs inside the 4-tab pill. */
internal val TAB_ITEM_SPACING = 2.dp

/** Vertical padding inside each tab when showing icons only (keeps pill sleek & centered). */
internal val TAB_VERTICAL_PADDING_ICONS_ONLY = 11.dp

/**
 * How far above [floatingBarInsets] the bar sits: on a gesture inset of 15dp
 * this puts its foot 21dp off the screen's edge, where Apple's is.
 */
internal val NAV_BAR_LIFT = 6.dp

/**
 * How far the floating bars stand off the bottom edge: the system navigation
 * bar's inset, but never less than a gesture bar's.
 *
 * With the gesture hint (or the navigation bar itself) switched off that inset
 * is zero, and the tab bar dropped onto the screen's very edge. It keeps the
 * height it has with the hint showing instead. Three-button navigation is
 * taller than the floor, so it still wins there.
 */
internal val floatingBarInsets: WindowInsets
    @Composable get() = WindowInsets.navigationBars.union(WindowInsets(bottom = GESTURE_BAR_FLOOR))

/** A gesture bar's inset — 45px at the test phone's 3x density. */
private val GESTURE_BAR_FLOOR = 15.dp

/**
 * Each tab's own vertical padding, and the counterweight to [PILL_INSET].
 *
 * The pill has no height of its own — it is whatever its contents come to — so
 * taking 2dp off the inset above would have shortened the whole bar by 4. The
 * same 2dp is added back here instead, which leaves the bar's outer height
 * exactly where it was and moves the boundary rather than the bar. The two
 * numbers are a pair: change one and the bar's height moves unless the other
 * moves against it.
 */
internal val TAB_VERTICAL_PADDING = 6.5.dp

/** The gap between a tab's glyph and its label, in both bars. */
internal val TAB_ICON_LABEL_GAP = 1.dp

/**
 * A tab's glyph box. Apple's glyphs stand 21 to 24pt in a bar 61pt tall, a
 * larger share of it than these had at 25dp in 70; at 28 they come out at
 * Apple's sizes, and with the padding above the bar is 62dp.
 */
internal val TAB_ICON_SIZE = 28.dp

/** A tab's label: tuned so 4 tabs (including "Biblioteca") fit cleanly without clipping. */
@Composable
internal fun tabLabelStyle(): TextStyle =
    MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp, letterSpacing = 0.1.sp)

/**
 * The spring the selection indicator and the tab glyphs both travel on.
 *
 * Damping 0.72 rather than the 0.5 it was: half-damped overshoots two or three
 * times, and a run of diminishing bounces is what makes a control read as a
 * spring rather than as a material. This settles on the second approach — one
 * soft pass beyond the mark and done — which is the difference between bouncy
 * and alive.
 *
 * Stiffness 320 puts the whole movement at roughly a third of a second, quick
 * enough that the tap and the arrival feel like one event.
 */
internal val GlassSpring = spring<Float>(dampingRatio = 0.72f, stiffness = 320f)

/**
 * How far the indicator elongates along its travel, at full stride.
 *
 * This is the part that reads as liquid rather than as a sliding rectangle. A
 * shape crossing a gap under its own momentum does not stay the shape it was:
 * it draws out along the direction it is going and gathers itself back at the
 * end. Driven off how far there is still to go, so it is widest in the middle
 * of the trip and exactly itself once it arrives — no state to keep, and it
 * falls out of a drag for free, since dragging is nothing but a long way still
 * to go.
 *
 * Sixteen percent is enough to be felt and not enough to be caught at: past
 * about a fifth the pill starts reading as a stretched image of itself.
 */
internal const val STRETCH = 0.16f

/**
 * How much of the stretch is taken back out of the indicator's height.
 *
 * Half, not all. Conserving area exactly is what a drop of water does, and it
 * is too much here — the indicator sits behind a glyph that is not deforming
 * with it, and a full counter-squash reads as the pill being crushed rather
 * than drawn. Half keeps the sense of something with a volume to redistribute
 * while leaving the glyph its ground.
 */
internal const val SQUASH = 0.5f

/** Gap between the 4-tab pill and the standalone circular Search button. */
internal val SPLIT_BAR_SPACING = 8.dp

/** Fallback height of the expanded bottom search pill before the tab bar measures. */
internal val SEARCH_PILL_HEIGHT = 62.dp

/** Extra breathing room between the bottom search pill and the top of the IME. */
internal val SEARCH_IME_LIFT = 10.dp

/** Critically damped spring so the search morph settles cleanly at 0f/1f with no bounce-back glitch. */
internal val SearchMorphSpring = spring<Float>(dampingRatio = 1f, stiffness = 380f)

/**
 * Single surface that morphs seamlessly between the right-aligned circular
 * Search button (`progress = 0f`) and the full-width bottom search pill
 * (`progress = 1f`), anchored to the right edge at the exact height of the
 * tab bar so it never shifts vertically.
 */
@Composable
internal fun MorphingSearchPill(
    progress: Float,
    isSearching: Boolean,
    barHeight: Dp,
    maxWidth: Dp,
    searchIcon: ImageVector,
    searchLabel: String,
    searchIconTint: Color,
    onCircleClick: () -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    placeholder: String,
    focusRequester: FocusRequester,
    focusRequested: Boolean,
    onFocusHandled: () -> Unit,
    onDismissSearch: () -> Unit,
    contentColor: Color,
    surfaceModifier: Modifier,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val haptics = rememberHaptics()

    LaunchedEffect(focusRequested, isSearching) {
        if (focusRequested && isSearching) {
            delay(80)
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
            onFocusHandled()
        }
    }

    val clamped = progress.coerceIn(0f, 1f)
    val currentWidth = lerp(barHeight, maxWidth, clamped)
    val circleIconAlpha = (1f - clamped * 2.5f).coerceIn(0f, 1f)
    val fieldAlpha = ((clamped - 0.25f) / 0.75f).coerceIn(0f, 1f)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .width(currentWidth)
            .height(barHeight)
            .then(surfaceModifier)
            .then(
                if (!isSearching && clamped < 0.05f) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        haptics.play(Haptic.Select)
                        onCircleClick()
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        if (circleIconAlpha > 0.01f) {
            Icon(
                imageVector = searchIcon,
                contentDescription = searchLabel,
                tint = searchIconTint,
                modifier = Modifier
                    .size(TAB_ICON_SIZE)
                    .graphicsLayer { alpha = circleIconAlpha },
            )
        }

        if (fieldAlpha > 0.01f) {
            val compact = barHeight <= 52.dp
            val textStyle = if (compact) {
                MaterialTheme.typography.bodyMedium
            } else {
                MaterialTheme.typography.bodyLarge
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = fieldAlpha }
                    .padding(
                        start = if (compact) 14.dp else 18.dp,
                        end = if (compact) 4.dp else 6.dp,
                    ),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = contentColor.copy(alpha = 0.7f),
                    modifier = Modifier
                        .size(if (compact) 18.dp else 20.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            if (query.isNotBlank()) {
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                onSubmit()
                            }
                        },
                )

                Spacer(Modifier.width(if (compact) 8.dp else 10.dp))

                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier.weight(1f),
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = textStyle,
                            color = contentColor.copy(alpha = 0.55f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = textStyle.copy(color = contentColor),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                onSubmit()
                            },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester),
                    )
                }

                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            haptics.play(Haptic.Tick)
                            onQueryChange("")
                            runCatching { focusRequester.requestFocus() }
                            keyboardController?.show()
                        },
                        modifier = Modifier.size(if (compact) 32.dp else 36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Cancel,
                            contentDescription = null,
                            tint = contentColor.copy(alpha = 0.6f),
                            modifier = Modifier.size(if (compact) 16.dp else 18.dp),
                        )
                    }
                }

                IconButton(
                    onClick = {
                        haptics.play(Haptic.Select)
                        focusManager.clearFocus()
                        keyboardController?.hide()
                        onDismissSearch()
                    },
                    modifier = Modifier.size(if (compact) 38.dp else 44.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = null,
                        tint = contentColor.copy(alpha = 0.85f),
                        modifier = Modifier.size(if (compact) 20.dp else 22.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
fun FloatingBottomBar(
    tabs: List<BottomTab>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    /** Called when the user taps the currently active tab (scroll-to-top). */
    onActiveTabTap: () -> Unit = {},
    isSearching: Boolean = false,
    searchQuery: String = "",
    onSearchQueryChange: (String) -> Unit = {},
    onSearchSubmit: () -> Unit = {},
    searchPlaceholder: String = "",
    searchFocusRequester: FocusRequester = remember { FocusRequester() },
    searchFocusRequested: Boolean = false,
    onSearchFocusHandled: () -> Unit = {},
    onDismissSearch: () -> Unit = {},
) {
    val pillShape = RoundedCornerShape(percent = 50)
    val container = MaterialTheme.colorScheme.surface
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val useGlass = LocalLiquidGlassEnabled.current && isGlassSupported()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val labelMode by AppSettings.navBarLabelMode.collectAsStateWithLifecycle()
    // The glass settle is exactly the motion "reduce animation" promises to
    // drop — snapping both the indicator's travel and the glyph's pop to
    // their target leaves the tap itself instant rather than eased.
    val glassSpec: AnimationSpec<Float> = if (reduceAnimation) snap() else GlassSpring

    val pillTabs = if (tabs.size > 1) tabs.dropLast(1) else tabs
    val searchTab = if (tabs.size > 1) tabs.last() else null
    val searchTabIndex = tabs.lastIndex
    val pillSelectedIndex = if (selectedIndex in pillTabs.indices) selectedIndex else -1

    var dragOffset by remember { mutableFloatStateOf(0f) }
    val haptics = rememberHaptics()
    val density = LocalDensity.current
    val currentSelectedIndex by rememberUpdatedState(pillSelectedIndex.coerceAtLeast(0))

    var rowSize by remember { mutableStateOf(IntSize.Zero) }
    var measuredBarHeightPx by remember { mutableIntStateOf(0) }
    val barHeight = if (measuredBarHeightPx > 0) {
        with(density) { measuredBarHeightPx.toDp() }
    } else {
        SEARCH_PILL_HEIGHT
    }

    val gapPx = with(density) { TAB_ITEM_SPACING.toPx() }
    val n = pillTabs.size

    // With weight(1f) + spacedBy(gap):
    //   tabWidth = (rowWidth - gap*(n-1)) / n
    //   tab i left edge = i * (tabWidth + gap) = i * (rowWidth + gap) / n
    val tabWidthPx = if (rowSize.width > 0 && n > 0) {
        (rowSize.width - gapPx * (n - 1)) / n
    } else 0f
    val tabStepPx = if (rowSize.width > 0 && n > 0) {
        (rowSize.width + gapPx) / n
    } else 0f

    // The drag below runs in one coroutine for the life of the bar, so it
    // reads everything that can change under it through these. Read plainly,
    // each would stay what it was on the first touch.
    val currentTabStepPx by rememberUpdatedState(tabStepPx)
    val currentLastIndex by rememberUpdatedState(pillTabs.lastIndex)
    val currentOnTabSelected by rememberUpdatedState(onTabSelected)

    val pillTargetPx = if (tabStepPx > 0f && pillSelectedIndex >= 0) {
        pillSelectedIndex * tabStepPx + dragOffset
    } else 0f

    val animatedPillOffset by animateFloatAsState(
        targetValue = pillTargetPx,
        animationSpec = glassSpec,
        label = "pillOffset",
    )

    // How much of a tab's stride is still ahead of the indicator: 0 at rest,
    // toward 1 in the middle of a move or under a drag that has run away from
    // it. The stretch below is a function of this and nothing else, which is
    // what keeps it honest — the shape can only be deformed while it is
    // actually behind where it is going.
    val lag = if (tabStepPx > 0f) {
        (abs(pillTargetPx - animatedPillOffset) / tabStepPx).coerceIn(0f, 1f)
    } else {
        0f
    }

    var lastHapticTab by remember { mutableIntStateOf(pillSelectedIndex.coerceAtLeast(0)) }

    LaunchedEffect(pillSelectedIndex) {
        dragOffset = 0f
        if (pillSelectedIndex >= 0) lastHapticTab = pillSelectedIndex
    }

    val searchProgress by animateFloatAsState(
        targetValue = if (isSearching) 1f else 0f,
        animationSpec = if (reduceAnimation) snap() else SearchMorphSpring,
        label = "floatingBarSearchMorph",
    )

    val navInsetsBottom = floatingBarInsets.asPaddingValues().calculateBottomPadding()
    val imeBottom = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val bottomPadding = if (isSearching && imeBottom > 0.dp) {
        maxOf(navInsetsBottom + NAV_BAR_LIFT, imeBottom + SEARCH_IME_LIFT)
    } else {
        navInsetsBottom + NAV_BAR_LIFT
    }

    val surfaceModifier: @Composable () -> Modifier = {
        Modifier
            .clip(pillShape)
            .then(
                if (reduceDynamicBlur) {
                    Modifier.background(container)
                } else if (useGlass) {
                    Modifier.liquidGlass(shape = pillShape)
                } else {
                    Modifier.optimizedHazeEffect(
                        state = hazeState,
                        style = HazeMaterials.regular(container),
                    )
                },
            )
            .border(GLASS_EDGE_WIDTH, GLASS_EDGE_COLOR, pillShape)
    }

    val glassTint = glassContentColor()
    val adaptiveTint = if (useGlass) glassTint else null

    var lastNonSearchTabIndex by remember {
        mutableIntStateOf(if (selectedIndex != searchTabIndex) selectedIndex else 0)
    }
    if (selectedIndex != searchTabIndex && selectedIndex in pillTabs.indices) {
        lastNonSearchTabIndex = selectedIndex
    }
    val lastTab = pillTabs.getOrNull(lastNonSearchTabIndex) ?: pillTabs.firstOrNull()

    BoxWithConstraints(
        modifier = modifier
            .padding(horizontal = NAV_BAR_GUTTER)
            .padding(bottom = bottomPadding)
            .fillMaxWidth(),
    ) {
        val fullWidth = maxWidth
        val clampedSearch = searchProgress.coerceIn(0f, 1f)
        val tabPillFullWidth = (fullWidth - barHeight - SPLIT_BAR_SPACING).coerceAtLeast(barHeight)
        val tabPillWidth = if (lastTab != null) {
            lerp(tabPillFullWidth, barHeight, clampedSearch)
        } else {
            tabPillFullWidth
        }
        val tabsContentAlpha = (1f - clampedSearch * 2.4f).coerceIn(0f, 1f)
        val singleTabIconAlpha = ((clampedSearch - 0.18f) / 0.82f).coerceIn(0f, 1f)

        // Left 4-tab pill: physically shrinks in place down to a single circular button
        // showing the last active tab while the Search circle grows beside it.
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .width(tabPillWidth)
                .then(if (clampedSearch > 0.001f) Modifier.height(barHeight) else Modifier)
                .onSizeChanged { if (clampedSearch <= 0.001f && it.height > 0) measuredBarHeightPx = it.height }
                .then(surfaceModifier())
                .then(
                    if (isSearching && lastTab != null) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            haptics.play(Haptic.Select)
                            onDismissSearch()
                        }
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (tabsContentAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = PILL_INSET, vertical = PILL_INSET)
                        .graphicsLayer { alpha = tabsContentAlpha },
                ) {
                    if (tabWidthPx > 0f && pillSelectedIndex >= 0) {
                        Box(
                            modifier = Modifier
                                .width(with(density) { tabWidthPx.toDp() })
                                .height(with(density) { rowSize.height.toDp() })
                                .graphicsLayer {
                                    translationX = animatedPillOffset
                                    scaleX = 1f + lag * STRETCH
                                    scaleY = 1f - lag * STRETCH * SQUASH
                                }
                                .clip(pillShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { if (clampedSearch <= 0.001f) rowSize = it }
                            .pointerInput(Unit) {
                                var totalDrag = 0f
                                var dragStartIndex = currentSelectedIndex
                                detectHorizontalDragGestures(
                                    onDragStart = {
                                        totalDrag = 0f
                                        dragStartIndex = currentSelectedIndex
                                    },
                                    onDragCancel = { dragOffset = 0f },
                                    onDragEnd = {
                                        val step = currentTabStepPx
                                        if (step > 0f) {
                                            val absoluteIndexFloat = (dragStartIndex + totalDrag / step)
                                                .coerceIn(0f, currentLastIndex.toFloat())
                                            val newIndex = absoluteIndexFloat.roundToInt()
                                            if (newIndex != currentSelectedIndex) {
                                                currentOnTabSelected(newIndex)
                                            }
                                        }
                                        dragOffset = 0f
                                    },
                                    onHorizontalDrag = { _, delta ->
                                        val step = currentTabStepPx
                                        if (step <= 0f) return@detectHorizontalDragGestures
                                        totalDrag += delta
                                        val absoluteIndexFloat = (dragStartIndex + totalDrag / step)
                                            .coerceIn(0f, currentLastIndex.toFloat())
                                        dragOffset = absoluteIndexFloat * step - currentSelectedIndex * step

                                        val approxTab = absoluteIndexFloat.roundToInt()
                                        if (approxTab != lastHapticTab) {
                                            haptics.play(Haptic.Tick)
                                            lastHapticTab = approxTab
                                        }
                                    },
                                )
                            },
                        horizontalArrangement = Arrangement.spacedBy(TAB_ITEM_SPACING),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        pillTabs.forEachIndexed { index, tab ->
                            BottomBarItem(
                                tab = tab,
                                selected = index == pillSelectedIndex,
                                labelMode = labelMode,
                                glassSpec = glassSpec,
                                selectedTint = adaptiveTint,
                                unselectedTint = adaptiveTint?.copy(alpha = 0.65f),
                                onClick = { onTabSelected(index) },
                                onActiveTabTap = onActiveTabTap,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            if (singleTabIconAlpha > 0.01f && lastTab != null) {
                Icon(
                    imageVector = lastTab.icon,
                    contentDescription = lastTab.label,
                    tint = adaptiveTint ?: MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .size(TAB_ICON_SIZE)
                        .graphicsLayer { alpha = singleTabIconAlpha },
                )
            }
        }

        // Right circular Search button that physically expands leftward up to the last-tab circle.
        if (searchTab != null) {
            val searchSelected = selectedIndex == searchTabIndex
            val searchTint by animateColorAsState(
                targetValue = if (searchSelected) {
                    adaptiveTint ?: MaterialTheme.colorScheme.primary
                } else {
                    adaptiveTint?.copy(alpha = 0.85f) ?: MaterialTheme.colorScheme.onSurfaceVariant
                },
                animationSpec = tween(200),
                label = "searchCircleTint",
            )
            val searchMaxWidth = if (lastTab != null) {
                (fullWidth - barHeight - SPLIT_BAR_SPACING).coerceAtLeast(barHeight)
            } else {
                fullWidth
            }
            MorphingSearchPill(
                progress = searchProgress,
                isSearching = isSearching,
                barHeight = barHeight,
                maxWidth = searchMaxWidth,
                searchIcon = searchTab.icon,
                searchLabel = searchTab.label,
                searchIconTint = searchTint,
                onCircleClick = { onTabSelected(searchTabIndex) },
                query = searchQuery,
                onQueryChange = onSearchQueryChange,
                onSubmit = onSearchSubmit,
                placeholder = searchPlaceholder,
                focusRequester = searchFocusRequester,
                focusRequested = searchFocusRequested,
                onFocusHandled = onSearchFocusHandled,
                onDismissSearch = onDismissSearch,
                contentColor = adaptiveTint ?: MaterialTheme.colorScheme.onSurface,
                surfaceModifier = surfaceModifier(),
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

@Composable
private fun BottomBarItem(
    tab: BottomTab,
    selected: Boolean,
    labelMode: AppSettings.NavBarLabelMode,
    glassSpec: AnimationSpec<Float>,
    onClick: () -> Unit,
    onActiveTabTap: () -> Unit,
    modifier: Modifier = Modifier,
    /** Overrides the theme's primary/onSurfaceVariant tint — see the glass branch above. */
    selectedTint: Color? = null,
    unselectedTint: Color? = null,
) {
    // The same spring the indicator rides, so the glyph arriving and the glass
    // arriving are one movement rather than two that nearly agree.
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.08f else 1f,
        animationSpec = glassSpec,
        label = "tabScale",
    )
    val haptics = rememberHaptics()
    val tint by animateColorAsState(
        targetValue = if (selected) {
            selectedTint ?: MaterialTheme.colorScheme.primary
        } else {
            unselectedTint ?: MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(200),
        label = "tabTint",
    )
    val iconsOnly = labelMode == AppSettings.NavBarLabelMode.ICONS_ONLY
    val showLabel = labelMode == AppSettings.NavBarLabelMode.ALWAYS ||
        (labelMode == AppSettings.NavBarLabelMode.SELECTED_ONLY && selected)
    val verticalPadding = if (iconsOnly) TAB_VERTICAL_PADDING_ICONS_ONLY else TAB_VERTICAL_PADDING

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .clip(RoundedCornerShape(percent = 50))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                if (selected) {
                    onActiveTabTap()
                } else {
                    haptics.play(Haptic.Select)
                }
                onClick()
            }
            .padding(vertical = verticalPadding),
    ) {
        Icon(
            imageVector = tab.icon,
            contentDescription = tab.label,
            tint = tint,
            modifier = Modifier
                .size(TAB_ICON_SIZE)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
        )
        if (showLabel) {
            Spacer(Modifier.height(TAB_ICON_LABEL_GAP))
            Text(
                text = tab.label,
                style = tabLabelStyle(),
                color = tint,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
