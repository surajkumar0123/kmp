package com.render.shared.editor

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** What is shown before there is a video: one big way in, and what the editor can do. */
@Composable
internal fun StartScreen(onImport: () -> Unit) {
    val breathing = rememberInfiniteTransition()
    val pulse by breathing.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_600), RepeatMode.Reverse),
    )
    val press = remember { MutableInteractionSource() }

    Column(
        Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.riseIn()
                .fillMaxWidth()
                .pressScale(press)
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(28.dp))
                .clickable(press, LocalIndication.current, onClick = onImport)
                .padding(vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(88.dp), contentAlignment = Alignment.Center) {
                // A soft ring that breathes, to draw the eye.
                Box(
                    Modifier.size(72.dp)
                        .graphicsLayer {
                            scaleX = 1f + pulse * 0.22f
                            scaleY = 1f + pulse * 0.22f
                            alpha = 0.35f * (1f - pulse)
                        }
                        .clip(CircleShape)
                        .background(AccentBrush),
                )
                Box(
                    Modifier.size(72.dp).clip(CircleShape).background(AccentBrush),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Plus, contentDescription = null, tint = Color.White, modifier = Modifier.size(36.dp)) }
            }
            Text(
                "New project",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 16.dp),
            )
            Text(
                "Choose one or more videos",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Feature(Icons.Cut, "Trim", Modifier.weight(1f).riseIn(120))
            Feature(Icons.Music, "Music", Modifier.weight(1f).riseIn(200))
            Feature(Icons.Text, "Text", Modifier.weight(1f).riseIn(280))
            Feature(Icons.Filter, "Filters", Modifier.weight(1f).riseIn(360))
        }
    }
}

@Composable
private fun Feature(icon: ImageVector, label: String, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 6.dp))
    }
}
