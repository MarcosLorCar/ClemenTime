package com.marcoslorcar.clementime.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.uiColor
import com.marcoslorcar.clementime.ui.model.ScheduleHours
import com.marcoslorcar.clementime.ui.theme.contrastingTextColor
import com.marcoslorcar.clementime.utils.DAY_END_TIME
import com.marcoslorcar.clementime.utils.DAY_START_TIME
import com.marcoslorcar.clementime.utils.getNarrowLabel
import com.marcoslorcar.clementime.utils.groupSlotsIntoClusters
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalTime
import kotlin.math.roundToInt

private val MINI_PREVIEW_DAYS =
    listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)

private const val DAYS_COUNT = 5
private const val GRID_STEP_MINUTES = 30
private const val MINUTES_PER_HOUR = 60
private const val DAY_DIVIDER_ALPHA = 0.25f
private const val HOUR_LINE_ALPHA = 0.20f
private const val HALF_HOUR_LINE_ALPHA = 0.10f
private const val GRID_STROKE_WIDTH_DP = 0.75f
private const val DAY_HORIZONTAL_PADDING_DP = 1f
private const val COLUMN_SPACING_DP = 0.5f
private const val SLOT_HORIZONTAL_INSET_DP = 0.2f
private const val SLOT_VERTICAL_GAP_DP = 0.5f
private const val MIN_SLOT_HEIGHT_DP = 1f
private const val SLOT_CORNER_RADIUS_DP = 1f
private const val MIN_LABEL_HEIGHT_DP = 8f
private const val IGNORED_SLOT_ALPHA = 0.3f
private const val ACTIVE_SLOT_ALPHA = 1f
internal const val HIGHLIGHT_BORDER_WIDTH_DP = 1.5f
internal const val OVERLAP_BORDER_WIDTH_DP = 1f
private const val HALF_FACTOR = 2f
private const val LAB_SUFFIX = "-L"

internal data class HighlightSlotKey(
    val subjectCode: String,
    val dayOfWeek: DayOfWeek,
    val startTime: LocalTime,
    val endTime: LocalTime,
)

internal class HighlightIndex(
    private val positiveIds: Set<Long>,
    private val compositeKeys: Set<HighlightSlotKey>,
) {
    fun isHighlighted(subject: Subject, slot: ClassSlot): Boolean =
        (slot.id > 0L && slot.id in positiveIds) ||
            (compositeKeys.isNotEmpty() &&
                HighlightSlotKey(
                    subjectCode = subject.code,
                    dayOfWeek = slot.dayOfWeek,
                    startTime = slot.startTime,
                    endTime = slot.endTime,
                ) in compositeKeys)
}

private val EMPTY_HIGHLIGHT_INDEX = HighlightIndex(emptySet(), emptySet())

internal fun buildHighlightIndex(
    highlightedSlotIds: Set<Long>,
    highlightedSlots: Set<Pair<Subject, ClassSlot>>,
): HighlightIndex {
    if (highlightedSlotIds.isEmpty() && highlightedSlots.isEmpty()) {
        return EMPTY_HIGHLIGHT_INDEX
    }
    val positiveIds = HashSet<Long>(highlightedSlotIds.size + highlightedSlots.size)
    for (id in highlightedSlotIds) {
        if (id > 0L) positiveIds.add(id)
    }
    val compositeKeys =
        if (highlightedSlots.isEmpty()) {
            emptySet()
        } else {
            HashSet<HighlightSlotKey>(highlightedSlots.size).apply {
                for ((subject, slot) in highlightedSlots) {
                    if (slot.id > 0L) positiveIds.add(slot.id)
                    add(
                        HighlightSlotKey(
                            subjectCode = subject.code,
                            dayOfWeek = slot.dayOfWeek,
                            startTime = slot.startTime,
                            endTime = slot.endTime,
                        )
                    )
                }
            }
        }
    return HighlightIndex(positiveIds = positiveIds, compositeKeys = compositeKeys)
}

internal data class MiniPreviewColors(
    val highlightBorderColor: Color,
    val overlapBorderColor: Color,
)

internal data class MiniPreviewSlotGeometry(
    val dayIndex: Int,
    val topFraction: Float,
    val heightFraction: Float,
    val clusterHeightFraction: Float,
    val columnCount: Int,
    val columnIndex: Int,
    val fillColor: Color,
    val borderColor: Color?,
    val borderWidthDp: Float,
    val label: String,
    val textColor: Color,
)

internal data class MiniPreviewLayout(
    val totalMinutes: Int,
    val slots: List<MiniPreviewSlotGeometry>,
)

internal fun computeMiniPreviewLayout(
    slots: List<Pair<Subject, ClassSlot>>,
    colors: MiniPreviewColors,
    overlappingSlotIds: Set<Long> = emptySet(),
    highlightIndex: HighlightIndex = EMPTY_HIGHLIGHT_INDEX,
    startTime: LocalTime = DAY_START_TIME,
    endTime: LocalTime = DAY_END_TIME,
): MiniPreviewLayout {
    val effectiveHours = ScheduleHours(startTime, endTime).accommodating(slots.map { it.second })
    val effectiveStartTime = effectiveHours.start
    val totalMinutes = Duration.between(effectiveStartTime, effectiveHours.end).toMinutes().toInt().coerceAtLeast(1)

    if (slots.isEmpty()) {
        return MiniPreviewLayout(totalMinutes = totalMinutes, slots = emptyList())
    }

    val slotsByDay = slots.groupBy { it.second.dayOfWeek }
    val result = ArrayList<MiniPreviewSlotGeometry>(slots.size)
    val context =
        SlotGeometryContext(
            effectiveStartTime = effectiveStartTime,
            totalMinutes = totalMinutes,
            colors = colors,
            overlappingSlotIds = overlappingSlotIds,
            highlightIndex = highlightIndex,
        )

    for (dayIndex in MINI_PREVIEW_DAYS.indices) {
        val daySlots = slotsByDay[MINI_PREVIEW_DAYS[dayIndex]] ?: continue
        for (cluster in groupSlotsIntoClusters(daySlots)) {
            appendClusterSlots(dayIndex = dayIndex, cluster = cluster, context = context, out = result)
        }
    }

    return MiniPreviewLayout(totalMinutes = totalMinutes, slots = result)
}

private class SlotGeometryContext(
    val effectiveStartTime: LocalTime,
    val totalMinutes: Int,
    val colors: MiniPreviewColors,
    val overlappingSlotIds: Set<Long>,
    val highlightIndex: HighlightIndex,
)

private fun appendClusterSlots(
    dayIndex: Int,
    cluster: com.marcoslorcar.clementime.utils.TimelineCluster,
    context: SlotGeometryContext,
    out: MutableList<MiniPreviewSlotGeometry>,
) {
    val clusterStartMinutes = Duration.between(context.effectiveStartTime, cluster.startTime).toMinutes().toInt()
    val clusterDurationMinutes =
        Duration.between(cluster.startTime, cluster.endTime).toMinutes().toInt().coerceAtLeast(1)
    val clusterTopFraction = clusterStartMinutes.toFloat() / context.totalMinutes
    val clusterHeightFraction = clusterDurationMinutes.toFloat() / context.totalMinutes
    val columnCount = cluster.columns.size

    for (columnIndex in cluster.columns.indices) {
        for ((subject, slot) in cluster.columns[columnIndex]) {
            val itemDuration = Duration.between(slot.startTime, slot.endTime).toMinutes().toInt().coerceAtLeast(1)
            val itemOffsetInCluster = Duration.between(cluster.startTime, slot.startTime).toMinutes().toFloat()
            val topFraction =
                clusterTopFraction + clusterHeightFraction * (itemOffsetInCluster / clusterDurationMinutes)
            val heightFraction = clusterHeightFraction * (itemDuration.toFloat() / clusterDurationMinutes)

            val isHighlighted = context.highlightIndex.isHighlighted(subject, slot)
            val isOverlapping = context.overlappingSlotIds.contains(slot.id)
            val borderColor: Color?
            val borderWidthDp: Float
            when {
                isHighlighted -> {
                    borderColor = context.colors.highlightBorderColor
                    borderWidthDp = HIGHLIGHT_BORDER_WIDTH_DP
                }
                isOverlapping -> {
                    borderColor = context.colors.overlapBorderColor
                    borderWidthDp = OVERLAP_BORDER_WIDTH_DP
                }
                else -> {
                    borderColor = null
                    borderWidthDp = 0f
                }
            }

            val baseColor = subject.uiColor
            val backgroundAlpha = if (slot.isIgnored) IGNORED_SLOT_ALPHA else ACTIVE_SLOT_ALPHA
            val label = if (slot.entryType == EntryType.LAB) "${subject.code}$LAB_SUFFIX" else subject.code

            out.add(
                MiniPreviewSlotGeometry(
                    dayIndex = dayIndex,
                    topFraction = topFraction,
                    heightFraction = heightFraction,
                    clusterHeightFraction = clusterHeightFraction,
                    columnCount = columnCount,
                    columnIndex = columnIndex,
                    fillColor = baseColor.copy(alpha = backgroundAlpha),
                    borderColor = borderColor,
                    borderWidthDp = borderWidthDp,
                    label = label,
                    textColor = baseColor.contrastingTextColor(),
                )
            )
        }
    }
}

private class CachedSlotBorder(
    val color: Color,
    val topLeft: Offset,
    val size: Size,
    val cornerRadius: CornerRadius,
    val stroke: Stroke?,
)

private class CachedSlotLabel(
    val textLayoutResult: TextLayoutResult,
    val color: Color,
    val topLeft: Offset,
)

private class CachedMiniPreviewSlot(
    val topLeft: Offset,
    val size: Size,
    val cornerRadius: CornerRadius,
    val fillColor: Color,
    val border: CachedSlotBorder?,
    val label: CachedSlotLabel?,
)

internal class MiniPreviewDrawMetrics(canvasWidth: Float, density: Density) {
    val dayPaddingPx: Float = with(density) { DAY_HORIZONTAL_PADDING_DP.dp.toPx() }
    val innerDayWidth: Float = (canvasWidth / DAYS_COUNT - dayPaddingPx * HALF_FACTOR).coerceAtLeast(0f)
    val columnSpacingPx: Float = with(density) { COLUMN_SPACING_DP.dp.toPx() }
    val slotInsetPx: Float = with(density) { SLOT_HORIZONTAL_INSET_DP.dp.toPx() }
    val verticalGapPx: Float = with(density) { SLOT_VERTICAL_GAP_DP.dp.toPx() }
    val minSlotHeightPx: Float = with(density) { MIN_SLOT_HEIGHT_DP.dp.toPx() }
    val cornerRadiusPx: Float = with(density) { SLOT_CORNER_RADIUS_DP.dp.toPx() }
    val slotCornerRadius: CornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx)
    val minLabelHeightPx: Float = with(density) { MIN_LABEL_HEIGHT_DP.dp.toPx() }
    val highlightStrokePx: Float = with(density) { HIGHLIGHT_BORDER_WIDTH_DP.dp.toPx() }
    val overlapStrokePx: Float = with(density) { OVERLAP_BORDER_WIDTH_DP.dp.toPx() }
    val highlightStroke: Stroke = Stroke(width = highlightStrokePx)
    val overlapStroke: Stroke = Stroke(width = overlapStrokePx)
}

internal data class MiniPreviewSlotRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
)

internal fun computeMiniPreviewSlotBounds(
    slot: MiniPreviewSlotGeometry,
    canvasSize: Size,
    metrics: MiniPreviewDrawMetrics,
    layoutDirection: LayoutDirection,
): MiniPreviewSlotRect {
    val isRtl = layoutDirection == LayoutDirection.Rtl
    val visualDayIndex = if (isRtl) DAYS_COUNT - 1 - slot.dayIndex else slot.dayIndex
    val visualColumnIndex = if (isRtl) slot.columnCount - 1 - slot.columnIndex else slot.columnIndex

    val dayLeft = canvasSize.width * (visualDayIndex.toFloat() / DAYS_COUNT)
    val innerDayLeft = dayLeft + metrics.dayPaddingPx
    val columnWidth =
        ((metrics.innerDayWidth - metrics.columnSpacingPx * (slot.columnCount - 1)) / slot.columnCount).coerceAtLeast(
            0f
        )
    val columnLeft = innerDayLeft + visualColumnIndex * (columnWidth + metrics.columnSpacingPx)

    val rectLeft = (columnLeft + metrics.slotInsetPx).roundToInt().toFloat()
    val rectRight = (columnLeft + columnWidth - metrics.slotInsetPx).roundToInt().toFloat()
    val rectWidth = (rectRight - rectLeft).coerceAtLeast(0f)
    val itemHeightPx = canvasSize.height * slot.heightFraction
    val rectTop = (canvasSize.height * slot.topFraction + metrics.verticalGapPx).roundToInt().toFloat()
    val rectHeight =
        (itemHeightPx - metrics.verticalGapPx * HALF_FACTOR)
            .coerceAtLeast(metrics.minSlotHeightPx)
            .roundToInt()
            .toFloat()

    return MiniPreviewSlotRect(left = rectLeft, top = rectTop, width = rectWidth, height = rectHeight)
}

private fun CacheDrawScope.buildCachedSlot(
    slot: MiniPreviewSlotGeometry,
    metrics: MiniPreviewDrawMetrics,
    labelStyle: TextStyle,
    textMeasurer: TextMeasurer,
): CachedMiniPreviewSlot {
    val rect =
        computeMiniPreviewSlotBounds(
            slot = slot,
            canvasSize = size,
            metrics = metrics,
            layoutDirection = layoutDirection,
        )
    val rectLeft = rect.left
    val rectTop = rect.top
    val rectWidth = rect.width
    val rectHeight = rect.height
    val itemHeightPx = size.height * slot.heightFraction
    val clusterHeightPx = size.height * slot.clusterHeightFraction

    val border =
        slot.borderColor?.let { borderColor ->
            val strokeWidthPx =
                if (slot.borderWidthDp == HIGHLIGHT_BORDER_WIDTH_DP) {
                    metrics.highlightStrokePx
                } else {
                    metrics.overlapStrokePx
                }
            val fillDirectly = strokeWidthPx * HALF_FACTOR >= minOf(rectWidth, rectHeight)
            if (fillDirectly) {
                CachedSlotBorder(
                    color = borderColor,
                    topLeft = Offset(rectLeft, rectTop),
                    size = Size(rectWidth, rectHeight),
                    cornerRadius = metrics.slotCornerRadius,
                    stroke = null,
                )
            } else {
                val halfStroke = strokeWidthPx / HALF_FACTOR
                val innerRadius = (metrics.cornerRadiusPx - halfStroke).coerceAtLeast(0f)
                val stroke =
                    if (slot.borderWidthDp == HIGHLIGHT_BORDER_WIDTH_DP) {
                        metrics.highlightStroke
                    } else {
                        metrics.overlapStroke
                    }
                CachedSlotBorder(
                    color = borderColor,
                    topLeft = Offset(rectLeft + halfStroke, rectTop + halfStroke),
                    size =
                        Size(
                            (rectWidth - strokeWidthPx).coerceAtLeast(0f),
                            (rectHeight - strokeWidthPx).coerceAtLeast(0f),
                        ),
                    cornerRadius = CornerRadius(innerRadius, innerRadius),
                    stroke = stroke,
                )
            }
        }

    val shouldDrawLabel = maxOf(itemHeightPx, clusterHeightPx) >= metrics.minLabelHeightPx
    val label =
        if (shouldDrawLabel && rectWidth >= 1f && rectHeight >= 1f) {
            val textLayoutResult =
                textMeasurer.measure(
                    text = slot.label,
                    style = labelStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    constraints =
                        Constraints(
                            maxWidth = rectWidth.roundToInt().coerceAtLeast(0),
                            maxHeight = rectHeight.roundToInt().coerceAtLeast(0),
                        ),
                    layoutDirection = layoutDirection,
                    density = this,
                )
            CachedSlotLabel(
                textLayoutResult = textLayoutResult,
                color = slot.textColor,
                topLeft =
                    Offset(
                        x = rectLeft + ((rectWidth - textLayoutResult.size.width) / HALF_FACTOR).roundToInt(),
                        y = rectTop + ((rectHeight - textLayoutResult.size.height) / HALF_FACTOR).roundToInt(),
                    ),
            )
        } else {
            null
        }

    return CachedMiniPreviewSlot(
        topLeft = Offset(rectLeft, rectTop),
        size = Size(rectWidth, rectHeight),
        cornerRadius = metrics.slotCornerRadius,
        fillColor = slot.fillColor,
        border = border,
        label = label,
    )
}

private fun CacheDrawScope.buildMiniPreviewDrawResult(
    layout: MiniPreviewLayout,
    labelStyle: TextStyle,
    textMeasurer: TextMeasurer,
): DrawResult {
    if (size.width <= 0f || size.height <= 0f) {
        return onDrawBehind {}
    }

    val gridStrokeWidthPx = GRID_STROKE_WIDTH_DP.dp.toPx()
    val dayDividerColor = Color.LightGray.copy(alpha = DAY_DIVIDER_ALPHA)
    val hourLineColor = Color.LightGray.copy(alpha = HOUR_LINE_ALPHA)
    val halfHourLineColor = Color.LightGray.copy(alpha = HALF_HOUR_LINE_ALPHA)
    val intervalCount = layout.totalMinutes / GRID_STEP_MINUTES

    val metrics = MiniPreviewDrawMetrics(canvasWidth = size.width, density = this)
    val cachedSlots =
        layout.slots.map { slot ->
            buildCachedSlot(
                slot = slot,
                metrics = metrics,
                labelStyle = labelStyle,
                textMeasurer = textMeasurer,
            )
        }

    return onDrawBehind {
        if (size.width <= 0f || size.height <= 0f) return@onDrawBehind
        for (i in 1 until DAYS_COUNT) {
            val x = size.width * (i.toFloat() / DAYS_COUNT)
            drawLine(
                color = dayDividerColor,
                start = Offset(x, 0f),
                end = Offset(x, size.height),
                strokeWidth = gridStrokeWidthPx,
            )
        }

        for (i in 1 until intervalCount) {
            val minuteOffset = i * GRID_STEP_MINUTES
            val y = size.height * (minuteOffset.toFloat() / layout.totalMinutes)
            val lineColor = if (minuteOffset % MINUTES_PER_HOUR == 0) hourLineColor else halfHourLineColor
            drawLine(
                color = lineColor,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = gridStrokeWidthPx,
            )
        }

        for (i in cachedSlots.indices) {
            val item = cachedSlots[i]
            drawRoundRect(
                color = item.fillColor,
                topLeft = item.topLeft,
                size = item.size,
                cornerRadius = item.cornerRadius,
            )
            val border = item.border
            if (border != null) {
                val stroke = border.stroke
                if (stroke == null) {
                    drawRoundRect(
                        color = border.color,
                        topLeft = border.topLeft,
                        size = border.size,
                        cornerRadius = border.cornerRadius,
                    )
                } else {
                    drawRoundRect(
                        color = border.color,
                        topLeft = border.topLeft,
                        size = border.size,
                        cornerRadius = border.cornerRadius,
                        style = stroke,
                    )
                }
            }
            val label = item.label
            if (label != null) {
                clipRect(
                    left = item.topLeft.x,
                    top = item.topLeft.y,
                    right = item.topLeft.x + item.size.width,
                    bottom = item.topLeft.y + item.size.height,
                ) {
                    drawText(
                        textLayoutResult = label.textLayoutResult,
                        color = label.color,
                        topLeft = label.topLeft,
                    )
                }
            }
        }
    }
}

@Composable
fun ScheduleMiniPreview(
    modifier: Modifier = Modifier,
    slots: List<Pair<Subject, ClassSlot>>,
    overlappingSlotIds: Set<Long> = emptySet(),
    highlightedSlotIds: Set<Long> = emptySet(),
    highlightedSlots: Set<Pair<Subject, ClassSlot>> = emptySet(),
    startTime: LocalTime = DAY_START_TIME,
    endTime: LocalTime = DAY_END_TIME,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
) {
    val locale = LocalLocale.current.platformLocale
    val primaryColor = MaterialTheme.colorScheme.primary
    val errorColor = MaterialTheme.colorScheme.error
    val baseLabelStyle = MaterialTheme.typography.labelSmall
    val labelStyle =
        remember(baseLabelStyle) {
            baseLabelStyle.copy(
                fontSize = 5.sp,
                lineHeight = 5.sp,
                fontWeight = FontWeight.Black,
                textAlign = TextAlign.Center,
            )
        }
    val textMeasurer = rememberTextMeasurer()

    val highlightIndex =
        remember(highlightedSlotIds, highlightedSlots) {
            buildHighlightIndex(highlightedSlotIds, highlightedSlots)
        }
    val layout =
        remember(slots, overlappingSlotIds, highlightIndex, startTime, endTime, primaryColor, errorColor) {
            computeMiniPreviewLayout(
                slots = slots,
                colors = MiniPreviewColors(highlightBorderColor = primaryColor, overlapBorderColor = errorColor),
                overlappingSlotIds = overlappingSlotIds,
                highlightIndex = highlightIndex,
                startTime = startTime,
                endTime = endTime,
            )
        }

    Surface(
        modifier = modifier,
        color = containerColor,
        shape = RoundedCornerShape(8.dp),
    ) {
        Column(modifier = Modifier.padding(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth()) {
                MINI_PREVIEW_DAYS.forEach { day ->
                    Text(
                        text = day.getNarrowLabel(locale).uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Spacer(
                modifier =
                    Modifier.fillMaxWidth().weight(1f).drawWithCache {
                        buildMiniPreviewDrawResult(
                            layout = layout,
                            labelStyle = labelStyle,
                            textMeasurer = textMeasurer,
                        )
                    }
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 200)
@Composable
fun ScheduleMiniPreviewPreview() {
    val sub1 = Subject(id = 1, code = "PROG", name = "Programming", color = 0xFF2196F3.toInt(), isActive = true)
    val sub2 = Subject(id = 2, code = "ED", name = "Data Structures", color = 0xFF4CAF50.toInt(), isActive = true)

    val slot1 =
        ClassSlot(
            id = 101,
            subjectId = 1,
            dayOfWeek = DayOfWeek.MONDAY,
            startTime = LocalTime.of(9, 0),
            endTime = LocalTime.of(11, 0),
        )
    val slot2 =
        ClassSlot(
            id = 102,
            subjectId = 2,
            dayOfWeek = DayOfWeek.TUESDAY,
            startTime = LocalTime.of(11, 0),
            endTime = LocalTime.of(13, 0),
        )

    com.marcoslorcar.clementime.ui.theme.ClemenTimeTheme(dynamicColor = false) {
        ScheduleMiniPreview(
            slots = listOf(Pair(sub1, slot1), Pair(sub2, slot2)),
            highlightedSlotIds = setOf(102L),
            modifier = Modifier.fillMaxSize(),
        )
    }
}
