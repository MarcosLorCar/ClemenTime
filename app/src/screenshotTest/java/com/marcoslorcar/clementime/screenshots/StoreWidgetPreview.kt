package com.marcoslorcar.clementime.screenshots

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.ui.widget.BLOCK_HEIGHT
import com.marcoslorcar.clementime.ui.widget.HALF_HOUR_MINUTES
import com.marcoslorcar.clementime.ui.widget.WidgetTextLayout
import com.marcoslorcar.clementime.ui.widget.WidgetTimelineSegment
import com.marcoslorcar.clementime.ui.widget.buildTimelineSegments
import com.marcoslorcar.clementime.ui.widget.widgetTextLayout
import com.marcoslorcar.clementime.utils.TimelineCluster
import java.time.Duration
import java.time.format.DateTimeFormatter

private val widgetPreviewTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/**
 * Clean, wallpaper-free Android home screen mockup showcasing the ClemenTime Glance widget
 * rendered using the real [buildTimelineSegments] and [widgetTextLayout] engine.
 */
@Composable
internal fun WidgetHomeScreenShot(
    isSpanish: Boolean,
    highContrast: Boolean = false,
    isDarkWidget: Boolean = true,
    selectedTheme: String = "clementine"
) {
    val widgetDaySlots = remember(isSpanish) { StoreScreenshotFixtures.widgetDaySlots(isSpanish) }
    val segments = remember(widgetDaySlots) { buildTimelineSegments(widgetDaySlots) }
    val dayShort = if (isSpanish) "Mar" else "Tue"
    val dayPillText = stringResource(R.string.widget_today_pill, dayShort)
    val forwardBtnText = stringResource(R.string.widget_toggle_tomorrow).replace(" →", "")
    val dateHeader = if (isSpanish) "Martes, 15 de diciembre" else "Tuesday, Dec 15"

    Box(modifier = Modifier.fillMaxSize()) {
        AbstractMaterialWallpaper()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(16.dp))

            // Minimal Pixel-style At a Glance header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp),
                horizontalAlignment = Alignment.Start
            ) {
                Text(
                    text = "09:42",
                    fontSize = 54.sp,
                    fontWeight = FontWeight.Light,
                    color = Color(0xFFF6EFE6),
                    letterSpacing = (-1.5).sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = dateHeader,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFFE6DDD2)
                    )
                    Text(
                        text = "•",
                        fontSize = 14.sp,
                        color = Color(0x99E6DDD2)
                    )
                    Icon(
                        imageVector = Icons.Outlined.WbSunny,
                        contentDescription = null,
                        tint = Color(0xFFFFB74D),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "16°C",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFFE6DDD2)
                    )
                }
            }

            Spacer(modifier = Modifier.height(28.dp))

            // Authentic ClemenTime Home Screen Timeline Widget (4x4 style)
            WidgetPreviewCard(
                dayPillText = dayPillText,
                forwardBtnText = forwardBtnText,
                segments = segments,
                highContrast = highContrast,
                isDarkTheme = isDarkWidget,
                selectedTheme = selectedTheme,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )

            Spacer(modifier = Modifier.height(28.dp))

            // Subtle Pixel-style launcher search pill
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(24.dp),
                color = Color(0x33FFFFFF)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = Color(0xCCF6EFE6),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Minimal themed home screen dock featuring ClemenTime icon
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                LauncherThemedIcon(icon = Icons.Outlined.CalendarMonth)
                LauncherThemedIcon(icon = Icons.Outlined.Description)
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .shadow(8.dp, CircleShape)
                        .clip(CircleShape)
                        .background(Color(0xFFFFF5E8)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_app_logo),
                        contentDescription = stringResource(R.string.app_name),
                        modifier = Modifier.size(40.dp)
                    )
                }
                LauncherThemedIcon(icon = Icons.Outlined.Mail)
            }
        }
    }
}

@Composable
private fun AbstractMaterialWallpaper() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color(0xFF1F1812),
                    Color(0xFF2B2017),
                    Color(0xFF191512)
                )
            )
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x66FF9F0A), Color(0x00FF9F0A)),
                center = Offset(size.width * 0.85f, size.height * 0.14f),
                radius = size.width * 0.72f
            ),
            radius = size.width * 0.72f,
            center = Offset(size.width * 0.85f, size.height * 0.14f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x44009688), Color(0x00009688)),
                center = Offset(size.width * 0.12f, size.height * 0.72f),
                radius = size.width * 0.65f
            ),
            radius = size.width * 0.65f,
            center = Offset(size.width * 0.12f, size.height * 0.72f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x38D97706), Color(0x00D97706)),
                center = Offset(size.width * 0.78f, size.height * 0.88f),
                radius = size.width * 0.58f
            ),
            radius = size.width * 0.58f,
            center = Offset(size.width * 0.78f, size.height * 0.88f)
        )
    }
}

@Composable
private fun LauncherThemedIcon(icon: ImageVector) {
    Box(
        modifier = Modifier
            .size(54.dp)
            .clip(CircleShape)
            .background(Color(0x38FFE0B2))
            .border(1.dp, Color(0x26FFFFFF), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color(0xFFF6EFE6),
            modifier = Modifier.size(24.dp)
        )
    }
}

@Composable
private fun WidgetPreviewCard(
    dayPillText: String,
    forwardBtnText: String,
    segments: List<WidgetTimelineSegment>,
    highContrast: Boolean,
    isDarkTheme: Boolean,
    selectedTheme: String,
    modifier: Modifier = Modifier
) {
    val themeAccent = if (isDarkTheme) {
        when (selectedTheme.lowercase()) {
            "blueberry" -> Color(0xFF5B8CFF)
            "matcha" -> Color(0xFF81C784)
            "espresso" -> Color(0xFFD7CCC8)
            "grape" -> Color(0xFFBA68C8)
            else -> Color(0xFFFF9F0A)
        }
    } else {
        when (selectedTheme.lowercase()) {
            "blueberry" -> Color(0xFF1E56B7)
            "matcha" -> Color(0xFF2E7D32)
            "espresso" -> Color(0xFF5D4037)
            "grape" -> Color(0xFF7B1FA2)
            else -> Color(0xFFD97706)
        }
    }

    val bgColor = if (isDarkTheme) Color(0xFF141416) else Color(0xFFF5F5F8)
    val headerBgColor = if (isDarkTheme) Color(0xFF1E1E22) else Color(0xFFE8E8EE)
    val primaryPillBg = if (isDarkTheme) Color(0xFF2C2C34) else Color(0xFFD8D8E0)
    val secondaryPillBg = if (isDarkTheme) Color(0xFF3A3A44) else Color(0xFFE0E0E8)
    val textColorSecondary = if (isDarkTheme) Color(0xFFE5E5EA) else Color(0xFF1C1C1E)

    Surface(
        modifier = modifier
            .shadow(18.dp, RoundedCornerShape(22.dp))
            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(22.dp)),
        shape = RoundedCornerShape(22.dp),
        color = bgColor
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBgColor)
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(primaryPillBg)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = dayPillText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = themeAccent
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(secondaryPillBg)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = forwardBtnText,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = textColorSecondary
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            tint = textColorSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(vertical = 4.dp)
            ) {
                segments.forEach { segment ->
                    when (segment) {
                        is WidgetTimelineSegment.ClusterSegment -> {
                            WidgetClusterPreviewRow(
                                cluster = segment.cluster,
                                highContrast = highContrast,
                                isDarkTheme = isDarkTheme
                            )
                        }
                        is WidgetTimelineSegment.EmptySegment -> {
                            WidgetEmptyPreviewRow(
                                segment = segment,
                                isDarkTheme = isDarkTheme
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetClusterPreviewRow(
    cluster: TimelineCluster,
    highContrast: Boolean,
    isDarkTheme: Boolean
) {
    val fontScale = LocalDensity.current.fontScale
    val durationMinutes = Duration.between(cluster.startTime, cluster.endTime)
        .toMinutes()
        .coerceAtLeast(HALF_HOUR_MINUTES)
    val heightDp = BLOCK_HEIGHT * (durationMinutes / HALF_HOUR_MINUTES.toFloat())

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(heightDp + 6.dp)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            cluster.columns.forEachIndexed { colIndex, columnItems ->
                if (colIndex > 0) Spacer(modifier = Modifier.width(4.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    var lastEndTime = cluster.startTime
                    columnItems.forEach { (subject, slot) ->
                        val gapBeforeMinutes = Duration.between(lastEndTime, slot.startTime).toMinutes()
                        if (gapBeforeMinutes > 0) {
                            Spacer(modifier = Modifier.height(BLOCK_HEIGHT * (gapBeforeMinutes / HALF_HOUR_MINUTES.toFloat())))
                        }
                        val itemDurationMinutes = Duration.between(slot.startTime, slot.endTime).toMinutes()
                        val itemHeight = BLOCK_HEIGHT * (itemDurationMinutes / HALF_HOUR_MINUTES.toFloat())

                        WidgetSlotPreviewCard(
                            subject = subject,
                            slot = slot,
                            itemHeightDp = itemHeight.value,
                            fontScale = fontScale,
                            highContrast = highContrast,
                            isDarkTheme = isDarkTheme
                        )
                        lastEndTime = slot.endTime
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetSlotPreviewCard(
    subject: Subject,
    slot: ClassSlot,
    itemHeightDp: Float,
    fontScale: Float,
    highContrast: Boolean,
    isDarkTheme: Boolean
) {
    val rawColor = Color(subject.color)
    val cardBgColor = if (highContrast) rawColor.copy(alpha = 0.95f) else rawColor.copy(alpha = 0.35f)
    val luminance = 0.299 * rawColor.red + 0.587 * rawColor.green + 0.114 * rawColor.blue
    val titleTextColor = if (highContrast) {
        if (luminance > 0.5f) Color(0xFF000000) else Color(0xFFFFFFFF)
    } else {
        if (isDarkTheme) Color.White else Color(0xFF1C1C1E)
    }
    val subTextColor = if (highContrast) {
        titleTextColor.copy(alpha = 0.75f)
    } else {
        if (isDarkTheme) Color(0xFFE5E5EA) else Color(0xFF343438)
    }

    val layout = widgetTextLayout(itemHeightDp, fontScale)
    val name = subject.name.ifBlank { subject.code }
    val group = slot.labGroupName?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
    val start = slot.startTime.format(widgetPreviewTimeFormatter)
    val end = slot.endTime.format(widgetPreviewTimeFormatter)
    val time = "$start – $end"

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(itemHeightDp.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(cardBgColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = if (layout == WidgetTextLayout.INLINE) "$time · $name$group" else name,
                maxLines = layout.titleLines,
                overflow = TextOverflow.Ellipsis,
                fontSize = layout.titleSizeSp.sp,
                fontWeight = FontWeight.Bold,
                color = titleTextColor
            )
            if (layout != WidgetTextLayout.INLINE) {
                Text(
                    text = "$time$group",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = layout.timeSizeSp.sp,
                    color = subTextColor
                )
            }
        }
    }
}

@Composable
private fun WidgetEmptyPreviewRow(
    segment: WidgetTimelineSegment.EmptySegment,
    isDarkTheme: Boolean
) {
    val minutes = Duration.between(segment.startTime, segment.endTime).toMinutes().coerceAtLeast(1)
    val lineColor = if (segment.startTime.minute == 0) {
        if (isDarkTheme) Color(0xFF3A3A3C) else Color(0xFFC6C6C8)
    } else {
        if (isDarkTheme) Color(0xFF222224) else Color(0xFFE5E5EA)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(BLOCK_HEIGHT * (minutes / HALF_HOUR_MINUTES.toFloat()))
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.TopStart
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(lineColor)
        )
    }
}
