package com.squid.orbit.feature.notes.ui.events

import com.squid.orbit.feature.notes.ui.components.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.notes.ui.components.NotesBackground
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.domain.EventTitleMaxLength
import com.squid.orbit.feature.notes.domain.channelPathLabel
import com.squid.orbit.feature.notes.domain.formatEventDay
import com.squid.orbit.feature.notes.domain.formatEventTime
import com.squid.orbit.feature.notes.domain.isStorableEventTitle
import com.squid.orbit.feature.notes.domain.minutesOf
import com.squid.orbit.feature.notes.ui.components.NotesButton
import com.squid.orbit.feature.notes.ui.components.NotesConfirmSheet
import com.squid.orbit.feature.notes.ui.components.NotesGhostButton
import com.squid.orbit.feature.notes.ui.components.NotesIconButton
import com.squid.orbit.feature.notes.ui.components.NotesSectionLabel
import com.squid.orbit.feature.notes.ui.components.NotesSheetFrame
import com.squid.orbit.feature.notes.ui.components.NotesSheetHandle
import com.squid.orbit.feature.notes.ui.components.NotesTextField
import java.time.LocalDate
import java.time.LocalTime

/**
 * One event, being written or being changed.
 *
 * The same screen does both, because the difference between them is a nullable
 * id and one button. Two screens would be two layouts to keep in step and two
 * places to forget the delete confirmation.
 *
 * ## What is required, and what is not
 *
 * A title and a date. That is all. The time, the place, the note and the channel
 * are each a row that says what it would be if you filled it in, and each can be
 * cleared again afterwards — which matters more than it sounds, because an
 * optional field you cannot empty is not optional.
 *
 * ## Completion is not part of saving
 *
 * "Mark completed" acts immediately and on its own, rather than being a checkbox
 * that takes effect when you press Save. Ticking something off is a different
 * intention from editing it, and a form that could quietly do the first while
 * doing the second would make the record of what you actually attended
 * untrustworthy.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventEditorScreen(
    viewModel: EventsViewModel,
    eventId: Long?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()

    var loaded by remember(eventId) { mutableStateOf(eventId == null) }
    var missing by remember(eventId) { mutableStateOf(false) }

    var title by remember(eventId) { mutableStateOf("") }
    var date by remember(eventId) { mutableStateOf(LocalDate.now()) }
    var time by remember(eventId) { mutableStateOf<LocalTime?>(null) }
    var location by remember(eventId) { mutableStateOf("") }
    var details by remember(eventId) { mutableStateOf("") }
    var channelId by remember(eventId) { mutableStateOf<Long?>(null) }
    var completed by remember(eventId) { mutableStateOf(false) }

    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var showChannelSheet by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    /*
     * Loaded once per id rather than collected. The form is the user's working
     * copy: re-reading the row while they are typing in it would overwrite what
     * they had written every time anything else in the database changed.
     */
    LaunchedEffect(eventId) {
        if (eventId == null) return@LaunchedEffect
        val stored = viewModel.eventById(eventId)
        if (stored == null) {
            missing = true
            loaded = true
            return@LaunchedEffect
        }
        title = stored.title
        date = LocalDate.ofEpochDay(stored.eventDate)
        time = stored.eventTime?.let { LocalTime.of(it / 60, it % 60) }
        location = stored.location.orEmpty()
        details = stored.details.orEmpty()
        channelId = stored.channelId
        completed = stored.completed
        loaded = true
    }

    // An event deleted from under this screen — or an id that never existed —
    // leaves rather than showing an empty form pretending to be it.
    LaunchedEffect(missing) {
        if (missing) onBack()
    }

    val canSave = isStorableEventTitle(title)
    val channelName = channelId?.let { id -> state.channels.firstOrNull { it.id == id }?.name }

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
                    contentDescription = "Back",
                    onClick = onBack,
                )
                Spacer(Modifier.width(spacing.md))
                Text(
                    text = if (eventId == null) "New event" else "Event",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
            }

            if (!loaded) return@Column

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.gutter)
                    .padding(bottom = 40.dp)
                    .widthIn(max = spacing.contentMaxWidth),
            ) {
                NotesSectionLabel(text = "PERSONAL PLANNER")
                Spacer(Modifier.height(spacing.md))
                NotesSectionLabel(text = "What")
                Spacer(Modifier.height(spacing.sm))
                NotesTextField(
                    value = title,
                    onValueChange = { title = it.take(EventTitleMaxLength) },
                    placeholder = "SPNB Interview",
                )

                Spacer(Modifier.height(spacing.xl))
                NotesSectionLabel(text = "When")
                Spacer(Modifier.height(spacing.sm))
                EditorRow(
                    icon = Icons.Rounded.Event,
                    label = "Date",
                    value = formatEventDay(date.toEpochDay(), state.today),
                    onClick = { showDatePicker = true },
                )
                Spacer(Modifier.height(spacing.sm))
                EditorRow(
                    icon = Icons.Rounded.Schedule,
                    label = "Time",
                    value = time?.let { formatEventTime(minutesOf(it)) },
                    placeholder = "All day",
                    onClick = { showTimePicker = true },
                    onClear = if (time != null) {
                        { time = null }
                    } else {
                        null
                    },
                )

                Spacer(Modifier.height(spacing.xl))
                NotesSectionLabel(text = "Details")
                Spacer(Modifier.height(spacing.sm))
                NotesTextField(
                    value = location,
                    onValueChange = { location = it },
                    placeholder = "Location",
                    leadingIcon = Icons.Rounded.Place,
                )
                Spacer(Modifier.height(spacing.sm))
                NotesTextField(
                    value = details,
                    onValueChange = { details = it },
                    placeholder = "Anything worth remembering",
                    singleLine = false,
                    minHeight = 96,
                    maxHeight = 200,
                )
                Spacer(Modifier.height(spacing.sm))
                EditorRow(
                    icon = Icons.Rounded.Tag,
                    label = "Channel",
                    value = channelName,
                    placeholder = "No channel",
                    onClick = { showChannelSheet = true },
                    onClear = if (channelId != null) {
                        { channelId = null }
                    } else {
                        null
                    },
                )

                Spacer(Modifier.height(spacing.xxl))
                NotesButton(
                    text = if (eventId == null) "Save event" else "Save changes",
                    onClick = {
                        viewModel.save(
                            eventId = eventId,
                            title = title,
                            eventDate = date.toEpochDay(),
                            eventTime = time?.let(::minutesOf),
                            location = location,
                            details = details,
                            channelId = channelId,
                        ) { saved -> if (saved) onBack() }
                    },
                    enabled = canSave,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (eventId != null) {
                    Spacer(Modifier.height(spacing.md))
                    NotesGhostButton(
                        text = if (completed) "Mark as not completed" else "Mark completed",
                        onClick = {
                            completed = !completed
                            viewModel.setCompleted(eventId, completed)
                        },
                        leadingIcon = if (completed) {
                            Icons.Rounded.RadioButtonUnchecked
                        } else {
                            Icons.Rounded.CheckCircle
                        },
                        tint = colors.notes,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(spacing.md))
                    NotesGhostButton(
                        text = "Delete event",
                        onClick = { confirmDelete = true },
                        leadingIcon = Icons.Rounded.Delete,
                        tint = colors.expense,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
            }
        }
    }

    if (showDatePicker) {
        NotesDatePickerDialog(
            initial = date,
            onDismiss = { showDatePicker = false },
            onPick = { date = it },
        )
    }

    if (showTimePicker) {
        NotesTimePickerDialog(
            initial = time ?: LocalTime.of(9, 0),
            onDismiss = { showTimePicker = false },
            onPick = { time = it },
        )
    }

    if (showChannelSheet) {
        ModalBottomSheet(
            onDismissRequest = { showChannelSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { NotesSheetHandle() },
        ) {
            NotesSheetFrame(
                title = "File this event",
                supporting = "Optional. An event with no channel still appears on the " +
                    "Events screen.",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    ChannelOption(
                        label = "No channel",
                        selected = channelId == null,
                        onClick = {
                            channelId = null
                            showChannelSheet = false
                        },
                    )
                    state.channels.forEach { channel ->
                        ChannelOption(
                            label = channelPathLabel(state.channels, channel.id),
                            selected = channelId == channel.id,
                            onClick = {
                                channelId = channel.id
                                showChannelSheet = false
                            },
                        )
                    }
                }
            }
        }
    }

    if (confirmDelete && eventId != null) {
        ModalBottomSheet(
            onDismissRequest = { confirmDelete = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { NotesSheetHandle() },
        ) {
            NotesConfirmSheet(
                title = "Delete this event?",
                message = "\"${title.ifBlank { "This event" }}\" will be removed. " +
                    "This cannot be undone.",
                confirmText = "Delete event",
                onConfirm = {
                    confirmDelete = false
                    viewModel.delete(eventId) { onBack() }
                },
                onCancel = { confirmDelete = false },
            )
        }
    }
}

/**
 * A row that looks like a field and behaves like a button.
 *
 * Used for the three values that are picked rather than typed. It carries its
 * own clear affordance, because the alternative — a long press, or a picker with
 * a "none" option buried in it — is how an optional field becomes permanent by
 * accident.
 */
@Composable
private fun EditorRow(
    icon: ImageVector,
    label: String,
    value: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Not set",
    onClear: (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    val shape = RoundedCornerShape(8.dp)
    val filled = !value.isNullOrBlank()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceElevated)
            .border(2.dp, colors.hairlineStrong, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)
            .heightIn(min = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.textTertiary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = value?.takeIf { it.isNotBlank() } ?: placeholder,
                style = MaterialTheme.typography.bodyLarge,
                color = if (filled) colors.textPrimary else colors.textTertiary,
            )
        }
        if (onClear != null) {
            NotesIconButton(
                icon = Icons.Rounded.Close,
                contentDescription = "Clear $label",
                onClick = onClear,
                size = 32,
                background = Color.Transparent,
            )
        }
    }
}

@Composable
private fun ChannelOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = OrbitTheme.colors
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) colors.notes.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (selected) {
                Icons.Rounded.CheckCircle
            } else {
                Icons.Rounded.RadioButtonUnchecked
            },
            contentDescription = null,
            tint = if (selected) colors.notes else colors.textTertiary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) colors.textPrimary else colors.textSecondary,
        )
    }
}

