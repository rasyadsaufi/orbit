package com.squid.orbit.feature.notes.ui.events

import com.squid.orbit.feature.notes.ui.components.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.notes.ui.components.NotesBackground
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import com.squid.orbit.feature.notes.ui.components.NotesInk
import com.squid.orbit.feature.notes.ui.components.notesActionFill
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.data.Event
import com.squid.orbit.feature.notes.domain.formatCompletedWhen
import com.squid.orbit.feature.notes.domain.formatEventTime
import com.squid.orbit.feature.notes.ui.components.NotesEmptyState
import com.squid.orbit.feature.notes.ui.components.NotesIconButton
import com.squid.orbit.feature.notes.ui.components.NotesSectionLabel
import com.squid.orbit.feature.notes.ui.components.NotesTinyLabel
import java.time.LocalDate

/**
 * Everything with a date on it, in three lists.
 *
 * ## There is no calendar here, and that is the design
 *
 * A month grid answers "what does September look like". This screen answers
 * "what is next, what did I miss, what have I done" — which is the question a
 * person actually opens their phone to ask, and which a grid answers badly
 * because it spends most of its pixels on the twenty-six days nothing is
 * happening.
 *
 * So: three sections, cards in a column, nothing coloured in by date. It belongs
 * to Notes rather than to a calendar app, and it should read like the rest of
 * Notes — the same surfaces, the same periwinkle, the same quiet type.
 *
 * ## The tick is the only control
 *
 * One tap target per card for completion, and the card itself opens the detail.
 * No trailing row of icons, no swipe actions, no overflow menu: everything else
 * an event can have done to it lives one tap deeper, where there is room to
 * label it and to ask before deleting.
 */
@Composable
fun EventsScreen(
    viewModel: EventsViewModel,
    onBack: () -> Unit,
    onNewEvent: () -> Unit,
    onOpenEvent: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()
    val notice by viewModel.notice.collectAsState()

    LaunchedEffect(notice) {
        if (notice != null) {
            kotlinx.coroutines.delay(3_000L)
            viewModel.dismissNotice()
        }
    }

    NotesBackground {
        Column(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NotesIconButton(
                    icon = Icons.Rounded.ArrowBack,
                    contentDescription = "Back to notes",
                    onClick = onBack,
                )
                Spacer(Modifier.width(spacing.md))
                Text(
                    text = "PERSONAL PLANNER",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                NotesIconButton(
                    icon = Icons.Rounded.Add,
                    contentDescription = "New event",
                    onClick = onNewEvent,
                    tint = NotesInk,
                    background = notesActionFill(),
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = spacing.gutter,
                    end = spacing.gutter,
                    top = spacing.md,
                    bottom = 48.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                item(key = "planner-summary") { PlannerSummary(state) }
                if (state.ready && state.isEmpty) {
                    item {
                        NotesEmptyState(
                            icon = Icons.Rounded.Event,
                            title = "No upcoming events",
                            message = "Add an event to your planner.",
                            actionLabel = "New event",
                            onAction = onNewEvent,
                        )
                    }
                }
                eventSection(
                    title = "Upcoming",
                    events = state.sections.upcoming,
                    state = state,
                    baseIndex = 0,
                    onToggle = { viewModel.setCompleted(it.id, true) },
                    onOpen = onOpenEvent,
                )
                eventSection(
                    title = "Past",
                    events = state.sections.past,
                    state = state,
                    baseIndex = state.sections.upcoming.size,
                    onToggle = { viewModel.setCompleted(it.id, true) },
                    onOpen = onOpenEvent,
                )
                eventSection(
                    title = "Completed",
                    events = state.sections.completed,
                    state = state,
                    baseIndex = state.sections.upcoming.size + state.sections.past.size,
                    onToggle = { viewModel.setCompleted(it.id, false) },
                    onOpen = onOpenEvent,
                )
            }
        }

        val current = notice
        if (current != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(top = 72.dp, start = spacing.lg, end = spacing.lg),
            ) {
                Text(
                    text = current.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (current.isError) colors.expense else colors.textPrimary,
                    modifier = Modifier
                        .background(colors.surfaceElevated, MaterialTheme.shapes.medium)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }
}

/**
 * One titled run of cards.
 *
 * An extension on `LazyListScope` rather than a composable, so the cards are
 * real list items — a section that returned a `Column` would build every card in
 * it whether or not any of them were on screen.
 */
private fun LazyListScope.eventSection(
    title: String,
    events: List<Event>,
    state: EventsState,
    baseIndex: Int,
    onToggle: (Event) -> Unit,
    onOpen: (Long) -> Unit,
) {
    if (events.isEmpty()) return

    item(key = "header-$title") {
        Column {
            Spacer(Modifier.height(10.dp))
            NotesSectionLabel(text = "$title · ${events.size}")
            Spacer(Modifier.height(6.dp))
        }
    }
    itemsIndexed(items = events, key = { _, event -> event.id }) { index, event ->
        EventCard(
            event = event,
            today = state.today,
            channelName = state.channelNameOf(event.channelId),
            onToggle = { onToggle(event) },
            onOpen = { onOpen(event.id) },
            // The stagger continues across sections rather than restarting, so
            // the screen settles as one list instead of three.
            modifier = Modifier.entrance(baseIndex + index),
        )
    }
}

/**
 * One event.
 *
 * Title, when, where, which channel — in that order, because that is the order
 * the questions arrive in. Everything below the title is secondary type, so the
 * column scans as a list of names with detail available rather than as a wall of
 * equal-weight lines.
 *
 * A completed card is dimmed and struck through rather than hidden or moved to
 * the bottom of its own section: it is a record, and a record you cannot read is
 * not one. The strike is on the title only — striking a date would make it hard
 * to read for no gain.
 */
@Composable
private fun EventCard(
    event: Event,
    today: LocalDate,
    channelName: String?,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val done = event.completed

    val shape = RoundedCornerShape(10.dp)
    val date = LocalDate.ofEpochDay(event.eventDate)
    Row(
        modifier = modifier.fillMaxWidth().widthIn(max = spacing.contentMaxWidth)
            .noteFrame()
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            Modifier.clip(RoundedCornerShape(7.dp))
                .background(if (colors.isDark) colors.surfaceElevated else notesActionFill())
                .padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val badgeInk = if (colors.isDark) colors.textPrimary else NotesInk
            Text(date.format(DateTimeFormatter.ofPattern("MMM", Locale.getDefault())),
                style = MaterialTheme.typography.labelSmall, color = badgeInk)
            Text(date.dayOfMonth.toString(), style = MaterialTheme.typography.titleLarge, color = badgeInk)
            Text(date.format(DateTimeFormatter.ofPattern("EEE", Locale.getDefault())),
                style = MaterialTheme.typography.labelSmall, color = badgeInk)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = event.title,
                style = MaterialTheme.typography.titleSmall,
                color = if (done) colors.textSecondary else colors.textPrimary,
                textDecoration = if (done) TextDecoration.LineThrough else null,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(Modifier.height(3.dp))
            Text(
                text = event.eventTime?.let { formatEventTime(it) } ?: "All day",
                style = MaterialTheme.typography.bodySmall,
                color = if (done) colors.textTertiary else colors.notes,
            )

            if (event.hasLocation) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Place,
                        contentDescription = null,
                        tint = colors.textTertiary,
                        modifier = Modifier.size(13.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = event.location.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (channelName != null || done) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (channelName != null) {
                        Icon(
                            imageVector = Icons.Rounded.Tag,
                            contentDescription = null,
                            tint = colors.textTertiary,
                            modifier = Modifier.size(12.dp),
                        )
                        Spacer(Modifier.width(3.dp))
                        NotesTinyLabel(text = channelName)
                    }
                    if (channelName != null && done) {
                        Spacer(Modifier.width(8.dp))
                    }
                    if (done) {
                        NotesTinyLabel(
                            text = formatCompletedWhen(event.completedAt, today),
                            tint = colors.notes.copy(alpha = 0.75f),
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = NoteFill(),
                    role = Role.Checkbox,
                    onClick = onToggle,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (done) {
                    Icons.Rounded.CheckCircle
                } else {
                    Icons.Rounded.RadioButtonUnchecked
                },
                contentDescription = if (done) {
                    "Mark ${event.title} as not completed"
                } else {
                    "Mark ${event.title} as completed"
                },
                tint = if (done) colors.notes else colors.textTertiary,
                modifier = Modifier.size(22.dp),
            )
        }

    }
}


@Composable
private fun PlannerSummary(state: EventsState) {
    val colors = OrbitTheme.colors
    val shape = RoundedCornerShape(10.dp)
    val day = state.today.toEpochDay()
    val sections = state.sections
    val completed = sections.completed.count { it.eventDate == day }
    val total = completed + sections.upcoming.count { it.eventDate == day } +
        sections.past.count { it.eventDate == day }
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text("Events.", style = MaterialTheme.typography.headlineMedium, color = colors.textPrimary)
        Text(state.today.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.getDefault())),
            style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        Column(
            Modifier.fillMaxWidth().noteFrame(com.squid.orbit.feature.notes.ui.components.NotesLavender).padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("UP NEXT", style = MaterialTheme.typography.labelMedium, color = NotesInk)
                Icon(Icons.Rounded.Event, contentDescription = null, tint = NotesInk)
            }
            Text(if (state.ready) sections.upcoming.size.toString() else "—",
                style = MaterialTheme.typography.headlineMedium, color = NotesInk)
            Text("Upcoming events", style = MaterialTheme.typography.bodySmall, color = NotesInk)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Today's progress", style = MaterialTheme.typography.bodySmall, color = NotesInk)
                Text("$completed/$total", style = MaterialTheme.typography.labelLarge, color = NotesInk)
            }
            LinearProgressIndicator(
                progress = { if (total == 0) 0f else completed.toFloat() / total },
                modifier = Modifier.fillMaxWidth().height(5.dp),
                color = NotesInk,
                trackColor = NotesInk.copy(alpha = 0.20f),
            )
        }
    }
}
