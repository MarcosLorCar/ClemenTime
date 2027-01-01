package com.marcoslorcar.clementime.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.cardColor
import com.marcoslorcar.clementime.ui.theme.contrastingTextColor
import com.marcoslorcar.clementime.utils.DAY_END_TIME
import com.marcoslorcar.clementime.utils.DAY_START_TIME
import com.marcoslorcar.clementime.utils.TimelineCluster
import com.marcoslorcar.clementime.utils.groupSlotsIntoClusters
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

private val MINUTE_HEIGHT: Dp = 1.4.dp

private val TIME_LABEL_WIDTH: Dp = 56.dp
private val TIMELINE_END_PADDING: Dp = 8.dp
private val TOP_TIMELINE_PADDING: Dp = 8.dp
private val BOTTOM_TIMELINE_PADDING: Dp = 16.dp

private val DIVIDER_THICKNESS: Dp = 1.dp
private val SLOT_GAP: Dp = 3.dp

private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val DEFAULT_TIME_PROVIDER: () -> LocalTime = LocalTime::now

@Composable
fun ScheduleTimeline(
    modifier: Modifier = Modifier,
    clusters: List<TimelineCluster>,
    startTime: LocalTime = DAY_START_TIME,
    endTime: LocalTime = DAY_END_TIME,
    showNowLine: Boolean = false,
    nowLineStyle: String = "discrete",
    dayOfWeek: DayOfWeek? = null,
    scrollToNowTrigger: Long = 0L,
    highContrastEnabled: Boolean = false,
    highlightSlotId: Long? = null,
    onNearNowChanged: (Boolean) -> Unit = {},
    onClickSubject: (Long, Long) -> Unit,
    onLongClickSubject: (Long, Long) -> Unit = { _, _ -> },
    currentTimeProvider: () -> LocalTime = DEFAULT_TIME_PROVIDER,
) {
    val scrollState = rememberScrollState()
    val density = LocalDensity.current

    val totalMinutes = Duration.between(startTime, endTime).toMinutes().toInt().coerceAtLeast(1)
    val totalHeight = MINUTE_HEIGHT * totalMinutes

    val isToday = dayOfWeek == java.time.LocalDate.now().dayOfWeek

    var viewportHeightPx by remember { mutableIntStateOf(0) }
    var hasAutoScrolled by remember { mutableStateOf(false) }
    // The highlight id this timeline has already scrolled for, so one request scrolls once
    // regardless of how many times the effect's other keys settle.
    var lastHighlightScrolledId by remember { mutableStateOf<Long?>(null) }

    val isNearNowState =
        remember(showNowLine, startTime, endTime, isToday, density, currentTimeProvider) {
            derivedStateOf {
                if (!showNowLine || viewportHeightPx == 0 || !isToday) {
                    false
                } else {
                    val now = currentTimeProvider()
                    if (now !in startTime..endTime) {
                        false
                    } else {
                        val nowMinutes = Duration.between(startTime, now).toMinutes().toInt()
                        val nowLinePosPx =
                            with(density) { (MINUTE_HEIGHT * nowMinutes).toPx() + TOP_TIMELINE_PADDING.toPx() }
                        val centeredPosPx = nowLinePosPx - (viewportHeightPx / 2)
                        val diff = abs(scrollState.value - centeredPosPx)

                        diff < (viewportHeightPx * 0.15f) // 15% threshold for better feel
                    }
                }
            }
        }

    val currentOnNearNowChanged by rememberUpdatedState(onNearNowChanged)
    LaunchedEffect(isNearNowState) {
        snapshotFlow { isNearNowState.value }
            .collect { nearNow ->
                currentOnNearNowChanged(nearNow)
            }
    }

    // Function to perform the scroll to now
    val scrollToNow = suspend {
        val now = currentTimeProvider()
        if (now in startTime..endTime && viewportHeightPx > 0) {
            val nowMinutes = Duration.between(startTime, now).toMinutes().toInt()
            val nowLinePosPx = with(density) { (MINUTE_HEIGHT * nowMinutes).toPx() + TOP_TIMELINE_PADDING.toPx() }
            val targetPx = (nowLinePosPx - (viewportHeightPx / 2)).toInt().coerceAtLeast(0)
            scrollState.animateScrollTo(targetPx)
        }
    }

    // Reset auto-scroll flag when day or settings change
    LaunchedEffect(dayOfWeek, showNowLine, startTime, endTime) {
        hasAutoScrolled = false
    }

    // Handle external scroll trigger (FAB)
    LaunchedEffect(scrollToNowTrigger) {
        if (scrollToNowTrigger > 0 && isToday) {
            scrollToNow()
        }
    }

    // Scrolling to a highlighted slot is its own effect, latched on the id it last scrolled for.
    // Previously it shared the auto-scroll effect below and bypassed the hasAutoScrolled guard, so
    // any key change during the highlight window (viewportHeightPx and clusters both settle late)
    // launched another animateScrollTo on top of the one still running - the visible loop.
    // Instant scrollTo, not animated: this is a direct "take me there" request, and an animation
    // in flight is one more thing that can be interrupted or fought over.
    LaunchedEffect(highlightSlotId, clusters, viewportHeightPx) {
        val id = highlightSlotId
        if (id == null) {
            lastHighlightScrolledId = null
            return@LaunchedEffect
        }
        if (lastHighlightScrolledId == id) return@LaunchedEffect
        if (viewportHeightPx == 0) return@LaunchedEffect

        val targetSlot = clusters.flatMap { it.items }.find { it.second.id == id }?.second ?: return@LaunchedEffect

        // Wait until the content is actually measured. scrollTo clamps to maxValue, so running
        // before layout silently scrolled to 0 and then latched - the "I have to scroll manually
        // first" symptom, where the content was scrollable all along.
        snapshotFlow { scrollState.maxValue }.first { it > 0 }

        val startMinutes = Duration.between(startTime, targetSlot.startTime).toMinutes().toInt()
        val slotTopPx = with(density) { ((MINUTE_HEIGHT * startMinutes) + TOP_TIMELINE_PADDING).toPx() }
        val targetPx = (slotTopPx - (viewportHeightPx / 2)).toInt().coerceAtLeast(0)

        scrollState.scrollTo(targetPx)
        lastHighlightScrolledId = id
        hasAutoScrolled = true
    }

    LaunchedEffect(clusters, showNowLine, isToday, viewportHeightPx, startTime, endTime) {
        if (viewportHeightPx == 0) return@LaunchedEffect
        if (hasAutoScrolled) return@LaunchedEffect
        // Never fight an explicit highlight; the effect above owns the scroll position then.
        if (highlightSlotId != null) return@LaunchedEffect

        val isWithinTimeRange = currentTimeProvider() in startTime..endTime
        if (showNowLine && isToday && isWithinTimeRange) {
            scrollToNow()
            hasAutoScrolled = true
        } else if (!isToday || !showNowLine) {
            val firstClass = clusters.minByOrNull { it.startTime }
            if (firstClass != null) {
                val startMinutes = Duration.between(startTime, firstClass.startTime).toMinutes().toInt()
                val targetMinutes = (startMinutes - 30).coerceAtLeast(0)
                val targetPx = with(density) { ((MINUTE_HEIGHT * targetMinutes) + TOP_TIMELINE_PADDING).toPx() }.toInt()
                scrollState.animateScrollTo(targetPx)
                hasAutoScrolled = true
            } else if (!isToday) {
                scrollState.scrollTo(0)
                hasAutoScrolled = true
            }
        }
    }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    viewportHeightPx = coords.size.height
                }
                .verticalScroll(scrollState)
                .padding(top = TOP_TIMELINE_PADDING, bottom = BOTTOM_TIMELINE_PADDING)
    ) {
        HourGridBackground(
            totalHeight = totalHeight,
            startTime = startTime,
            endTime = endTime,
        )

        Box(
            modifier =
                Modifier.padding(start = TIME_LABEL_WIDTH, end = TIMELINE_END_PADDING)
                    .fillMaxWidth()
                    .height(totalHeight)
        ) {
            if (clusters.isEmpty()) {
                val text =
                    if (isToday) {
                        stringResource(R.string.empty_schedule_today)
                    } else {
                        val locale = LocalLocale.current.platformLocale
                        val dayName = dayOfWeek?.getDisplayName(TextStyle.FULL, locale).orEmpty()
                        stringResource(R.string.empty_schedule_day, dayName)
                    }
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
                )
            }

            val minuteHeightPx = with(density) { MINUTE_HEIGHT.toPx() }
            val gapPx = with(density) { SLOT_GAP.toPx() }.roundToInt()
            val dividerThicknessPx = with(density) { DIVIDER_THICKNESS.toPx() }.roundToInt()

            clusters.forEach { cluster ->
                val startOffsetMinutes = Duration.between(startTime, cluster.startTime).toMinutes().toInt()
                val endOffsetMinutes = Duration.between(startTime, cluster.endTime).toMinutes().toInt()

                val startLinePx = (minuteHeightPx * startOffsetMinutes).roundToInt()
                val endLinePx = (minuteHeightPx * endOffsetMinutes).roundToInt()

                // Account for line stroke width at top start line
                val topOffsetPx = startLinePx + dividerThicknessPx + gapPx

                // End card exactly gapPx before bottom line's top edge
                val bottomLimitPx = endLinePx - gapPx
                val clusterHeightPx = (bottomLimitPx - topOffsetPx).coerceAtLeast(0)

                val clusterHeightDp = with(density) { clusterHeightPx.toDp() }

                Row(
                    modifier =
                        Modifier.offset { IntOffset(x = 0, y = topOffsetPx) }
                            .fillMaxWidth()
                            .height(clusterHeightDp)
                            .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    cluster.columns.forEach { columnItems ->
                        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            columnItems.forEach { (subject, slot) ->
                                val itemStartMinutes =
                                    Duration.between(cluster.startTime, slot.startTime).toMinutes().toInt()
                                val itemDurationMinutes =
                                    Duration.between(slot.startTime, slot.endTime).toMinutes().toInt()

                                val itemTopOffsetPx = (minuteHeightPx * itemStartMinutes).roundToInt()
                                val itemHeightPx =
                                    ((minuteHeightPx * itemDurationMinutes).roundToInt() - gapPx * 2).coerceAtLeast(0)

                                ClassSlotRow(
                                    modifier =
                                        Modifier.offset { IntOffset(x = 0, y = itemTopOffsetPx) }
                                            .height(with(density) { itemHeightPx.toDp() }),
                                    subject = subject,
                                    slot = slot,
                                    itemHeightPx = itemHeightPx,
                                    highContrastEnabled = highContrastEnabled,
                                    isHighlighted = slot.id == highlightSlotId,
                                    onClickSubject = { onClickSubject(subject.id, slot.id) },
                                    onLongClickSubject = { onLongClickSubject(subject.id, slot.id) },
                                    isSingle = cluster.items.size == 1,
                                )
                            }
                        }
                    }
                }
            }

            if (showNowLine && isToday) {
                NowLineOverlay(
                    modifier = Modifier.fillMaxWidth(),
                    currentTimeProvider = currentTimeProvider,
                    startTime = startTime,
                    endTime = endTime,
                    style = nowLineStyle,
                )
            }
        }
    }
}

@Composable
private fun NowLineOverlay(
    modifier: Modifier = Modifier,
    currentTimeProvider: () -> LocalTime,
    startTime: LocalTime,
    endTime: LocalTime,
    style: String,
) {
    val isWithinTimeRange by
        remember(startTime, endTime, currentTimeProvider) {
            derivedStateOf { currentTimeProvider() in startTime..endTime }
        }
    if (isWithinTimeRange) {
        NowLine(
            modifier = modifier,
            currentTimeProvider = currentTimeProvider,
            startTime = startTime,
            style = style,
        )
    }
}

@Composable
private fun NowLine(
    modifier: Modifier = Modifier,
    currentTimeProvider: () -> LocalTime,
    startTime: LocalTime,
    style: String,
) {
    val lineColor = if (style == "obvious") Color.Red else MaterialTheme.colorScheme.primary
    val lineThickness = if (style == "obvious") 2.dp else 1.dp
    val circleSize = if (style == "obvious") 8.dp else 6.dp

    Box(
        modifier =
            modifier.offset {
                val nowMinutes = Duration.between(startTime, currentTimeProvider()).toMinutes().toInt()
                val yOffsetPx = (MINUTE_HEIGHT * nowMinutes).toPx()
                IntOffset(0, yOffsetPx.roundToInt())
            }
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(circleSize)) {
            val circleRadiusPx = (circleSize / 2).toPx()
            val thicknessPx = lineThickness.toPx()

            // Draw circle indicator at the start
            drawCircle(
                color = lineColor,
                radius = circleRadiusPx,
                center = Offset(0f, 0f),
            )

            // Draw line
            drawLine(
                color = lineColor,
                start = Offset(circleRadiusPx, 0f),
                end = Offset(size.width, 0f),
                strokeWidth = thicknessPx,
            )
        }
    }
}

@Composable
fun ClassSlotRow(
    modifier: Modifier = Modifier,
    subject: Subject,
    slot: ClassSlot,
    itemHeightPx: Int,
    highContrastEnabled: Boolean = false,
    isHighlighted: Boolean = false,
    onClickSubject: () -> Unit,
    onLongClickSubject: () -> Unit = {},
    isSingle: Boolean = true,
) {
    val density = LocalDensity.current
    val safeHeightPx = itemHeightPx.coerceAtLeast(0)
    val maxHeight = with(density) { safeHeightPx.toDp() }
    val compact = maxHeight < 52.dp
    val verticalInset =
        when {
            compact -> 0.dp
            maxHeight < 90.dp -> 2.dp
            else -> 6.dp
        }
    val titleStyle =
        when {
            compact -> MaterialTheme.typography.bodySmall
            isSingle && maxHeight >= 100.dp -> MaterialTheme.typography.titleLarge
            else -> MaterialTheme.typography.titleMedium
        }.copy(lineBreak = LineBreak.Heading)
    val detailStyle = MaterialTheme.typography.bodySmall
    val professor = slot.professor?.trim()?.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.prof_prefix, it) }
    val codeAndGroup = listOfNotNull(subject.code, slot.labGroupName).filter { it.isNotBlank() }.joinToString(" • ")
    val layout =
        with(density) {
            classCardLayout(
                availablePx = safeHeightPx - 2 * verticalInset.roundToPx(),
                titleLinePx = titleStyle.lineHeight.roundToPx(),
                detailLinePx = detailStyle.lineHeight.roundToPx(),
                hasCode = codeAndGroup.isNotEmpty(),
                hasProfessor = professor != null,
            )
        }

    val baseColor = subject.cardColor
    val cardBgColor =
        if (highContrastEnabled) {
            baseColor.copy(alpha = 0.95f)
        } else {
            baseColor
        }

    val contentColor =
        if (highContrastEnabled) {
            baseColor.contrastingTextColor()
        } else {
            MaterialTheme.colorScheme.onSurface
        }

    val secondaryContentColor =
        if (highContrastEnabled) {
            contentColor.copy(alpha = 0.7f)
        } else {
            MaterialTheme.colorScheme.secondary
        }

    Card(
        modifier =
            modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .alpha(if (slot.isIgnored) 0.45f else 1f)
                .combinedClickable(
                    onClick = onClickSubject,
                    onLongClick = onLongClickSubject,
                ),
        border = if (isHighlighted) BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary) else null,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = cardBgColor,
            contentColor = contentColor,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = verticalInset),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(end = if (slot.isIgnored) 22.dp else 0.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (slot.entryType == EntryType.LAB) {
                            Surface(
                                color = contentColor.copy(alpha = 0.15f),
                                shape = MaterialTheme.shapes.extraSmall,
                            ) {
                                Text(
                                    text = stringResource(R.string.schedule_lab_badge),
                                    modifier =
                                        Modifier.padding(horizontal = 4.dp, vertical = if (compact) 0.dp else 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentColor,
                                    maxLines = 1,
                                )
                            }
                        }
                        Text(
                            text = subject.name,
                            modifier = Modifier.weight(1f),
                            style = titleStyle,
                            overflow = TextOverflow.Ellipsis,
                            maxLines = layout.titleLines,
                            color = contentColor,
                        )
                    }

                    Column {
                        if (layout.detailLines >= 2) {
                            val metadata =
                                if (layout.detailLines == 2) {
                                    listOfNotNull(codeAndGroup.takeIf { it.isNotBlank() }, professor)
                                        .joinToString(" • ")
                                } else {
                                    codeAndGroup
                                }
                            ClassDetailLine(metadata, contentColor)
                        }
                        if (layout.detailLines == 3 && professor != null) {
                            ClassDetailLine(professor, contentColor)
                        }
                        if (layout.detailLines >= 1) {
                            val timeRange =
                                listOfNotNull(
                                        "${slot.startTime.format(TIME_FORMATTER)} - ${slot.endTime.format(TIME_FORMATTER)}",
                                        slot.classroom?.takeIf { it.isNotBlank() },
                                    )
                                    .joinToString(" • ")
                            ClassDetailLine(timeRange, secondaryContentColor)
                        }
                    }
                }

                if (slot.isIgnored) {
                    Icon(
                        imageVector = Icons.Default.EventBusy,
                        contentDescription = stringResource(R.string.content_description_ignored),
                        tint = contentColor.copy(alpha = 0.6f),
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ClassDetailLine(text: String, color: Color) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = color,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}

private data class MeasuredHourGridTick(
    val lineTopOffsetPx: Int,
    val textLayoutResult: TextLayoutResult,
)

@Composable
private fun HourGridBackground(
    totalHeight: Dp,
    startTime: LocalTime = DAY_START_TIME,
    endTime: LocalTime = DAY_END_TIME,
    minuteHeight: Dp = MINUTE_HEIGHT,
) {
    val ticks = remember(startTime, endTime) { buildHourGridTicks(startTime, endTime) }
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val labelStyle = MaterialTheme.typography.labelSmall
    val textMeasurer = rememberTextMeasurer()

    Spacer(
        modifier =
            Modifier.fillMaxWidth().height(totalHeight).drawWithCache {
                val minuteHeightPx = minuteHeight.toPx()
                val dividerThicknessPx = DIVIDER_THICKNESS.toPx()
                val timeLabelWidthPx = TIME_LABEL_WIDTH.toPx()
                val timelineEndPaddingPx = TIMELINE_END_PADDING.toPx()
                val labelStartPaddingPx = 8.dp.toPx()
                val labelEndPaddingPx = 4.dp.toPx()
                val labelYOffsetPx = (-6).dp.roundToPx()
                val maxLabelWidthPx =
                    (timeLabelWidthPx - labelStartPaddingPx - labelEndPaddingPx).roundToInt().coerceAtLeast(0)
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val dividerStartX = if (isRtl) timelineEndPaddingPx else timeLabelWidthPx
                val dividerEndX =
                    (if (isRtl) size.width - timeLabelWidthPx else size.width - timelineEndPaddingPx).coerceAtLeast(
                        dividerStartX
                    )

                val measuredTicks = ticks.map { tick ->
                    MeasuredHourGridTick(
                        lineTopOffsetPx = (minuteHeightPx * tick.minutesFromStart).roundToInt(),
                        textLayoutResult =
                            textMeasurer.measure(
                                text = tick.label,
                                style = labelStyle,
                                overflow = TextOverflow.Clip,
                                softWrap = false,
                                maxLines = 1,
                                constraints = Constraints(maxWidth = maxLabelWidthPx),
                                layoutDirection = layoutDirection,
                                density = this,
                            ),
                    )
                }

                onDrawBehind {
                    if (size.width <= 0f) return@onDrawBehind
                    measuredTicks.forEach { measured ->
                        val lineCenterY = measured.lineTopOffsetPx + dividerThicknessPx / 2f
                        drawLine(
                            color = dividerColor,
                            start = Offset(dividerStartX, lineCenterY),
                            end = Offset(dividerEndX, lineCenterY),
                            strokeWidth = dividerThicknessPx,
                        )
                        val labelX =
                            if (isRtl) {
                                size.width - labelStartPaddingPx - measured.textLayoutResult.size.width
                            } else {
                                labelStartPaddingPx
                            }
                        drawText(
                            textLayoutResult = measured.textLayoutResult,
                            color = labelColor,
                            topLeft = Offset(x = labelX, y = (measured.lineTopOffsetPx + labelYOffsetPx).toFloat()),
                        )
                    }
                }
            }
    )
}

@Preview(showBackground = true, widthDp = 400, heightDp = 700)
@Composable
fun ScheduleTimelineClusterPreview() {
    val subject =
        Subject(
            id = 1,
            code = "PROG",
            name = "Programming",
            color = 0xFF2196F3.toInt(),
            isActive = true,
        )

    val slots =
        listOf(
            // Slot 1: 09:00 - 10:30 (Theory)
            Pair(
                subject,
                ClassSlot(
                    id = 1,
                    subjectId = 1,
                    dayOfWeek = DayOfWeek.MONDAY,
                    startTime = LocalTime.of(9, 0),
                    endTime = LocalTime.of(10, 30),
                ),
            ),
            // Slot 2: 09:00 - 10:30 (Lab)
            Pair(
                subject,
                ClassSlot(
                    id = 2,
                    subjectId = 1,
                    dayOfWeek = DayOfWeek.MONDAY,
                    startTime = LocalTime.of(9, 0),
                    endTime = LocalTime.of(10, 30),
                    entryType = EntryType.LAB,
                    labGroupName = "L1",
                ),
            ),
            // Slot 3: 10:30 - 12:00 (Theory)
            Pair(
                subject,
                ClassSlot(
                    id = 3,
                    subjectId = 1,
                    dayOfWeek = DayOfWeek.MONDAY,
                    startTime = LocalTime.of(10, 30),
                    endTime = LocalTime.of(12, 0),
                ),
            ),
            // Slot 4: 10:30 - 12:00 (Lab)
            Pair(
                subject,
                ClassSlot(
                    id = 4,
                    subjectId = 1,
                    dayOfWeek = DayOfWeek.MONDAY,
                    startTime = LocalTime.of(10, 30),
                    endTime = LocalTime.of(12, 0),
                    entryType = EntryType.LAB,
                    labGroupName = "L2",
                ),
            ),
            // Slot 5: 09:00 - 12:00 (Overlapping all others)
            Pair(
                subject,
                ClassSlot(
                    id = 5,
                    subjectId = 1,
                    dayOfWeek = DayOfWeek.MONDAY,
                    startTime = LocalTime.of(9, 0),
                    endTime = LocalTime.of(12, 0),
                    classroom = "Main Hall",
                ),
            ),
        )

    val clusters = groupSlotsIntoClusters(slots)

    MaterialTheme {
        ScheduleTimeline(
            clusters = clusters,
            onClickSubject = { _, _ -> },
        )
    }
}
