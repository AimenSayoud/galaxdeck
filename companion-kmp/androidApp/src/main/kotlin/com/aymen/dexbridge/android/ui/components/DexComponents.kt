package com.aymen.dexbridge.android.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aymen.dexbridge.android.notification.DexNotificationManager
import com.aymen.dexbridge.android.notification.TransferDirection
import com.aymen.dexbridge.android.share.ActiveTransfer
import com.aymen.dexbridge.android.ui.theme.DexColors
import kotlin.math.roundToInt

@Composable
fun DexCard(
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    accentColor: Color = DexColors.Cyan,
    content: @Composable ColumnScope.() -> Unit
) {
    val bgBrush = if (highlighted) {
        Brush.verticalGradient(
            colors = listOf(
                accentColor.copy(alpha = 0.09f),
                DexColors.Surface
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(DexColors.Surface, DexColors.Surface)
        )
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        border = BorderStroke(
            width = if (highlighted) 1.25.dp else 1.dp,
            color = if (highlighted) accentColor.copy(alpha = 0.55f) else DexColors.Border
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(bgBrush)
                .padding(14.dp),
            content = content
        )
    }
}

@Composable
fun DexSectionHeader(title: String, accentColor: Color = DexColors.Cyan) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(bottom = 10.dp)
    ) {
        Surface(
            color = accentColor,
            shape = RoundedCornerShape(2.dp),
            modifier = Modifier
                .width(3.dp)
                .height(11.dp)
        ) {}
        Spacer(Modifier.width(7.dp))
        Text(
            text = title.uppercase(),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = DexColors.TextMuted,
            letterSpacing = 0.9.sp
        )
    }
}

@Composable
fun DexTile(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    active: Boolean = false,
    accentColor: Color = DexColors.Cyan,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bgColor = if (active) accentColor.copy(alpha = 0.16f) else DexColors.SurfaceElevated
    val borderColor = when {
        active -> accentColor.copy(alpha = 0.8f)
        enabled -> DexColors.Border
        else -> DexColors.BorderSubtle
    }
    val contentAlpha = if (enabled) 1f else 0.38f

    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(66.dp),
        shape = RoundedCornerShape(13.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = accentColor.copy(alpha = contentAlpha),
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                color = Color.White.copy(alpha = contentAlpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun DexPulseDot(
    color: Color,
    pulse: Boolean,
    modifier: Modifier = Modifier
) {
    // Zero-CPU static halo glow (replaces 120Hz infinite animation that kept Main + RenderThread busy).
    Box(modifier = modifier.size(12.dp), contentAlignment = Alignment.Center) {
        if (pulse) {
            Box(
                modifier = Modifier
                    .size(11.dp)
                    .background(color.copy(alpha = 0.24f), CircleShape)
            )
        }
        Box(
            modifier = Modifier
                .size(7.dp)
                .background(color, CircleShape)
        )
    }
}

@Composable
fun DexStatusPill(
    text: String,
    dotColor: Color,
    pulse: Boolean = false,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = DexColors.SurfaceElevated,
        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.35f))
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        ) {
            DexPulseDot(color = dotColor, pulse = pulse)
            Spacer(Modifier.width(5.dp))
            Text(
                text = text,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun DexActiveTransfersBanner(
    transfers: List<ActiveTransfer>,
    onCancel: (String) -> Unit
) {
    if (transfers.isEmpty()) return

    DexCard(highlighted = true, accentColor = DexColors.Cyan) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            DexSectionHeader(
                title = if (transfers.size == 1) "Active Transfer" else "${transfers.size} Active Transfers"
            )
            DexStatusPill(
                text = "${transfers.count { it.direction == TransferDirection.UPLOAD }}↑ ${transfers.count { it.direction == TransferDirection.DOWNLOAD }}↓",
                dotColor = DexColors.Cyan,
                pulse = true
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            transfers.take(3).forEach { tx ->
                val isUp = tx.direction == TransferDirection.UPLOAD
                val pctText = tx.progress?.let { "${(it * 100f).roundToInt()}%" } ?: "…"
                val sizePart = if (tx.totalBytes > 0L) {
                    "${DexNotificationManager.formatBytes(tx.bytesDone)} / ${DexNotificationManager.formatBytes(tx.totalBytes)}"
                } else {
                    DexNotificationManager.formatBytes(tx.bytesDone)
                }
                val speedPart = if (tx.speedBps > 0L) " · ${DexNotificationManager.formatBytes(tx.speedBps)}/s" else ""

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DexColors.SurfaceElevated, RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isUp) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                            contentDescription = if (isUp) "Uploading" else "Downloading",
                            tint = if (isUp) DexColors.Cyan else DexColors.Emerald,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(7.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tx.fileName,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "$sizePart$speedPart",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = DexColors.TextMuted,
                                maxLines = 1
                            )
                        }
                        Text(
                            text = pctText,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = if (isUp) DexColors.Cyan else DexColors.Emerald
                        )
                        IconButton(
                            onClick = { onCancel(tx.id) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Cancel transfer",
                                tint = DexColors.TextMuted,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                    val barColor = if (isUp) DexColors.Cyan else DexColors.Emerald
                    if (tx.progress != null) {
                        LinearProgressIndicator(
                            progress = { tx.progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = barColor,
                            trackColor = Color.White.copy(alpha = 0.08f)
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = barColor,
                            trackColor = Color.White.copy(alpha = 0.08f)
                        )
                    }
                }
            }
        }
    }
}
