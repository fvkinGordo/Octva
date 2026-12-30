package com.music.bitchord.ui.replay

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.music.bitchord.R
import com.music.bitchord.data.model.ROW_ART_PX
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.data.stats.ArtistFacts
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.data.stats.RankedEntry
import com.music.bitchord.data.stats.RankedSong
import com.music.bitchord.data.stats.ReplayPeriod
import com.music.bitchord.data.stats.ReplaySummary
import com.music.bitchord.ui.components.PAGE_GUTTER
import com.music.bitchord.ui.player.rememberArtworkColors
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Editorial Apple Music Replay '26 screen:
 * - Dynamic top gradient tinted from the #1 artist's artwork fading into pure black
 * - Year / Month pill filter strip
 * - Tap-to-switch listening time (hours <-> minutes) + 3 stat cards
 * - Replay playlist card (Shuffle / Play / Save as playlist)
 * - Top Artists (#1 spotlight + horizontal carousel)
 * - Top Albums (large square carousel with overlaid rank numbers)
 * - Top Songs (ranked 1..10 list + expandable "Show more")
 * - Top Genres (accent gradient horizontal progress bars + "Show more")
 */
@Composable
fun ReplayScreen(
    state: ReplayState,
    holder: String,
    onPeriodChange: (ReplayPeriod) -> Unit,
    onOpenStory: (ReplayStoryPage) -> Unit,
    onPlaySong: (Song) -> Unit,
    onPlaySongs: (List<Song>, Boolean) -> Unit = { songs, _ -> songs.firstOrNull()?.let(onPlaySong) },
    onSavePlaylist: (String, List<Song>) -> Unit = { _, _ -> },
    onOpenArtist: (String?, String) -> Unit,
    onOpenAlbum: (String?, String, String?, String?) -> Unit,
    onShare: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    landingPage: ReplayStoryPage = ReplayStoryPage.INTRO,
) {
    val currentYear = remember { LocalDate.now().year }

    // Available recorded months (newest first) and distinct years.
    var availableMonths by remember { mutableStateOf<List<YearMonth>>(emptyList()) }
    LaunchedEffect(Unit) {
        availableMonths = ListeningStats.availableMonths()
    }
    val availableYears = remember(availableMonths, currentYear) {
        (availableMonths.map { it.year } + currentYear).distinct().sortedDescending()
    }

    // Selected scope: null year = All Time; non-null year + null month = full Year; non-null month = specific month.
    var selectedYear by rememberSaveable { mutableStateOf<Int?>(currentYear) }
    var selectedMonthValue by rememberSaveable { mutableStateOf<Int?>(null) }
    var showMinutes by rememberSaveable { mutableStateOf(false) }
    var showAllSongs by rememberSaveable { mutableStateOf(false) }
    var showAllGenres by rememberSaveable { mutableStateOf(false) }
    var playlistSaved by remember(selectedYear, selectedMonthValue) { mutableStateOf(false) }

    // Compute the summary for the selected year/month/all-time without blanking between switches.
    var scopedSummary by remember { mutableStateOf<ReplaySummary?>(state.summary) }
    var scopedLoading by remember { mutableStateOf(state.summary == null) }

    LaunchedEffect(selectedYear, selectedMonthValue, state.summary) {
        scopedLoading = scopedSummary == null
        val loaded = when {
            selectedYear == null -> ListeningStats.summary(ReplayPeriod.ALL_TIME)
            selectedMonthValue != null -> ListeningStats.summaryForMonth(YearMonth.of(selectedYear!!, selectedMonthValue!!))
            else -> ListeningStats.summaryForYear(selectedYear!!)
        }
        // If current year has no listens yet on first open, fall back cleanly to All Time.
        if (loaded.isEmpty && selectedYear == currentYear && selectedMonthValue == null &&
            state.summary != null && !state.summary.isEmpty
        ) {
            selectedYear = null
            scopedSummary = state.summary
        } else {
            scopedSummary = loaded
        }
        scopedLoading = false
    }

    val summary = scopedSummary ?: state.summary

    // Enrich top artists' portraits in the background as soon as charts load.
    LaunchedEffect(summary?.artists) {
        summary?.artists?.take(12)?.forEach { artist ->
            if (artist.artworkUrl == null) {
                ArtistFacts.noticed(artist.title)
            }
        }
    }

    // Dynamic color extracted from the #1 artist's portrait (fallback to #1 song artwork).
    val topArtistArtwork = summary?.artists?.firstOrNull()?.artworkUrl
        ?: summary?.songs?.firstOrNull()?.song?.thumbnailUrl
    val palette = rememberArtworkColors(topArtistArtwork)
    val rawHero = remember(palette) { pickHeroColor(palette.colors) }
    val heroColor by animateColorAsState(rawHero, tween(550), label = "replayHero")
    val accentColor by animateColorAsState(brightenForDark(rawHero), tween(550), label = "replayAccent")

    val monthsForSelectedYear = remember(availableMonths, selectedYear) {
        val yr = selectedYear ?: return@remember emptyList()
        availableMonths.filter { it.year == yr }.sortedDescending()
    }

    val periodDisplayTitle = remember(selectedYear, selectedMonthValue) {
        when {
            selectedYear == null -> "All Time"
            selectedMonthValue != null -> {
                val ym = YearMonth.of(selectedYear!!, selectedMonthValue!!)
                val m = ym.month.getDisplayName(TextStyle.FULL, Locale.getDefault())
                    .replaceFirstChar { it.titlecase(Locale.getDefault()) }
                "$m ${ym.year}"
            }
            else -> selectedYear.toString()
        }
    }

    val numFormat = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // Full-bleed top wash tinted by the #1 artist's artwork, melting smoothly into pure black.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(420.dp)
                .background(
                    Brush.verticalGradient(
                        0.0f to heroColor.copy(alpha = 0.88f),
                        0.45f to heroColor.copy(alpha = 0.42f),
                        0.82f to heroColor.copy(alpha = 0.10f),
                        1.0f to Color.Black,
                    ),
                ),
        )

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = contentPadding.calculateTopPadding() + 8.dp,
                bottom = contentPadding.calculateBottomPadding() + 32.dp,
            ),
        ) {
            // ── 1. Hero Header ───────────────────────────────────────────────────
            item(key = "hero") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = PAGE_GUTTER),
                ) {
                    Text(
                        text = stringResource(R.string.replay),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White.copy(alpha = 0.94f),
                    )
                    val yearBigText = when {
                        selectedYear == null -> stringResource(R.string.all_time)
                        else -> "’%02d".format(Locale.ROOT, selectedYear!! % 100)
                    }
                    Text(
                        text = yearBigText,
                        fontSize = if (selectedYear != null) 80.sp else 52.sp,
                        lineHeight = if (selectedYear != null) 82.sp else 56.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = (-2.5).sp,
                        color = Color.White,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (selectedYear != null) {
                            stringResource(R.string.replay_hero_subtitle_year, selectedYear!!)
                        } else {
                            stringResource(R.string.replay_hero_subtitle_all_time)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.78f),
                    )
                    Spacer(Modifier.height(16.dp))
                    // White pill CTA: Play your recap
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White)
                            .clickable(enabled = summary != null && !summary.isEmpty) {
                                onOpenStory(ReplayStoryPage.INTRO)
                            }
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = Color.Black,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.replay_play_recap),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.Black,
                        )
                    }
                }
            }

            // ── 2. Period Filter Strip (Year dropdown + Year pill + Months) ─────
            item(key = "period_strip") {
                Spacer(Modifier.height(20.dp))
                PeriodFilterStrip(
                    selectedYear = selectedYear,
                    selectedMonth = selectedMonthValue,
                    availableYears = availableYears,
                    monthsForYear = monthsForSelectedYear,
                    onSelectYear = { yr ->
                        selectedYear = yr
                        selectedMonthValue = null
                        showAllSongs = false
                        showAllGenres = false
                        onPeriodChange(if (yr == null) ReplayPeriod.ALL_TIME else ReplayPeriod.THIS_YEAR)
                    },
                    onSelectMonth = { monthVal ->
                        selectedMonthValue = monthVal
                        showAllSongs = false
                        showAllGenres = false
                        onPeriodChange(if (monthVal == null) ReplayPeriod.THIS_YEAR else ReplayPeriod.THIS_MONTH)
                    },
                )
            }

            // Loading / Empty states
            if (scopedLoading && summary == null) {
                item(key = "loading") {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 80.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
                    }
                }
                return@LazyColumn
            }

            if (summary == null || summary.isEmpty) {
                item(key = "empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = PAGE_GUTTER, vertical = 64.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource(R.string.replay),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.replay_empty_description),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.68f),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                return@LazyColumn
            }

            // ── 3. Listening Time + 3 Metric Cards ──────────────────────────────
            item(key = "listening_time") {
                Spacer(Modifier.height(26.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = PAGE_GUTTER),
                ) {
                    Text(
                        text = stringResource(R.string.replay_listening_time),
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White.copy(alpha = 0.65f),
                    )
                    Spacer(Modifier.height(2.dp))
                    val hoursFormatted = numFormat.format(summary.hours)
                    val minutesFormatted = numFormat.format(summary.minutes)
                    val primaryMetric = if (showMinutes) {
                        stringResource(R.string.replay_minutes_label, minutesFormatted)
                    } else {
                        stringResource(R.string.replay_hours_label, hoursFormatted)
                    }
                    val secondaryMetric = if (showMinutes) {
                        stringResource(R.string.replay_hours_label, hoursFormatted)
                    } else {
                        stringResource(R.string.replay_minutes_label, minutesFormatted)
                    }
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showMinutes = !showMinutes }
                            .padding(vertical = 2.dp),
                    ) {
                        Text(
                            text = primaryMetric,
                            fontSize = 44.sp,
                            lineHeight = 48.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = (-1.2).sp,
                            color = Color.White,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.replay_tap_to_switch, secondaryMetric),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.56f),
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        StatMiniCard(
                            value = numFormat.format(summary.distinctArtists),
                            label = stringResource(R.string.replay_stat_artists),
                            modifier = Modifier.weight(1f),
                        )
                        StatMiniCard(
                            value = numFormat.format(summary.distinctSongs),
                            label = stringResource(R.string.replay_stat_songs),
                            modifier = Modifier.weight(1f),
                        )
                        StatMiniCard(
                            value = numFormat.format(summary.distinctAlbums),
                            label = stringResource(R.string.replay_stat_albums),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // ── 4. Replay Playlist Card (Shuffle / Play / Save as Playlist) ─────
            if (summary.songs.isNotEmpty()) {
                item(key = "replay_playlist_card") {
                    val topSongs = remember(summary.songs) { summary.songs.take(100).map { it.song } }
                    val playlistTitle = if (selectedYear != null) {
                        "Replay $periodDisplayTitle"
                    } else {
                        "Replay ${stringResource(R.string.all_time)}"
                    }
                    Spacer(Modifier.height(16.dp))
                    ReplayPlaylistCard(
                        title = playlistTitle,
                        yearBadge = selectedYear?.toString() ?: "∞",
                        songCount = topSongs.size,
                        accentColor = accentColor,
                        heroColor = heroColor,
                        saved = playlistSaved,
                        onShuffle = { onPlaySongs(topSongs, true) },
                        onPlay = { onPlaySongs(topSongs, false) },
                        onSavePlaylist = {
                            if (!playlistSaved) {
                                playlistSaved = true
                                onSavePlaylist(playlistTitle, topSongs)
                            }
                        },
                        modifier = Modifier.padding(horizontal = PAGE_GUTTER),
                    )
                }
            }

            // ── 5. Top Artists (#1 Spotlight + Horizontal Carousel) ─────────────
            if (summary.artists.isNotEmpty()) {
                item(key = "top_artists") {
                    Spacer(Modifier.height(30.dp))
                    SectionHeading(stringResource(R.string.top_artists))
                    Spacer(Modifier.height(14.dp))
                    val first = summary.artists.first()
                    TopArtistSpotlight(
                        artist = first,
                        accentColor = accentColor,
                        numFormat = numFormat,
                        onClick = { onOpenArtist(first.browseId, first.title) },
                        modifier = Modifier.padding(horizontal = PAGE_GUTTER),
                    )
                    if (summary.artists.size > 1) {
                        Spacer(Modifier.height(18.dp))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            itemsIndexed(
                                items = summary.artists.drop(1).take(14),
                                key = { idx, a -> "artist:${idx + 2}:${a.title}" },
                            ) { idx, artist ->
                                TopArtistCarouselItem(
                                    rank = idx + 2,
                                    artist = artist,
                                    onClick = { onOpenArtist(artist.browseId, artist.title) },
                                )
                            }
                        }
                    }
                }
            }

            // ── 6. Top Albums (Large Square Carousel with Rank Overlay) ─────────
            if (summary.albums.isNotEmpty()) {
                item(key = "top_albums") {
                    Spacer(Modifier.height(30.dp))
                    SectionHeading(stringResource(R.string.top_albums))
                    Spacer(Modifier.height(14.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        itemsIndexed(
                            items = summary.albums.take(15),
                            key = { idx, al -> "album:${idx + 1}:${al.title}" },
                        ) { idx, album ->
                            TopAlbumCarouselItem(
                                rank = idx + 1,
                                album = album,
                                numFormat = numFormat,
                                onClick = {
                                    onOpenAlbum(album.browseId, album.title, album.subtitle, album.artworkUrl)
                                },
                            )
                        }
                    }
                }
            }

            // ── 7. Top Songs (Ranked 1..10 + Show More) ─────────────────────────
            if (summary.songs.isNotEmpty()) {
                item(key = "top_songs_header") {
                    Spacer(Modifier.height(30.dp))
                    SectionHeading(stringResource(R.string.top_songs))
                    Spacer(Modifier.height(10.dp))
                }
                val visibleSongs = if (showAllSongs) summary.songs.take(50) else summary.songs.take(10)
                itemsIndexed(
                    items = visibleSongs,
                    key = { idx, s -> "song:${idx + 1}:${s.song.videoId}" },
                ) { idx, ranked ->
                    TopSongRankedRow(
                        rank = idx + 1,
                        ranked = ranked,
                        numFormat = numFormat,
                        onClick = { onPlaySong(ranked.song) },
                    )
                }
                if (summary.songs.size > 10) {
                    item(key = "top_songs_toggle") {
                        Text(
                            text = stringResource(if (showAllSongs) R.string.replay_show_less else R.string.replay_show_more),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = accentColor,
                            modifier = Modifier
                                .padding(horizontal = PAGE_GUTTER, vertical = 10.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showAllSongs = !showAllSongs }
                                .padding(vertical = 4.dp, horizontal = 2.dp),
                        )
                    }
                }
            }

            // ── 8. Top Genres (Horizontal Progress Bars + Show More) ────────────
            if (summary.genres.isNotEmpty()) {
                item(key = "top_genres") {
                    Spacer(Modifier.height(28.dp))
                    SectionHeading(stringResource(R.string.top_genres))
                    Spacer(Modifier.height(14.dp))
                    val totalGenreMs = summary.genres.sumOf { it.ms }.coerceAtLeast(1L)
                    val topGenreMs = summary.genres.first().ms.coerceAtLeast(1L)
                    val visibleGenres = if (showAllGenres) summary.genres.take(15) else summary.genres.take(5)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = PAGE_GUTTER),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        visibleGenres.forEach { genre ->
                            val pct = ((genre.ms.toDouble() / totalGenreMs) * 100.0).roundToInt().coerceIn(1, 100)
                            val barFraction = (genre.ms.toFloat() / topGenreMs.toFloat()).coerceIn(0.06f, 1f)
                            GenreBarRow(
                                name = genre.title,
                                percent = pct,
                                barFraction = barFraction,
                                heroColor = heroColor,
                                accentColor = accentColor,
                            )
                        }
                        if (summary.genres.size > 5) {
                            Text(
                                text = stringResource(if (showAllGenres) R.string.replay_show_less else R.string.replay_show_more),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = accentColor,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { showAllGenres = !showAllGenres }
                                    .padding(vertical = 4.dp, horizontal = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PeriodFilterStrip(
    selectedYear: Int?,
    selectedMonth: Int?,
    availableYears: List<Int>,
    monthsForYear: List<YearMonth>,
    onSelectYear: (Int?) -> Unit,
    onSelectMonth: (Int?) -> Unit,
) {
    var yearMenuExpanded by remember { mutableStateOf(false) }

    LazyRow(
        contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Year dropdown pill
        item(key = "year_picker") {
            Box {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .border(0.75.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                        .clickable { yearMenuExpanded = true }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = selectedYear?.toString() ?: stringResource(R.string.all_time),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(16.dp),
                    )
                }
                DropdownMenu(
                    expanded = yearMenuExpanded,
                    onDismissRequest = { yearMenuExpanded = false },
                ) {
                    availableYears.forEach { yr ->
                        DropdownMenuItem(
                            text = { Text(yr.toString()) },
                            onClick = {
                                yearMenuExpanded = false
                                onSelectYear(yr)
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.all_time)) },
                        onClick = {
                            yearMenuExpanded = false
                            onSelectYear(null)
                        },
                    )
                }
            }
        }

        // "Year" pill (only when a specific year is selected)
        if (selectedYear != null) {
            item(key = "pill_year") {
                val active = selectedMonth == null
                FilterPill(
                    label = stringResource(R.string.replay_period_year),
                    active = active,
                    onClick = { onSelectMonth(null) },
                )
            }
            items(monthsForYear, key = { "month:${it}" }) { ym ->
                val active = selectedMonth == ym.monthValue
                val shortName = ym.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())
                    .trimEnd('.')
                    .lowercase(Locale.getDefault())
                FilterPill(
                    label = shortName,
                    active = active,
                    onClick = { onSelectMonth(ym.monthValue) },
                )
            }
        }
    }
}

@Composable
private fun FilterPill(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (active) Color.White else Color.White.copy(alpha = 0.10f))
            .border(
                width = 0.75.dp,
                color = if (active) Color.White else Color.White.copy(alpha = 0.18f),
                shape = CircleShape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = if (active) Color.Black else Color.White.copy(alpha = 0.88f),
        )
    }
}

@Composable
private fun StatMiniCard(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .border(0.5.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.60f),
            maxLines = 1,
        )
    }
}

@Composable
private fun ReplayPlaylistCard(
    title: String,
    yearBadge: String,
    songCount: Int,
    accentColor: Color,
    heroColor: Color,
    saved: Boolean,
    onShuffle: () -> Unit,
    onPlay: () -> Unit,
    onSavePlaylist: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .border(0.5.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Stylized Replay gradient cover
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(accentColor, heroColor, Color(0xFF1A1014)),
                        ),
                    )
                    .padding(6.dp),
            ) {
                Text(
                    text = "Replay",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White.copy(alpha = 0.90f),
                    modifier = Modifier.align(Alignment.TopStart),
                )
                Text(
                    text = yearBadge,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Black,
                    color = Color.White,
                    modifier = Modifier.align(Alignment.BottomStart),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.replay_playlist_subtitle, songCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.62f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Shuffle button
            Box(
                modifier = Modifier
                    .width(56.dp)
                    .height(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.12f))
                    .clickable(onClick = onShuffle),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shuffle,
                    contentDescription = stringResource(R.string.shuffle),
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }

            // Prominent white Play button
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White)
                    .clickable(onClick = onPlay),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.Black,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.play),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.Black,
                )
            }

            // Save as playlist (+) button
            Box(
                modifier = Modifier
                    .width(56.dp)
                    .height(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (saved) accentColor.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.12f))
                    .clickable(onClick = onSavePlaylist),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (saved) Icons.Rounded.Check else Icons.Rounded.Add,
                    contentDescription = stringResource(R.string.new_playlist),
                    tint = if (saved) accentColor else Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun SectionHeading(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        modifier = Modifier.padding(horizontal = PAGE_GUTTER),
    )
}

@Composable
private fun TopArtistSpotlight(
    artist: RankedEntry,
    accentColor: Color,
    numFormat: NumberFormat,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(modifier = Modifier.size(96.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                if (artist.artworkUrl != null) {
                    AsyncImage(
                        model = artist.artworkUrl.artworkAt(ROW_ART_PX * 2),
                        contentDescription = artist.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Person,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.55f),
                        modifier = Modifier.size(40.dp),
                    )
                }
            }
            // Bold white "1" badge at bottom-start
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "1",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Black,
                    color = Color.Black,
                )
            }
        }

        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.replay_your_top_artist),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = accentColor,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = artist.title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            val durationText = formatShortDuration(artist.ms)
            val playsText = stringResource(R.string.replay_plays_short, numFormat.format(artist.plays))
            Text(
                text = "$durationText · $playsText",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.62f),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun TopArtistCarouselItem(
    rank: Int,
    artist: RankedEntry,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(92.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.Start,
    ) {
        Box(modifier = Modifier.size(92.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                if (artist.artworkUrl != null) {
                    AsyncImage(
                        model = artist.artworkUrl.artworkAt(ROW_ART_PX * 2),
                        contentDescription = artist.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Person,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.55f),
                        modifier = Modifier.size(34.dp),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.72f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = rank.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = artist.title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = formatShortDuration(artist.ms),
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.56f),
            maxLines = 1,
        )
    }
}

@Composable
private fun TopAlbumCarouselItem(
    rank: Int,
    album: RankedEntry,
    numFormat: NumberFormat,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(152.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.09f)),
            contentAlignment = Alignment.Center,
        ) {
            if (album.artworkUrl != null) {
                AsyncImage(
                    model = album.artworkUrl.artworkAt(ROW_ART_PX * 3),
                    contentDescription = album.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Album,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.50f),
                    modifier = Modifier.size(44.dp),
                )
            }
            // Subtle bottom gradient scrim so overlaid rank number is always legible
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)),
                        ),
                    ),
            )
            Text(
                text = rank.toString(),
                fontSize = 30.sp,
                fontWeight = FontWeight.Black,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = album.title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val plays = stringResource(R.string.replay_plays_short, numFormat.format(album.plays))
        val sub = listOfNotNull(album.subtitle?.takeIf { it.isNotBlank() }, plays).joinToString(" · ")
        Text(
            text = sub,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.58f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TopSongRankedRow(
    rank: Int,
    ranked: RankedSong,
    numFormat: NumberFormat,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = PAGE_GUTTER, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = rank.toString(),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = Color.White.copy(alpha = 0.55f),
            textAlign = TextAlign.Center,
            modifier = Modifier.width(24.dp),
        )
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center,
        ) {
            if (ranked.song.thumbnailUrl != null) {
                AsyncImage(
                    model = ranked.song.thumbnailUrl.artworkAt(ROW_ART_PX),
                    contentDescription = ranked.song.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.55f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = ranked.song.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (ranked.song.artist.isNotBlank()) {
                Text(
                    text = ranked.song.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.60f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = stringResource(R.string.replay_plays_short, numFormat.format(ranked.plays)),
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.56f),
            maxLines = 1,
        )
    }
}

@Composable
private fun GenreBarRow(
    name: String,
    percent: Int,
    barFraction: Float,
    heroColor: Color,
    accentColor: Color,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "$percent%",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.62f),
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.10f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(barFraction)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(
                        Brush.horizontalGradient(
                            listOf(accentColor, heroColor),
                        ),
                    ),
            )
        }
    }
}

@Composable
private fun formatShortDuration(ms: Long): String {
    val hours = (ms / 3_600_000L).toInt()
    if (hours >= 1) return stringResource(R.string.replay_hours_short, hours)
    val mins = (ms / 60_000L).toInt().coerceAtLeast(1)
    return stringResource(R.string.replay_minutes_short, mins)
}

/** Picks the richest non-muddy color from the #1 artist's palette for the top hero wash. */
private fun pickHeroColor(colors: List<Color>): Color {
    val fallback = Color(0xFFC84B14)
    if (colors.isEmpty()) return fallback
    val best = colors.maxByOrNull { c ->
        val mx = max(c.red, max(c.green, c.blue))
        val mn = minOf(c.red, minOf(c.green, c.blue))
        val sat = if (mx == 0f) 0f else (mx - mn) / mx
        val lum = c.luminance()
        // Favor saturated mid-tones that look rich over OLED black.
        sat * 2.0f + (1f - kotlin.math.abs(lum - 0.32f))
    } ?: return fallback
    // Keep it luminous enough so the top wash never collapses into plain gray/black.
    return if (best.luminance() < 0.08f) lerp(best, fallback, 0.45f) else best
}

/** Lifts [base] so accent labels and genre bars always pop on dark surfaces. */
private fun brightenForDark(base: Color): Color {
    val lum = base.luminance()
    return when {
        lum < 0.25f -> lerp(base, Color.White, 0.42f)
        lum < 0.45f -> lerp(base, Color.White, 0.22f)
        else -> base
    }
}

/**
 * Legacy card row kept internal so [com.music.bitchord.ui.screens.LibraryReplayEntry]
 * stays compilable while Library displays [com.music.bitchord.ui.components.LibraryPinnedMosaic].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ReplayCardRow(
    cards: List<ReplayHeroCard>,
    holder: String,
    memberSince: String?,
    onCardClick: (ReplayStoryPage) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = PAGE_GUTTER + 4.dp),
) {
    val rowState = rememberLazyListState()
    LazyRow(
        modifier = modifier,
        state = rowState,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        flingBehavior = rememberSnapFlingBehavior(lazyListState = rowState),
    ) {
        items(cards, key = { it.label }) { card ->
            ReplayCreditCard(
                label = card.label,
                value = card.value,
                detail = card.detail,
                artworkUrl = card.artworkUrl,
                holder = holder,
                memberSince = memberSince,
                onClick = { onCardClick(card.page) },
                modifier = Modifier.width(300.dp),
            )
        }
    }
}
