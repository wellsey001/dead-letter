package com.wellsey.deadletter

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The colours of an airmail envelope
val AirRed = Color(0xFFD92B3A)
val AirBlue = Color(0xFF1F4E9E)
/** Behind the dead envelope on the app icon. */
val Coral = Color(0xFFFF8C7A)

private val light = lightColorScheme(
    primary = AirBlue, onPrimary = Color.White,
    background = Color(0xFFF4F7FB), onBackground = Color(0xFF12213A),
    surface = Color(0xFFF4F7FB), onSurface = Color(0xFF12213A),
    surfaceVariant = Color(0xFFDFE7F2), onSurfaceVariant = Color(0xFF4D5C75),
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerLow = Color.White, surfaceContainerHighest = Color(0xFFDFE7F2),
    secondaryContainer = Color(0xFFD5E1F4), onSecondaryContainer = Color(0xFF12213A),
    outline = Color(0xFF7C8AA3), outlineVariant = Color(0xFFCBD6E6),
    error = Color(0xFFB81D2C),
)

private val dark = darkColorScheme(
    primary = Color(0xFF9DC0FF), onPrimary = Color(0xFF0D2247),
    background = Color(0xFF0D1624), onBackground = Color(0xFFE6EDF8),
    surface = Color(0xFF0D1624), onSurface = Color(0xFFE6EDF8),
    surfaceVariant = Color(0xFF223047), onSurfaceVariant = Color(0xFFA9B7CE),
    surfaceContainer = Color(0xFF172336), surfaceContainerHigh = Color(0xFF1B283D), surfaceContainerLow = Color(0xFF172336), surfaceContainerHighest = Color(0xFF223047),
    secondaryContainer = Color(0xFF26395A), onSecondaryContainer = Color(0xFFE6EDF8),
    outline = Color(0xFF75849E), outlineVariant = Color(0xFF2C3C56),
    error = Color(0xFFFF8E97),
)

@Composable
fun DeadLetterTheme(content: @Composable () -> Unit) {
    val night = isSystemInDarkTheme()
    // The accent picked for every app in Knock-Off, if there is one
    val accent = Suite.accent(androidx.compose.ui.platform.LocalContext.current)
    val base = if (night) dark else light
    MaterialTheme(colorScheme = if (accent == 0) base else base.copy(primary = Color(Suite.tuned(accent, night))), content = content)
}

/** The red and blue airmail edge. It's also the progress bar: [progress] is how much is filled, null for a plain edge. */
@Composable
fun AirmailStripe(modifier: Modifier = Modifier, height: Dp = 8.dp, progress: Float? = null) {
    val base = MaterialTheme.colorScheme.surfaceVariant
    val slide = if (progress == null) 0f else rememberInfiniteTransition(label = "stripe").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "slide",
    ).let { val p by it; p }
    Spacer(modifier.fillMaxWidth().height(height).drawBehind {
        drawRect(base)
        val step = 14.dp.toPx()
        val lean = size.height
        clipRect(right = size.width * (progress ?: 1f)) {
            var x = -step * 4 - lean + slide * step * 4
            var i = 0
            while (x < size.width + lean) {
                if (i % 2 == 0) drawPath(
                    Path().apply {
                        moveTo(x + lean, 0f); lineTo(x + lean + step, 0f); lineTo(x + step, size.height); lineTo(x, size.height); close()
                    },
                    if (i % 4 == 0) AirRed else AirBlue,
                )
                x += step
                i++
            }
        }
    })
}

/** A postage stamp's bitten edges. */
object Stamp : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val bites = 5
        val r = size.width / bites * 0.24f
        val holes = Path()
        for (i in 0 until bites) {
            val at = size.width * (i + 0.5f) / bites
            for (c in listOf(Offset(at, 0f), Offset(at, size.height), Offset(0f, at), Offset(size.width, at))) holes.addOval(Rect(c, r))
        }
        val card = Path().apply { addRect(Rect(Offset.Zero, size)) }
        return Outline.Generic(Path().apply { op(card, holes, PathOperation.Difference) })
    }
}

/** A wonky rubber stamp. */
@Composable
fun RubberStamp(text: String, color: Color) = Text(
    text.uppercase(), Modifier.rotate(-6f).border(2.dp, color, RoundedCornerShape(4.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
    color = color, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp, maxLines = 1,
)
