package com.render.shared

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.render.shared.editor.AccentBrush
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val NAME = "Render"

/**
 * The opening animation: the logo springs in, a ring fills as a render would, and the
 * name arrives letter by letter. A tap skips it.
 */
@Composable
internal fun Intro(onFinished: () -> Unit) {
    val logo = remember { Animatable(0f) }
    val ring = remember { Animatable(0f) }
    val letters = remember { List(NAME.length) { Animatable(0f) } }
    val tagline = remember { Animatable(0f) }
    val finish by rememberUpdatedState(onFinished)

    LaunchedEffect(Unit) {
        launch { logo.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessLow)) }
        launch { ring.animateTo(1f, tween(1_100, delayMillis = 200, easing = FastOutSlowInEasing)) }
        letters.forEachIndexed { index, letter ->
            launch { letter.animateTo(1f, tween(400, delayMillis = 600 + index * 70)) }
        }
        tagline.animateTo(1f, tween(500, delayMillis = 1_200))
        delay(450)
        finish()
    }

    Box(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .clickable(interactionSource = null, indication = null) { finish() },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Logo(Modifier.size(132.dp), zoom = logo.value, ring = ring.value)
            Row(Modifier.padding(top = 28.dp)) {
                NAME.forEachIndexed { index, letter ->
                    Text(
                        letter.toString(),
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.graphicsLayer {
                            alpha = letters[index].value
                            translationY = (1f - letters[index].value) * 20.dp.toPx()
                        },
                    )
                }
            }
            Text(
                "CUT  ·  MIX  ·  EXPORT",
                style = MaterialTheme.typography.labelMedium,
                letterSpacing = 3.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp).graphicsLayer { alpha = tagline.value },
            )
        }
    }
}

/** A rounded tile with a play mark, inside a ring that is [ring] of the way round. */
@Composable
internal fun Logo(modifier: Modifier, zoom: Float = 1f, ring: Float = 1f) {
    Canvas(modifier) {
        val side = size.minDimension
        drawArc(
            brush = AccentBrush,
            startAngle = -90f,
            sweepAngle = 360f * ring,
            useCenter = false,
            style = Stroke(width = side * 0.035f, cap = StrokeCap.Round),
        )
        scale(zoom) {
            val tile = side * 0.68f
            val start = (side - tile) / 2
            drawRoundRect(
                brush = AccentBrush,
                topLeft = center.copy(x = start, y = start),
                size = androidx.compose.ui.geometry.Size(tile, tile),
                cornerRadius = CornerRadius(tile * 0.28f),
            )
            val play = Path().apply {
                moveTo(start + tile * 0.38f, start + tile * 0.28f)
                lineTo(start + tile * 0.74f, start + tile * 0.50f)
                lineTo(start + tile * 0.38f, start + tile * 0.72f)
                close()
            }
            drawPath(play, Color.White)
        }
    }
}
