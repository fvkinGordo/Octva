/*
 * The bar's structure and its inline/expanded behaviour are
 * EchoMusicApp/Echo-Music's AppFloatingNavBar + FloatingMiniPlayer (GPL-3.0),
 * over the FloatingTabBar vendored in [com.music.bitchord.ui.components.floatingtabbar].
 * BitChord's own tabs, song model, transport and haptics are wired through it in
 * place of Echo's Screens routing and PlayerConnection.
 */
@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.music.bitchord.ui.components

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.floatingtabbar.FloatingTabBar
import com.music.bitchord.ui.components.floatingtabbar.FloatingTabBarDefaults
import com.music.bitchord.ui.components.floatingtabbar.FloatingTabBarScrollConnection
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.rememberHaptics
import com.music.bitchord.playback.MusicOnlyPlayback
import com.music.bitchord.ui.player.PlayerDock
import com.music.bitchord.ui.player.rememberPlayerSkipMotion
import com.music.bitchord.ui.player.PlayerPlayPauseGlyph
import com.music.bitchord.ui.player.rememberPlayerPlayPauseMotion
import com.music.bitchord.ui.player.AndroidMusicVideo
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.fillMaxSize

/**
 * The liquid glass navigation bar: the iOS 26 shape where the now playing
 * controls and the tabs are one component rather than two stacked bars.
 *
 * Expanded, it is a full width now playing pill sitting over the tab pill, with
 * Search as the pill's last tab. Scrolling down collapses it inline — the tabs
 * fold down to just the selected one, the now playing controls narrow into the
 * gap between it and Search, and the whole thing becomes a single row the width
 * of the screen. Scrolling back up expands it. The fold is driven by
 * [scrollConnection], which the page's scroll has to be dispatched into for any
 * of this to move; see MainActivity's `nestedScroll`.
 *
 * Every surface here samples the app backdrop through [Modifier.liquidGlass], so
 * this is only ever used where that is supported and switched on — off either,
 * MainActivity draws [MiniPlayer] and [FloatingBottomBar] instead.
 *
 * [song] null means nothing is playing, and the accessory is simply absent: the
 * bar is then the tab pill and Search alone, and the collapse still works.
 */
@Composable
fun GlassNavBar(
    tabs: List<BottomTab>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    scrollConnection: FloatingTabBarScrollConnection,
    song: Song?,
    isPlaying: Boolean,
    isLoading: Boolean,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onExpand: () -> Unit,
    /** @see com.music.bitchord.data.listentogether.ListenTogether.State.controlsLocked */
    controlsLocked: Boolean = false,
    onBlockedControl: () -> Unit = {},
    /** Where the player's artwork lands when it closes into this bar. */
    dock: PlayerDock? = null,
    /** Dragging the bar's player up into the full player. */
    pull: MiniPlayerPull? = null,
    /** False while the expanded player covers either accessory density. */
    animationsActive: Boolean = true,
    modifier: Modifier = Modifier,
    /** Called when the user taps the currently active tab (scroll-to-top). */
    onActiveTabTap: () -> Unit = {},
    autoMixArtwork: (@Composable (String?, Modifier) -> Unit)? = null,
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
    // Held for the same reason [tabs] is. The glass factory below closes over
    // this shape, and a fresh RoundedCornerShape each pass means a fresh factory
    // lambda, which the tab bar sees as a changed argument and recomposes on.
    val pillShape = remember { RoundedCornerShape(percent = 50) }
    val contentColor = glassContentColor()
    val selectedColor = contentColor
    val unselectedColor = contentColor.copy(alpha = 0.65f)
    val haptics = rememberHaptics()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val labelMode by AppSettings.navBarLabelMode.collectAsStateWithLifecycle()
    val iconsOnly = labelMode == AppSettings.NavBarLabelMode.ICONS_ONLY

    // The tab content lambdas below are captured once per contentKey and held
    // until it changes, so a click handler that reached back to this call's
    // `onTabSelected` would go stale the moment anything it closes over moved.
    // Held through a state that is always current instead, which also keeps the
    // handler out of the key.
    val currentOnTabSelected by rememberUpdatedState(onTabSelected)

    // Search is a standalone circle at the end of the row in both expanded and
    // collapsed states (matching the pill's height and corner radius).
    val standaloneIndex = tabs.lastIndex

    // A factory, not a value — see the note in FloatingTabBar's header. Each of
    // the three surfaces gets its own glass modifier and so its own shape cache.
    // The theme's own glass tint, as the liquid top bar has it — no white wash.
    val glassSurface: @Composable () -> Modifier = { Modifier.liquidGlass(shape = pillShape) }

    val navInsetsBottom = floatingBarInsets.asPaddingValues().calculateBottomPadding()
    val imeBottom = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val isImeVisible = imeBottom > 0.dp
    val bottomPadding = if (isSearching && isImeVisible) {
        maxOf(navInsetsBottom + NAV_BAR_LIFT, imeBottom + SEARCH_IME_LIFT)
    } else {
        navInsetsBottom + NAV_BAR_LIFT
    }

    val searchProgress by animateFloatAsState(
        targetValue = if (isSearching) 1f else 0f,
        animationSpec = if (reduceAnimation) snap() else SearchMorphSpring,
        label = "glassNavBarSearchMorph",
    )

    val density = LocalDensity.current
    // Measure the actual rendered height of the standalone Search circle in both
    // expanded and inline states so the morphing search pill is an exact 1:1
    // pixel match with zero vertical shift or snap at settlement.
    var measuredBarHeightPx by remember { mutableIntStateOf(0) }
    var measuredInlineHeightPx by remember { mutableIntStateOf(0) }
    val barHeight = if (measuredBarHeightPx > 0) {
        with(density) { measuredBarHeightPx.toDp() }
    } else {
        SEARCH_PILL_HEIGHT
    }
    val inlineBarHeight = if (measuredInlineHeightPx > 0) {
        with(density) { measuredInlineHeightPx.toDp() }
    } else {
        48.dp
    }

    // Capture synchronously on the frame we enter search whether the bar was
    // collapsed inline (48dp circles). If so:
    // - Entering search expands the bar so the inline mini player morphs up into
    //   the normal mini player while the search pill stays compact (48dp).
    // - Leaving search returns straight back to the compact inline state so the
    //   mini player compacts back down between the active tab icon and Search.
    var prevIsSearching by remember { mutableStateOf(isSearching) }
    var searchCompactHeight by remember { mutableStateOf(false) }
    if (isSearching != prevIsSearching) {
        if (isSearching) {
            searchCompactHeight = scrollConnection.isInline
        }
        prevIsSearching = isSearching
    }
    LaunchedEffect(isSearching) {
        if (isSearching) {
            if (scrollConnection.isInline) scrollConnection.expand()
        } else if (searchCompactHeight) {
            scrollConnection.inline()
        }
    }
    LaunchedEffect(searchProgress, isSearching) {
        if (!isSearching && searchProgress <= 0.001f && searchCompactHeight) {
            // Wait for FloatingTabBar's AnimatedContent (ExpandedBar -> InlineBar,
            // ~300ms) to finish unmounting ExpandedBar before flipping
            // searchCompactHeight back to false; otherwise ExpandedTabs mounts
            // for 1-2 frames during fadeOut and triggers a sharedElement snap.
            kotlinx.coroutines.delay(180)
            searchCompactHeight = false
        }
    }

    val activeSearchHeight = if (searchCompactHeight) inlineBarHeight else barHeight
    val compactBottomLift = if (searchCompactHeight && !isImeVisible) INLINE_LIFT else 0.dp
    // When entering search from the compact inline bar, hide ExpandedTabs and
    // ExpandedStandaloneTab completely so their sharedElement transitions never
    // flash the expanded 4-tab bar behind the compact search pill.
    val hideTabsRowInExpanded = searchCompactHeight
    val expandedTabsRowReservedHeight = if (searchCompactHeight) inlineBarHeight + compactBottomLift else null

    val searchTab = tabs.getOrNull(standaloneIndex)
    var lastNonSearchTabIndex by remember {
        mutableIntStateOf(if (selectedIndex != standaloneIndex) selectedIndex else 0)
    }
    if (selectedIndex != standaloneIndex && selectedIndex in tabs.indices) {
        lastNonSearchTabIndex = selectedIndex
    }
    val lastTab = tabs.getOrNull(lastNonSearchTabIndex) ?: tabs.firstOrNull()

    BoxWithConstraints(
        modifier = modifier
            .padding(horizontal = NAV_BAR_GUTTER)
            .padding(bottom = bottomPadding)
            .fillMaxWidth(),
    ) {
        val fullWidth = maxWidth

        // Always keep FloatingTabBar mounted so GlassNowPlaying (expandedAccessory)
        // stays completely stationary in place while only the 4-tab pill slides left.
        FloatingTabBar(
            selectedTabKey = selectedIndex,
            scrollConnection = scrollConnection,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(),
            tabBarContentModifier = glassSurface,
            inlineAccessory = song?.let { current ->
                { accessoryModifier, _ ->
                    GlassNowPlaying(
                        song = current,
                        isInline = true,
                        isPlaying = isPlaying,
                        isLoading = isLoading,
                        animationsActive = animationsActive,
                        contentColor = contentColor,
                        onPlayPause = onPlayPause,
                        onNext = onNext,
                        onPrevious = onPrevious,
                        onExpand = onExpand,
                        controlsLocked = controlsLocked,
                        onBlockedControl = onBlockedControl,
                        dock = dock,
                        pull = pull,
                        modifier = accessoryModifier.then(glassSurface()),
                        autoMixArtwork = autoMixArtwork,
                    )
                }
            },
            expandedAccessory = song?.let { current ->
                { accessoryModifier, _ ->
                    GlassNowPlaying(
                        song = current,
                        isInline = false,
                        isPlaying = isPlaying,
                        isLoading = isLoading,
                        animationsActive = animationsActive,
                        contentColor = contentColor,
                        onPlayPause = onPlayPause,
                        onNext = onNext,
                        onPrevious = onPrevious,
                        onExpand = onExpand,
                        controlsLocked = controlsLocked,
                        onBlockedControl = onBlockedControl,
                        dock = dock,
                        pull = pull,
                        modifier = accessoryModifier.fillMaxWidth().then(glassSurface()),
                        autoMixArtwork = autoMixArtwork,
                    )
                }
            },
            colors = FloatingTabBarDefaults.colors(
                backgroundColor = Color.Transparent,
                accessoryBackgroundColor = Color.Transparent,
                indicatorColor = glassIndicatorColor(),
            ),
            elevations = FloatingTabBarDefaults.elevations(
                inlineElevation = 0.dp,
                expandedElevation = 0.dp,
            ),
            sizes = FloatingTabBarDefaults.sizes(
                tabBarContentPadding = PaddingValues(PILL_INSET),
                tabExpandedContentPadding = PaddingValues(
                    vertical = if (iconsOnly) TAB_VERTICAL_PADDING_ICONS_ONLY else TAB_VERTICAL_PADDING,
                ),
                tabSpacing = TAB_ITEM_SPACING,
                componentSpacing = SPLIT_BAR_SPACING,
                inlineComponentSpacing = INLINE_SPACING,
                inlineBarPadding = PaddingValues(
                    start = INLINE_GUTTER - NAV_BAR_GUTTER,
                    end = INLINE_GUTTER - NAV_BAR_GUTTER,
                    bottom = INLINE_LIFT,
                ),
            ),
            contentKey = remember(selectedIndex, tabs, contentColor, labelMode) {
                listOf(selectedIndex, tabs, contentColor, labelMode)
            },
            mergeStandaloneWhenExpanded = false,
            tabsMorphProgress = searchProgress,
            hideTabsRowInExpanded = hideTabsRowInExpanded,
            expandedTabsRowReservedHeight = expandedTabsRowReservedHeight,
        ) {
            tabs.forEachIndexed { index, tab ->
                val isSelected = index == selectedIndex
                val tint = if (isSelected) selectedColor else unselectedColor
                val onClick = {
                    if (isSelected) {
                        onActiveTabTap()
                    } else {
                        haptics.play(Haptic.Select)
                    }
                    currentOnTabSelected(index)
                }
                val icon = @Composable {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = tint,
                        modifier = Modifier.size(TAB_ICON_SIZE),
                    )
                }
                val showLabel = labelMode == AppSettings.NavBarLabelMode.ALWAYS ||
                    (labelMode == AppSettings.NavBarLabelMode.SELECTED_ONLY && isSelected)
                val title = @Composable {
                    if (showLabel) {
                        Text(
                            text = tab.label,
                            style = tabLabelStyle(),
                            color = tint,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = TAB_ICON_LABEL_GAP),
                        )
                    }
                }
                if (index == standaloneIndex) {
                    standaloneTab(
                        key = index,
                        icon = {
                            val minExpandedPx = with(density) { 52.dp.roundToPx() }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onSizeChanged { size ->
                                        if (size.height >= minExpandedPx) {
                                            measuredBarHeightPx = size.height
                                        } else if (size.height > 0) {
                                            measuredInlineHeightPx = size.height
                                        }
                                    },
                            ) {
                                icon()
                            }
                        },
                        onClick = onClick,
                        title = title,
                    )
                } else {
                    tab(key = index, icon = icon, title = title, onClick = onClick)
                }
            }
        }

        // Expanded Search row:
        // - Left: ONE continuous Liquid Glass surface that physically shrinks from the
        //   4-tab pill width down to a single circle showing the last active tab
        //   (Home/Explore/Radio/Library), keeping an exact constant gap beside the
        //   expanding Search pill on every single frame. Tapping it exits Search.
        // - Right: Morphing Liquid Glass search pill expanding leftward up to the tab circle.
        if (searchProgress > 0.001f && searchTab != null) {
            val clamped = searchProgress.coerceIn(0f, 1f)
            val compactHorizontalInset = if (searchCompactHeight) INLINE_GUTTER - NAV_BAR_GUTTER else 0.dp
            val gap = if (searchCompactHeight) INLINE_SPACING else SPLIT_BAR_SPACING
            val leftCircleReserve = if (lastTab != null) activeSearchHeight + gap else 0.dp
            val morphMaxWidth = (fullWidth - compactHorizontalInset * 2 - leftCircleReserve)
                .coerceAtLeast(activeSearchHeight)

            if (lastTab != null) {
                val leftPillWidth = if (searchCompactHeight) {
                    activeSearchHeight
                } else {
                    val startWidth = morphMaxWidth
                    startWidth + (activeSearchHeight - startWidth) * clamped
                }
                val tabsRowAlpha = if (searchCompactHeight) 0f else (1f - clamped * 2.4f).coerceIn(0f, 1f)
                val singleIconAlpha = if (searchCompactHeight) 1f else ((clamped - 0.18f) / 0.82f).coerceIn(0f, 1f)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = compactHorizontalInset, bottom = compactBottomLift)
                        .width(leftPillWidth)
                        .height(activeSearchHeight)
                        .then(glassSurface())
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = isSearching,
                        ) {
                            haptics.play(Haptic.Select)
                            onDismissSearch()
                        },
                ) {
                    if (tabsRowAlpha > 0.01f) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(TAB_ITEM_SPACING),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = PILL_INSET)
                                .graphicsLayer { alpha = tabsRowAlpha },
                        ) {
                            tabs.forEachIndexed { index, tab ->
                                if (index == standaloneIndex) return@forEachIndexed
                                val isLast = index == lastNonSearchTabIndex
                                val tint = if (isLast) selectedColor else unselectedColor
                                val showLabel = labelMode == AppSettings.NavBarLabelMode.ALWAYS ||
                                    (labelMode == AppSettings.NavBarLabelMode.SELECTED_ONLY && isLast)
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(
                                        imageVector = tab.icon,
                                        contentDescription = null,
                                        tint = tint,
                                        modifier = Modifier.size(TAB_ICON_SIZE),
                                    )
                                    if (showLabel) {
                                        Text(
                                            text = tab.label,
                                            style = tabLabelStyle(),
                                            color = tint,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(top = TAB_ICON_LABEL_GAP),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (singleIconAlpha > 0.01f) {
                        Icon(
                            imageVector = lastTab.icon,
                            contentDescription = lastTab.label,
                            tint = contentColor,
                            modifier = Modifier
                                .size(TAB_ICON_SIZE)
                                .graphicsLayer { alpha = singleIconAlpha },
                        )
                    }
                }
            }

            MorphingSearchPill(
                progress = searchProgress,
                isSearching = isSearching,
                barHeight = activeSearchHeight,
                maxWidth = morphMaxWidth,
                searchIcon = searchTab.icon,
                searchLabel = searchTab.label,
                searchIconTint = contentColor,
                onCircleClick = { currentOnTabSelected(standaloneIndex) },
                query = searchQuery,
                onQueryChange = onSearchQueryChange,
                onSubmit = onSearchSubmit,
                placeholder = searchPlaceholder,
                focusRequester = searchFocusRequester,
                focusRequested = searchFocusRequested,
                onFocusHandled = onSearchFocusHandled,
                onDismissSearch = onDismissSearch,
                contentColor = contentColor,
                surfaceModifier = glassSurface(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = compactHorizontalInset, bottom = compactBottomLift),
            )
        }
    }
}

/**
 * The now playing controls docked into [GlassNavBar] as its accessory.
 *
 * Two densities of the same row rather than two components, so the shared
 * element carrying it between the bar's states has one thing to interpolate:
 * [isInline] drops the skip button and draws the play button smaller. The
 * artwork and the type are the same at both, as they are in Apple's accessory,
 * which only changes width between its two placements.
 *
 * The content is [MiniPlayer]'s — same artwork, same transport, same haptics —
 * and not Echo's, which reaches into a player connection this app doesn't have.
 * The press response is Echo's, and belongs to the glass rather than the row:
 * a surface you can push on is the whole point of the material.
 */
@Composable
private fun GlassNowPlaying(
    song: Song,
    isInline: Boolean,
    isPlaying: Boolean,
    isLoading: Boolean,
    animationsActive: Boolean,
    contentColor: Color,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onExpand: () -> Unit,
    controlsLocked: Boolean,
    onBlockedControl: () -> Unit,
    dock: PlayerDock?,
    pull: MiniPlayerPull?,
    modifier: Modifier = Modifier,
    autoMixArtwork: (@Composable (String?, Modifier) -> Unit)?,
) {
    val haptics = rememberHaptics()
    val pressSource = remember { MutableInteractionSource() }
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val nextMotion = rememberPlayerSkipMotion(active = animationsActive, reduceMotion = reduceAnimation)
    val playPauseMotion = rememberPlayerPlayPauseMotion(
        isPlaying = isPlaying,
        active = animationsActive && !isLoading,
        reduceMotion = reduceAnimation,
    )
    val isPressed by pressSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 1.04f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "accessoryPressScale",
    )

    val titleStyle = MaterialTheme.typography.titleMedium.copy(
        fontSize = ACCESSORY_TITLE_SIZE,
        fontWeight = ACCESSORY_TITLE_WEIGHT,
        letterSpacing = ACCESSORY_TITLE_TRACKING,
    )
    val artistStyle = MaterialTheme.typography.bodyMedium.copy(
        fontSize = ACCESSORY_ARTIST_SIZE,
        letterSpacing = ACCESSORY_ARTIST_TRACKING,
    )
    val glyphSlot = if (isInline) 32.dp else 40.dp
    val glyphSize = if (isInline) 24.dp else EXPANDED_GLYPH_SIZE

    Box(
        // Inline, the accessory is stretched to the row's height by the tab bar
        // (`fillMaxHeight` on a row measured at IntrinsicSize.Max), and this row
        // is shorter than that — the tab pill beside it, with a 28dp glyph in
        // 10dp of padding, is the tallest thing in the row and sets the height.
        // A Box defaults to TopStart, so the artwork and the transport sat a
        // couple of dp above the pill's centre line. Expanded the Box wraps its
        // content, so centring is a no-op there.
        contentAlignment = Alignment.Center,
        // The gestures and the tap belong to the whole glass surface, not the
        // row centred in it. Inline, that row is shorter than the pill it sits
        // in, and a pull started in the strip above or below it went nowhere —
        // on a bar only 48dp tall to begin with.
        modifier = Modifier
            // Outside the press scale, which it lifts along with everything else.
            .miniPlayerGestures(
                pull = pull,
                onNext = {
                    haptics.play(Haptic.SkipNext)
                    onNext()
                },
                onPrevious = {
                    haptics.play(Haptic.SkipPrevious)
                    onPrevious()
                },
                locked = controlsLocked,
                onBlocked = onBlockedControl,
            )
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .then(modifier)
            .clickable(
                interactionSource = pressSource,
                indication = null,
                onClick = onExpand,
            ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    // The artwork sits in the end of a capsule, which curves
                    // away from it; at 8dp its corner met the curve.
                    start = 16.dp,
                    end = if (isInline) 8.dp else 12.dp,
                    // Expanded, the 40dp play button and these come to the 48dp
                    // Apple's accessory is.
                    top = 4.dp,
                    bottom = 4.dp,
                ),
        ) {
            // A music video plays in the cover's place at its own 16:9, as in
            // the floating mini player; the full player takes it over when up.
            val showsPicture = song.isVideo && MusicOnlyPlayback.showsPicture(song.videoId)
            val artWidth by animateDpAsState(
                targetValue = if (showsPicture && !VideoThumbnails.square) ACCESSORY_ART_SIZE * (16f / 9f) else ACCESSORY_ART_SIZE,
                label = "glassMiniArtWidth",
            )
            Box(
                modifier = Modifier
                    .size(width = artWidth, height = ACCESSORY_ART_SIZE)
                    // Whichever of the two densities is on screen is the one
                    // the player flies to: only one is composed at rest.
                    .playerDockArt(dock, ACCESSORY_ART_CORNER)
                    .clip(RoundedCornerShape(ACCESSORY_ART_CORNER))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                MiniPlayerArtwork(song, autoMixArtwork)
                if (showsPicture) {
                    AndroidMusicVideo(
                        videoId = song.videoId,
                        fit = false,
                        onRenderedChanged = {},
                        modifier = Modifier.fillMaxSize(),
                        priority = 0,
                    )
                }
            }
            Spacer(Modifier.width(if (isInline) 8.dp else 9.dp))
            // Title and artist at both densities, as Apple Music has them, in its
            // small, openly spaced type (see [ACCESSORY_TITLE_SIZE]). The inline
            // row shares its width with the tab pill and the Search circle, so
            // a long line fades out at its end, as Apple's does.
            Column(Modifier.weight(1f)) {
                val secondary = contentColor.copy(alpha = 0.7f)
                ExplicitSongTitle(
                    song = song,
                    style = titleStyle,
                    color = contentColor,
                    badgeColor = secondary,
                    fadeOverflow = true,
                )
                FadingLine(
                    text = song.artist,
                    style = artistStyle,
                    color = secondary,
                )
            }
            val breathDepth by androidx.compose.animation.core.animateFloatAsState(
                targetValue = if (isLoading) 1f else 0f,
                animationSpec = androidx.compose.animation.core.tween(durationMillis = 250),
                label = "glassMiniBreathDepth",
            )
            val breath = if ((isLoading || breathDepth > 0f) && animationsActive) {
                androidx.compose.animation.core.rememberInfiniteTransition(label = "glassMiniBreath").animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                        animation = androidx.compose.animation.core.tween(
                            durationMillis = 650,
                            easing = androidx.compose.animation.core.FastOutSlowInEasing,
                        ),
                        repeatMode = androidx.compose.animation.core.RepeatMode.Reverse,
                    ),
                    label = "glassMiniBreathCycle",
                )
            } else {
                null
            }
            IconButton(
                onClick = {
                    haptics.play(if (isPlaying) Haptic.Pause else Haptic.Resume)
                    playPauseMotion.onTap()
                    onPlayPause()
                },
                enabled = !isLoading,
                modifier = Modifier.size(glyphSlot),
            ) {
                PlayerPlayPauseGlyph(
                    motion = playPauseMotion,
                    play = Icons.Rounded.PlayArrow,
                    pause = Icons.Rounded.Pause,
                    playPainter = rememberVectorPainter(Icons.Rounded.PlayArrow),
                    pausePainter = rememberVectorPainter(Icons.Rounded.Pause),
                    contentDescription = stringResource(if (isPlaying) R.string.pause else R.string.play),
                    tint = contentColor,
                    modifier = Modifier
                        .size(glyphSize)
                        .graphicsLayer {
                            val cycle = breath?.value
                            val breathScale = if (cycle == null) 1f else 1f - 0.1f * breathDepth * cycle
                            scaleX = breathScale
                            scaleY = breathScale
                            alpha = 1f - 0.5f * breathDepth * (cycle ?: 1f)
                        },
                )
            }
            // Dropped inline: the collapsed row is sharing its width with the
            // tab pill and the Search circle, and the title is what has to
            // survive that, not a second transport button.
            if (!isInline) {
                // Glyph centres 44dp apart, as Apple's are.
                Spacer(Modifier.width(4.dp))
                IconButton(
                    onClick = {
                        haptics.play(Haptic.SkipNext)
                        nextMotion.onTap()
                        onNext()
                    },
                    enabled = !controlsLocked,
                    modifier = Modifier.size(glyphSlot),
                ) {
                    MiniPlayerNextGlyph(
                        motion = nextMotion,
                        tint = contentColor.copy(alpha = if (controlsLocked) 0.3f else 1f),
                    )
                }
            }
        }
    }
}

/** The collapsed row's margin at either side of the screen, and its items' spacing. */
private val INLINE_GUTTER = 28.dp
private val INLINE_SPACING = 14.dp

/**
 * Half the difference between the expanded tab row, 62dp, and the collapsed
 * one, 48 — a 28dp glyph in 10dp of padding — so the one folds onto the
 * other's centre line.
 */
private val INLINE_LIFT = 7.dp

/**
 * The accessory's type, measured off Apple's, collapsed and expanded alike:
 * 13pt over 12pt, set looser than the scale's 16 and 14 as SF Pro Text spaces
 * these sizes — the title less so than measured, tuned by eye on device: in
 * Semibold +0.4 read loose and the cut's own spacing tight.
 */
private val ACCESSORY_TITLE_SIZE = 13.sp

/**
 * W700, which in this app's family draws the Semibold cut (see SFProDisplay):
 * Apple's accessory sets its title in Semibold, and the scale's W600 — the
 * Medium cut — read thin at 13sp.
 */
private val ACCESSORY_TITLE_WEIGHT = FontWeight.W700
private val ACCESSORY_TITLE_TRACKING = 0.15.sp
private val ACCESSORY_ARTIST_SIZE = 12.sp
private val ACCESSORY_ARTIST_TRACKING = 0.35.sp

/** The accessory's artwork, about Apple's 30pt at both densities, and its corner. */
private val ACCESSORY_ART_SIZE = 30.4.dp
private val ACCESSORY_ART_CORNER = 5.7.dp

/** The expanded play glyph: its triangle about Apple's 15pt tall. */
private val EXPANDED_GLYPH_SIZE = 29.dp
