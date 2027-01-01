package com.aymen.dexbridge.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aymen.dexbridge.android.notification.AppNotificationCategory
import com.aymen.dexbridge.android.notification.AppNotificationItem
import com.aymen.dexbridge.android.notification.AppNotificationSeverity
import com.aymen.dexbridge.android.ui.components.DexSectionHeader
import com.aymen.dexbridge.android.ui.components.DexStatusPill
import com.aymen.dexbridge.android.ui.theme.DexColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationCenterSheet(
    items: List<AppNotificationItem>,
    onDismiss: () -> Unit,
    onMarkAllRead: () -> Unit,
    onClear: (AppNotificationCategory?) -> Unit,
    onDismissItem: (String) -> Unit,
    onCopyText: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenFileUri: (String) -> Unit
) {
    var selectedCategory by remember { mutableStateOf<AppNotificationCategory?>(null) }
    val filtered = remember(items, selectedCategory) {
        if (selectedCategory == null) items else items.filter { it.category == selectedCategory }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = DexColors.Surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                DexSectionHeader("Notification Center")
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onMarkAllRead) {
                        Icon(
                            Icons.Default.DoneAll,
                            contentDescription = "Mark all read",
                            tint = DexColors.Cyan,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(onClick = { onClear(selectedCategory) }) {
                        Icon(
                            Icons.Default.DeleteSweep,
                            contentDescription = "Clear notifications",
                            tint = DexColors.TextMuted,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = selectedCategory == null,
                    onClick = { selectedCategory = null },
                    label = { Text("All (${items.size})", fontSize = 11.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = DexColors.Cyan.copy(alpha = 0.2f),
                        selectedLabelColor = DexColors.Cyan
                    )
                )
                listOf(
                    AppNotificationCategory.TRANSFER to "Transfers",
                    AppNotificationCategory.CONNECTION to "Link",
                    AppNotificationCategory.CLIPBOARD to "Clips",
                    AppNotificationCategory.MIRROR to "Phone",
                    AppNotificationCategory.SYSTEM to "System"
                ).forEach { (cat, label) ->
                    val count = items.count { it.category == cat }
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = if (selectedCategory == cat) null else cat },
                        label = { Text(if (count > 0) "$label ($count)" else label, fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = DexColors.Cyan.copy(alpha = 0.2f),
                            selectedLabelColor = DexColors.Cyan
                        )
                    )
                }
            }

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.Notifications,
                            contentDescription = null,
                            tint = DexColors.TextMuted.copy(alpha = 0.45f),
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("You're all caught up", fontSize = 12.sp, color = DexColors.TextMuted)
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(380.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    filtered.forEach { item ->
                        NotificationFeedRow(
                            item = item,
                            onDismiss = { onDismissItem(item.id) },
                            onCopyText = onCopyText,
                            onOpenUrl = onOpenUrl,
                            onOpenFileUri = onOpenFileUri
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationFeedRow(
    item: AppNotificationItem,
    onDismiss: () -> Unit,
    onCopyText: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenFileUri: (String) -> Unit
) {
    val accent = when (item.severity) {
        AppNotificationSeverity.SUCCESS -> DexColors.Emerald
        AppNotificationSeverity.WARNING -> DexColors.Amber
        AppNotificationSeverity.ERROR -> DexColors.Coral
        AppNotificationSeverity.INFO -> DexColors.Cyan
    }
    val icon = when (item.category) {
        AppNotificationCategory.CONNECTION -> Icons.Default.Cloud
        AppNotificationCategory.TRANSFER -> Icons.Default.SwapVert
        AppNotificationCategory.CLIPBOARD -> Icons.Default.AttachFile
        AppNotificationCategory.AUDIO -> Icons.Default.GraphicEq
        else -> Icons.Default.Notifications
    }
    val timeText = remember(item.timestampMs) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(item.timestampMs))
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = if (!item.isRead) accent.copy(alpha = 0.08f) else DexColors.SurfaceElevated,
        border = BorderStroke(
            width = 1.dp,
            color = if (!item.isRead) accent.copy(alpha = 0.45f) else DexColors.BorderSubtle
        )
    ) {
        Column(
            modifier = Modifier.padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .background(accent.copy(alpha = 0.14f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp))
                }
                Spacer(Modifier.width(9.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.title,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = timeText,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = DexColors.TextMuted
                        )
                    }
                    Text(
                        text = item.body,
                        fontSize = 11.sp,
                        color = DexColors.TextMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "Dismiss",
                        tint = DexColors.TextMuted.copy(alpha = 0.7f),
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            if (item.otpCode != null || item.clipText != null || item.actionUrl != null || item.fileUri != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    item.otpCode?.let { otp ->
                        OutlinedButton(
                            onClick = { onCopyText(otp) },
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, DexColors.Emerald.copy(alpha = 0.6f))
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, tint = DexColors.Emerald, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Copy $otp", fontSize = 10.sp, color = DexColors.Emerald)
                        }
                    }
                    if (item.actionUrl != null) {
                        TextButton(onClick = { onOpenUrl(item.actionUrl) }) {
                            Icon(Icons.Default.OpenInNew, contentDescription = null, tint = DexColors.Cyan, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Open Link", fontSize = 10.sp, color = DexColors.Cyan)
                        }
                    }
                    if (item.clipText != null && item.otpCode == null) {
                        TextButton(onClick = { onCopyText(item.clipText) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, tint = DexColors.Cyan, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Copy", fontSize = 10.sp, color = DexColors.Cyan)
                        }
                    }
                    if (item.fileUri != null) {
                        TextButton(onClick = { onOpenFileUri(item.fileUri) }) {
                            Icon(Icons.Default.OpenInNew, contentDescription = null, tint = DexColors.Emerald, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Open File", fontSize = 10.sp, color = DexColors.Emerald)
                        }
                    }
                }
            }
        }
    }
}
