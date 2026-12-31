package com.music.bitchord.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.sources.SourceHealth
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.sources.paid.PaidAccountMeta
import com.music.bitchord.data.sources.paid.PaidAccountStore
import com.music.bitchord.data.sources.paid.deezer.DeezerAuth
import com.music.bitchord.data.sources.paid.qobuz.QobuzAuth
import com.music.bitchord.data.sources.paid.tidal.TidalAuth
import com.music.bitchord.data.sources.paid.tidal.TidalDeviceLogin
import com.music.bitchord.data.sources.paid.tidal.TidalDevicePoll
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Animated host for paid streaming login & management modals (Tidal, Qobuz, Deezer).
 * Uses a smooth iOS-style scrim fade + frosted card spring scale on both enter and exit,
 * plus `animateContentSize` inside the card so state transitions (e.g. device code arrival)
 * never snap abruptly.
 */
@Composable
fun PaidServiceModalHost(
    loginKind: SourceKind?,
    manageKind: SourceKind?,
    hazeState: HazeState,
    onOpenWebLogin: (SourceKind) -> Unit,
    onDismissLogin: () -> Unit,
    onDismissManage: () -> Unit,
) {
    var lastLoginKind by remember { mutableStateOf<SourceKind?>(null) }
    if (loginKind != null) lastLoginKind = loginKind

    AnimatedPaidAlertFrame(
        visible = loginKind != null,
        hazeState = hazeState,
        onDismiss = onDismissLogin,
    ) {
        when (val kind = lastLoginKind) {
            SourceKind.TIDAL -> TidalLoginAlertContent(
                onSignedIn = onDismissLogin,
                onDismiss = onDismissLogin,
            )
            SourceKind.QOBUZ, SourceKind.DEEZER -> TokenOrWebLoginAlertContent(
                kind = kind,
                onOpenWebLogin = { onOpenWebLogin(kind) },
                onSignedIn = onDismissLogin,
                onDismiss = onDismissLogin,
            )
            else -> Unit
        }
    }

    var lastManageKind by remember { mutableStateOf<SourceKind?>(null) }
    if (manageKind != null) lastManageKind = manageKind

    AnimatedPaidAlertFrame(
        visible = manageKind != null,
        hazeState = hazeState,
        onDismiss = onDismissManage,
    ) {
        lastManageKind?.let { kind ->
            PaidAccountManageAlertContent(
                kind = kind,
                onDismiss = onDismissManage,
            )
        }
    }
}

@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
private fun AnimatedPaidAlertFrame(
    visible: Boolean,
    hazeState: HazeState,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val shape = RoundedCornerShape(ALERT_CORNER)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)),
        exit = fadeOut(animationSpec = tween(durationMillis = 170, easing = FastOutSlowInEasing)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(SCRIM_COLOR)
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .animateEnterExit(
                        enter = scaleIn(
                            initialScale = 0.90f,
                            animationSpec = spring(dampingRatio = 0.80f, stiffness = 420f),
                        ),
                        exit = scaleOut(
                            targetScale = 0.94f,
                            animationSpec = tween(durationMillis = 170, easing = FastOutSlowInEasing),
                        ),
                    )
                    .width(ALERT_WIDTH)
                    .clip(shape)
                    .then(
                        if (reduceDynamicBlur) {
                            Modifier.background(MaterialTheme.colorScheme.surface)
                        } else {
                            Modifier.optimizedHazeEffect(
                                state = hazeState,
                                style = HazeMaterials.regular(MaterialTheme.colorScheme.surface),
                            )
                        },
                    )
                    .animateContentSize(
                        animationSpec = spring(dampingRatio = 0.85f, stiffness = 400f),
                    )
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                        onClick = {},
                    ),
                content = content,
            )
        }
    }
}

/**
 * Tidal sign-in alert: starts OAuth Device Flow automatically, shows the 5-letter user code
 * with copy + open browser actions, and polls until approved. Also offers a manual refresh
 * token fallback.
 */
@Composable
private fun ColumnScope.TidalLoginAlertContent(
    onSignedIn: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var deviceStart by remember { mutableStateOf<TidalDeviceLogin?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var manualMode by remember { mutableStateOf(false) }
    var manualToken by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(manualMode) {
        if (manualMode) return@LaunchedEffect
        error = null
        status = context.getString(R.string.paid_tidal_requesting_code)
        val started = withContext(Dispatchers.IO) {
            runCatching { TidalAuth.beginDevice() }.getOrNull()
        }
        if (started == null) {
            status = null
            error = context.getString(R.string.paid_tidal_code_failed)
            return@LaunchedEffect
        }
        deviceStart = started
        status = context.getString(R.string.paid_tidal_waiting_approval)

        var intervalMs = (started.interval.coerceAtLeast(2L) * 1000L)
        val deadline = System.currentTimeMillis() + started.expiresIn * 1000L
        while (isActive && System.currentTimeMillis() < deadline) {
            delay(intervalMs)
            val result = withContext(Dispatchers.IO) {
                try {
                    TidalAuth.pollDevice(started.deviceCode)
                } catch (_: IOException) {
                    // Android / Samsung One UI often suspends DNS & sockets while the user
                    // switches to the browser to approve the code; treat transient network
                    // errors as Pending so polling resumes seamlessly on return.
                    TidalDevicePoll.Pending
                } catch (e: Exception) {
                    TidalDevicePoll.Failed(e.message ?: "Error de red")
                }
            }
            when (result) {
                is TidalDevicePoll.Ok -> {
                    val session = withContext(Dispatchers.IO) {
                        runCatching { TidalAuth.open(result.refreshToken) }.getOrNull()
                    }
                    val country = session?.country ?: "US"
                    PaidAccountStore.signInTidal(
                        refreshToken = result.refreshToken,
                        meta = PaidAccountMeta(
                            displayName = "Tidal ($country)",
                            plan = "HiFi / Hi-Res",
                            country = country,
                            qualitySummary = TidalAuth.QUALITY_SUMMARY,
                        ),
                    )
                    onSignedIn()
                    return@LaunchedEffect
                }
                TidalDevicePoll.Pending -> {
                    error = null
                    status = context.getString(R.string.paid_tidal_waiting_approval)
                }
                TidalDevicePoll.SlowDown -> intervalMs += 2000L
                TidalDevicePoll.Expired, TidalDevicePoll.Denied -> {
                    status = null
                    error = context.getString(R.string.paid_tidal_code_expired)
                    return@LaunchedEffect
                }
                is TidalDevicePoll.Failed -> {
                    status = null
                    error = result.reason
                    return@LaunchedEffect
                }
            }
        }
        status = null
        error = context.getString(R.string.paid_tidal_code_expired)
    }

    fun submitManual() {
        val trimmed = manualToken.trim()
        if (trimmed.isEmpty() || busy) return
        busy = true
        error = null
        scope.launch {
            val session = withContext(Dispatchers.IO) {
                runCatching { TidalAuth.open(trimmed) }.getOrNull()
            }
            busy = false
            if (session == null) {
                error = context.getString(R.string.paid_invalid_credentials)
                return@launch
            }
            PaidAccountStore.signInTidal(
                refreshToken = trimmed,
                meta = PaidAccountMeta(
                    displayName = "Tidal (${session.country})",
                    plan = "HiFi / Hi-Res",
                    country = session.country,
                    qualitySummary = TidalAuth.QUALITY_SUMMARY,
                ),
            )
            onSignedIn()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 19.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
            Text(
                text = stringResource(R.string.paid_sign_in_title, SourceKind.TIDAL.label),
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, fontWeight = FontWeight.W600),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            if (!manualMode) {
                Text(
                    text = stringResource(R.string.paid_tidal_device_description),
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 17.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                deviceStart?.let { started ->
                    Text(
                        text = started.userCode,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                            .clickable {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("Tidal code", started.userCode))
                                Toast.makeText(context, R.string.paid_code_copied, Toast.LENGTH_SHORT).show()
                            }
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 3.sp,
                        ),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.paid_tap_to_copy),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.paid_tidal_manual_description),
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 17.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                PillTextField(
                    value = manualToken,
                    onValueChange = { manualToken = it; error = null },
                    placeholder = stringResource(R.string.paid_tidal_refresh_token_hint),
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitManual() }),
                )
            }
            val note = error ?: status
            if (!note.isNullOrBlank()) {
                Text(
                    text = note,
                    modifier = Modifier.padding(top = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }

        if (!manualMode) {
            deviceStart?.let { started ->
                AlertRule()
                AlertAction(
                    label = stringResource(R.string.paid_open_tidal_link),
                    emphasised = true,
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Tidal code", started.userCode))
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(started.link)))
                        }
                    },
                )
            }
            AlertRule()
            AlertAction(
                label = stringResource(R.string.paid_use_manual_token),
                emphasised = false,
                onClick = { manualMode = true; error = null; status = null },
            )
        } else {
            AlertRule()
            AlertAction(
                label = if (busy) stringResource(R.string.checking) else stringResource(R.string.save),
                emphasised = true,
                enabled = !busy && manualToken.isNotBlank(),
                onClick = { submitManual() },
            )
            AlertRule()
            AlertAction(
                label = stringResource(R.string.paid_use_device_code),
                emphasised = false,
                onClick = { manualMode = false; error = null },
            )
        }
        AlertRule()
        AlertAction(label = stringResource(R.string.cancel), emphasised = false, onClick = onDismiss)
}

/**
 * Qobuz or Deezer sign-in alert: opens the in-app WebView login (hosted in MainActivity)
 * or lets the user paste their user_auth_token / ARL directly.
 */
@Composable
private fun ColumnScope.TokenOrWebLoginAlertContent(
    kind: SourceKind,
    onOpenWebLogin: () -> Unit,
    onSignedIn: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tokenInput by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun submitToken() {
        val trimmed = tokenInput.trim()
        if (trimmed.isEmpty() || busy) return
        busy = true
        error = null
        scope.launch {
            val meta = withContext(Dispatchers.IO) {
                runCatching {
                    when (kind) {
                        SourceKind.QOBUZ -> QobuzAuth.verify(trimmed)
                        SourceKind.DEEZER -> DeezerAuth.verify(trimmed)
                        else -> null
                    }
                }.getOrNull()
            }
            busy = false
            if (meta == null) {
                error = context.getString(R.string.paid_invalid_credentials)
                return@launch
            }
            when (kind) {
                SourceKind.QOBUZ -> PaidAccountStore.signInQobuz(trimmed, null, meta)
                SourceKind.DEEZER -> PaidAccountStore.signInDeezer(trimmed, meta)
                else -> Unit
            }
            onSignedIn()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 19.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
            Text(
                text = stringResource(R.string.paid_sign_in_title, kind.label),
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, fontWeight = FontWeight.W600),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = error ?: stringResource(
                    if (kind == SourceKind.QOBUZ) R.string.paid_qobuz_login_description else R.string.paid_deezer_login_description,
                ),
                modifier = Modifier.padding(top = 4.dp, bottom = 14.dp),
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 17.sp),
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            PillTextField(
                value = tokenInput,
                onValueChange = { tokenInput = it; error = null },
                placeholder = stringResource(
                    if (kind == SourceKind.QOBUZ) R.string.paid_qobuz_token_hint else R.string.paid_deezer_arl_hint,
                ),
                enabled = !busy,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submitToken() }),
            )
        }
        AlertRule()
        AlertAction(
            label = stringResource(R.string.paid_sign_in_web),
            emphasised = tokenInput.isBlank(),
            enabled = !busy,
            onClick = onOpenWebLogin,
        )
        if (tokenInput.isNotBlank()) {
            AlertRule()
            AlertAction(
                label = if (busy) stringResource(R.string.checking) else stringResource(R.string.save),
                emphasised = true,
                enabled = !busy,
                onClick = { submitToken() },
            )
        }
        AlertRule()
        AlertAction(label = stringResource(R.string.cancel), emphasised = false, onClick = onDismiss)
}

/**
 * Management alert for an already-connected paid streaming account: shows plan/country/quality,
 * tests the live session, toggles `checkValidLossless`, and lets the user sign out.
 */
@Composable
private fun ColumnScope.PaidAccountManageAlertContent(
    kind: SourceKind,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accounts by PaidAccountStore.accounts.collectAsStateWithLifecycle()
    val configs by SourceRegistry.configs.collectAsStateWithLifecycle()
    val meta = accounts[kind]
    val config = configs.firstOrNull { it.kind == kind }

    var testing by remember { mutableStateOf(false) }
    var testStatus by remember { mutableStateOf<String?>(null) }
    var testGood by remember { mutableStateOf(true) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 19.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
            Text(
                text = kind.label,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, fontWeight = FontWeight.W600),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            val details = listOfNotNull(
                meta?.displayName,
                meta?.plan,
                meta?.country,
                meta?.qualitySummary,
            ).distinct().joinToString(" · ")
            if (details.isNotBlank()) {
                Text(
                    text = details,
                    modifier = Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 17.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            if (testStatus != null) {
                Text(
                    text = testStatus.orEmpty(),
                    modifier = Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (testGood) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
            if (config != null) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            SourceRegistry.update(config.copy(checkValidLossless = !config.checkValidLossless))
                        }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.paid_require_lossless_output),
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (config.checkValidLossless) stringResource(R.string.paid_on) else stringResource(R.string.paid_off),
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.W600),
                        color = if (config.checkValidLossless) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        AlertRule()
        AlertAction(
            label = if (testing) stringResource(R.string.checking) else stringResource(R.string.paid_test_connection),
            emphasised = false,
            enabled = !testing,
            onClick = {
                val id = config?.id ?: return@AlertAction
                val source = SourceRegistry.instance(id) ?: return@AlertAction
                testing = true
                testStatus = null
                scope.launch {
                    val health = withContext(Dispatchers.IO) {
                        runCatching { source.health() }
                            .getOrElse { SourceHealth.Unreachable(it.message ?: "Error") }
                    }
                    testing = false
                    when (health) {
                        is SourceHealth.Ok -> {
                            testGood = true
                            testStatus = listOfNotNull(
                                context.getString(R.string.connected),
                                health.detail,
                            ).joinToString(" · ")
                        }
                        is SourceHealth.Rejected -> {
                            testGood = false
                            testStatus = health.reason
                        }
                        is SourceHealth.Unreachable -> {
                            testGood = false
                            testStatus = health.reason
                        }
                    }
                }
            },
        )
        AlertRule()
        AlertAction(
            label = stringResource(R.string.sign_out),
            emphasised = false,
            destructive = true,
            onClick = {
                PaidAccountStore.signOut(kind)
                onDismiss()
            },
        )
        AlertRule()
        AlertAction(label = stringResource(R.string.close), emphasised = true, onClick = onDismiss)
}
