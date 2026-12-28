package com.music.bitchord.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.backdrop.drawBackdrop
import com.music.bitchord.ui.components.backdrop.effects.blur
import com.music.bitchord.ui.components.backdrop.effects.colorControls
import com.music.bitchord.ui.components.backdrop.effects.effect
import com.music.bitchord.ui.graphics.ColorUtils
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.rememberHaptics
import com.music.bitchord.ui.screens.ReplayYearBadge
import com.music.bitchord.ui.screens.ReplayYearButton
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.Month
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Whether today is New Year's Day (1 January), when the gold year emblem replaces the logo. */
internal fun isNewYearsDay(today: LocalDate = LocalDate.now()): Boolean =
    today.month == Month.JANUARY && today.dayOfMonth == 1

/**
 * Always-visible top-bar brand cluster:
 * - On 1 January: gold New Year typography (`2027`, etc.) with animated fireworks
 *   replacing the BitChord mark.
 * - During the holiday season (1 Dec – 6 Jan, except 1 Jan): the see-through
 *   [GlassLogo] wearing the interactive [SantaCap].
 * - Rest of the year: the see-through [GlassLogo] matching Liquid Glass /
 *   Frosted Glass.
 * - Beside it: the [ReplayYearButton] whenever a Replay year is available.
 */
@Composable
fun TopBarBrand(
    hazeState: HazeState?,
    replayYear: ReplayYearBadge? = null,
    onSantaCapTap: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val today = remember { LocalDate.now() }
    val newYear = remember(today) { isNewYearsDay(today) }
    val holiday = remember(today, newYear) { !newYear && isHolidaySeason(today) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier,
    ) {
        if (newYear) {
            NewYearBrandEmblem(year = today.year)
        } else {
            val logoHeight = TOP_BAR_LOGO_HEIGHT
            val scope = rememberCoroutineScope()
            val haptics = rememberHaptics()
            val wobble = remember { Animatable(0f) }
            val capTap: (() -> Unit)? = if (holiday && onSantaCapTap != null) {
                {
                    haptics.play(Haptic.Select)
                    onSantaCapTap()
                    scope.launch {
                        wobble.snapTo(0f)
                        wobble.animateTo(
                            0f,
                            spring(dampingRatio = 0.28f, stiffness = 260f),
                            initialVelocity = 420f,
                        )
                    }
                }
            } else {
                null
            }

            val capWidth = logoHeight * TOP_BAR_LOGO_ASPECT * (CAP_BRIM_TO_LOGO / CAP_BRIM_WIDTH)
            val capHeight = capWidth * (CAP_UNITS_H / CAP_UNITS_W)
            val capX = logoHeight * TOP_BAR_LOGO_ASPECT * CAP_ANCHOR_X - capWidth * CAP_BRIM_X
            val capY = logoHeight * CAP_ANCHOR_Y - capHeight * CAP_BRIM_Y

            Box(
                modifier = Modifier
                    .height(logoHeight)
                    .aspectRatio(TOP_BAR_LOGO_ASPECT)
                    .then(
                        if (capTap != null) {
                            Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = capTap,
                            )
                        } else {
                            Modifier
                        },
                    ),
            ) {
                GlassLogo(
                    hazeState = hazeState,
                    modifier = Modifier.fillMaxSize(),
                )
                if (holiday) {
                    SantaCap(
                        Modifier
                            .wrapContentSize(Alignment.TopStart, unbounded = true)
                            .offset(capX, capY)
                            .size(capWidth, capHeight)
                            .graphicsLayer {
                                rotationZ = CAP_TILT + wobble.value
                                transformOrigin = TransformOrigin(CAP_BRIM_X, CAP_BRIM_Y)
                            }
                            .then(
                                if (capTap != null) {
                                    Modifier.clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = capTap,
                                    )
                                } else {
                                    Modifier
                                },
                            ),
                    )
                }
            }
        }

        if (replayYear != null) {
            Spacer(Modifier.width(10.dp))
            ReplayYearButton(replayYear, height = 22.dp)
        }
    }
}

/**
 * Festive New Year's Day gold year emblem (e.g. "2027") with animated shimmer
 * and lightweight radial firework bursts around it.
 */
@Composable
private fun NewYearBrandEmblem(
    year: Int,
    modifier: Modifier = Modifier,
) {
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val infiniteTransition = rememberInfiniteTransition(label = "newYearBrand")
    val shimmerPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "newYearShimmer",
    )
    val fireworkClock by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "newYearFireworks",
    )

    val phase = if (reduceAnimation) 0.35f else shimmerPhase
    val goldBrush = Brush.linearGradient(
        colors = listOf(
            Color(0xFFC88A1E),
            Color(0xFFFFF4B8),
            Color(0xFFF6C644),
            Color(0xFFFFE57F),
            Color(0xFFB87812),
        ),
        start = Offset(phase * 180f - 90f, 0f),
        end = Offset(phase * 180f + 90f, 80f),
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.height(40.dp),
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val bursts = listOf(
                Triple(Offset(size.width * 0.12f, size.height * 0.22f), 0.0f, Color(0xFFFFE27A)),
                Triple(Offset(size.width * 0.88f, size.height * 0.20f), 0.36f, Color(0xFFFFC14D)),
                Triple(Offset(size.width * 0.54f, size.height * 0.14f), 0.68f, Color(0xFFFFF4C2)),
            )
            val spokes = 10
            val maxRadius = size.height * 0.42f
            bursts.forEach { (center, offset, baseColor) ->
                val t = if (reduceAnimation) {
                    0.45f
                } else {
                    (fireworkClock + offset) % 1f
                }
                val alpha = when {
                    t < 0.12f -> t / 0.12f
                    t < 0.72f -> 1f - ((t - 0.12f) / 0.60f) * 0.55f
                    else -> ((1f - t) / 0.28f).coerceIn(0f, 1f) * 0.45f
                }
                if (alpha <= 0.02f) return@forEach
                val radius = maxRadius * (0.18f + 0.82f * t)
                val gravity = t * t * size.height * 0.16f
                for (i in 0 until spokes) {
                    val angle = (2.0 * PI * i / spokes).toFloat()
                    val dx = cos(angle) * radius
                    val dy = sin(angle) * radius + gravity
                    val sparkColor = if (i % 2 == 0) baseColor else Color(0xFFFFFBF0)
                    drawCircle(
                        color = sparkColor.copy(alpha = alpha),
                        radius = (1.9f - t * 0.9f).coerceAtLeast(0.8f) * density,
                        center = Offset(center.x + dx, center.y + dy),
                    )
                }
            }
        }

        Text(
            text = year.toString(),
            style = TextStyle(
                brush = goldBrush,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 26.sp,
                letterSpacing = 1.6.sp,
                shadow = Shadow(
                    color = Color(0x66402600),
                    offset = Offset(0f, 1.5f),
                    blurRadius = 6f,
                ),
            ),
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

/**
 * The BitChord mark made of the same material as the floating controls around
 * it rather than printed in flat ink.
 *
 * With Liquid Glass on, the mark is a piece of see-through glass: the page
 * behind it is blurred, saturated and refracted along the mark's own outline
 * via an AGSL height-field shader with specular rim lighting. With Frosted
 * Glass on, it is cut out of the frosted Haze surface so scrolling content
 * shows through.
 */
@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
fun GlassLogo(
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
) {
    val painter = painterResource(R.drawable.ic_logo)
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val useGlass = LocalLiquidGlassEnabled.current && isGlassSupported() && !reduceDynamicBlur
    val container = MaterialTheme.colorScheme.surface
    val darkTheme = container.luminance() <= 0.5f

    val surface: Modifier = when {
        useGlass -> {
            val density = LocalDensity.current
            val backdrop = LocalAppBackdrop.current
            val heightField = remember(painter) { LogoHeightField(painter) }
            val refraction = remember { LogoRefraction() }
            val themeTint = if (darkTheme) Color(0xFF121212) else Color(0xFFFAFAFA)
            val tint = themeTint.copy(alpha = LOGO_SURFACE_OPACITY)
            val blurPx = with(density) { LOGO_BLUR.toPx() }
            val bendPx = with(density) { LOGO_BEND.toPx() }
            val slopePx = with(density) { LOGO_SLOPE.toPx() }
            Modifier.drawBackdrop(
                backdrop = backdrop,
                shape = { RectangleShape },
                effects = {
                    colorControls(saturation = LOGO_SATURATION)
                    blur(blurPx)
                    val sized = size.isSpecified && size.width > 0f && size.height > 0f
                    if (sized && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val field = heightField.shaderFor(
                            width = size.width.roundToInt(),
                            height = size.height.roundToInt(),
                            radius = slopePx.roundToInt().coerceAtLeast(1),
                            density = this,
                        )
                        if (field != null) {
                            effect(refraction.effect(field, padding, bendPx, slopePx, darkTheme))
                        }
                    }
                },
                highlight = null,
                shadow = null,
                onDrawSurface = { drawRect(tint) },
            )
        }
        reduceDynamicBlur || hazeState == null || !isGlassSupported() -> Modifier.background(container)
        else -> Modifier.optimizedHazeEffect(
            state = hazeState,
            style = HazeMaterials.regular(container),
        )
    }

    val inkAlpha = if (useGlass) LOGO_GLASS_INK_ALPHA else LOGO_FROST_INK_ALPHA
    val ink: Modifier = Modifier.drawBehind {
        drawRect(logoInk(container, darkTheme).copy(alpha = inkAlpha))
    }

    Box(modifier) {
        if (isGlassSupported()) {
            Image(
                painter = painter,
                contentDescription = null,
                colorFilter = ColorFilter.tint(Color.Black.copy(alpha = if (darkTheme) 0.3f else 0.12f)),
                modifier = Modifier
                    .matchParentSize()
                    .offset(y = 0.75.dp)
                    .blur(1.dp),
            )
        }
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawIntoCanvas { canvas ->
                        canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { blendMode = BlendMode.DstIn })
                        drawFitted(painter)
                        canvas.restore()
                    }
                }
                .then(surface)
                .then(ink),
        )
    }
}

private fun logoInk(base: Color, dark: Boolean): Color {
    val hsl = FloatArray(3).also { ColorUtils.colorToHSL(base.toArgb(), it) }
    hsl[2] = if (dark) hsl[2] + (1f - hsl[2]) * LOGO_INK_LIFT else hsl[2] * LOGO_INK_DEPTH
    return Color(ColorUtils.HSLToColor(hsl))
}

private const val LOGO_INK_DEPTH = 0.3f
private const val LOGO_INK_LIFT = 0.75f
private const val LOGO_GLASS_INK_ALPHA = 0.38f
private const val LOGO_FROST_INK_ALPHA = 0.7f

private fun DrawScope.drawFitted(painter: Painter) {
    val intrinsic = painter.intrinsicSize
    if (!intrinsic.isSpecified || intrinsic.width <= 0f || intrinsic.height <= 0f) {
        with(painter) { draw(size) }
        return
    }
    val scale = min(size.width / intrinsic.width, size.height / intrinsic.height)
    val fitted = Size(intrinsic.width * scale, intrinsic.height * scale)
    translate(left = (size.width - fitted.width) / 2f, top = (size.height - fitted.height) / 2f) {
        with(painter) { draw(fitted) }
    }
}

private class LogoHeightField(private val painter: Painter) {
    private var builtFor: Triple<Int, Int, Int>? = null
    private var shader: BitmapShader? = null

    fun shaderFor(width: Int, height: Int, radius: Int, density: Density): BitmapShader? {
        if (width <= 0 || height <= 0) return null
        val key = Triple(width, height, radius)
        if (key == builtFor) return shader

        val image = ImageBitmap(width, height)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, ComposeCanvas(image), Size(width.toFloat(), height.toFloat())) {
            drawFitted(painter)
        }
        val pixels = IntArray(width * height)
        image.readPixels(pixels)
        var alpha = FloatArray(pixels.size) { (pixels[it] ushr 24) / 255f }
        repeat(2) {
            alpha = boxBlur(alpha, width, height, radius, horizontal = true)
            alpha = boxBlur(alpha, width, height, radius, horizontal = false)
        }
        val out = IntArray(alpha.size) { ((alpha[it].coerceIn(0f, 1f) * 255f).roundToInt() shl 24) or 0xFFFFFF }
        val bitmap = Bitmap.createBitmap(out, width, height, Bitmap.Config.ARGB_8888)
        shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        builtFor = key
        return shader
    }

    private fun boxBlur(src: FloatArray, w: Int, h: Int, r: Int, horizontal: Boolean): FloatArray {
        val dst = FloatArray(src.size)
        val lines = if (horizontal) h else w
        val length = if (horizontal) w else h
        val span = 2 * r + 1
        for (line in 0 until lines) {
            fun at(i: Int): Float {
                val c = i.coerceIn(0, length - 1)
                if (i != c) return 0f
                return if (horizontal) src[line * w + c] else src[c * w + line]
            }
            var sum = 0f
            for (i in -r..r) sum += at(i)
            for (i in 0 until length) {
                val index = if (horizontal) line * w + i else i * w + line
                dst[index] = sum / span
                sum += at(i + r + 1) - at(i - r)
            }
        }
        return dst
    }
}

private class LogoRefraction {
    private var shader: Any? = null

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun effect(
        field: BitmapShader,
        padding: Float,
        bendPx: Float,
        slopePx: Float,
        darkTheme: Boolean,
    ): androidx.compose.ui.graphics.RenderEffect {
        val runtime = (shader as? android.graphics.RuntimeShader)
            ?: android.graphics.RuntimeShader(LOGO_REFRACTION_SHADER).also { shader = it }
        runtime.setInputShader("height", field)
        runtime.setFloatUniform("offset", padding, padding)
        runtime.setFloatUniform("bend", bendPx)
        runtime.setFloatUniform("slope", 2f * slopePx + 1f)
        runtime.setFloatUniform("rim", if (darkTheme) 0.45f else 0.6f)
        return android.graphics.RenderEffect.createRuntimeShaderEffect(runtime, "content").asComposeRenderEffect()
    }
}

private const val LOGO_REFRACTION_SHADER = """
uniform shader content;
uniform shader height;
uniform float2 offset;
uniform float bend;
uniform float slope;
uniform float rim;

half4 main(float2 coord) {
    float2 p = coord - offset;
    float gx = height.eval(p + float2(1.0, 0.0)).a - height.eval(p - float2(1.0, 0.0)).a;
    float gy = height.eval(p + float2(0.0, 1.0)).a - height.eval(p - float2(0.0, 1.0)).a;
    float2 g = float2(gx, gy) * 0.5;
    float edge = clamp(length(g) * slope, 0.0, 1.0);
    float2 inward = length(g) > 0.00001 ? normalize(g) : float2(0.0);
    half4 c = content.eval(coord + inward * edge * bend);
    float facing = max(0.0, dot(-inward, normalize(float2(-0.6, -1.0))));
    c.rgb += half3(edge * edge * (0.35 + 0.65 * facing) * rim) * c.a;
    return c;
}
"""

private val TOP_BAR_LOGO_HEIGHT: Dp = 28.dp
private const val TOP_BAR_LOGO_ASPECT = 730f / 484f
private const val CAP_BRIM_TO_LOGO = 0.66f
private const val CAP_ANCHOR_X = 0.52f
private const val CAP_ANCHOR_Y = 0.21f
private const val CAP_TILT = -18f

private val LOGO_BEND = 6.dp
private val LOGO_SLOPE = 1.5.dp
private val LOGO_BLUR = 3.dp
private const val LOGO_SATURATION = 1.5f
private const val LOGO_SURFACE_OPACITY = 0.14f
