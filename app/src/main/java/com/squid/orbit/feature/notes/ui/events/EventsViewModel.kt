package com.squid.orbit.feature.notes.ui.events

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.squid.orbit.feature.notes.data.Channel
import com.squid.orbit.feature.notes.data.Event
import com.squid.orbit.feature.notes.data.NotesRepository
import com.squid.orbit.feature.notes.domain.EventSections
import com.squid.orbit.feature.notes.domain.groupEvents
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The Events screen's state, and the clock it is judged against.
 *
 * ## Why the time is state
 *
 * Which section an event is in is a function of *now*, and now moves. Leave the
 * screen open across 9:30 and an appointment has to cross from Upcoming to Past
 * on its own; leave it open across midnight and every relative date label —
 * "Tomorrow", "Today" — is quietly wrong until something else happens to
 * recompose.
 *
 * So the current moment is held here and re-read on a slow tick, and it is read
 * **once per emission** and handed to the grouping and the formatting together.
 * A screen that called `LocalDateTime.now()` at each card would be reading a
 * different clock per row, which is invisible except at exactly the boundary
 * where it matters.
 *
 * A minute is the resolution; a sweep every thirty seconds keeps the worst-case
 * lag under that without being a timer worth noticing.
 *
 * The ticks are nearly free downstream: [EventsState] and everything in it are
 * value types, and a `StateFlow` drops a value equal to the one it already
 * holds. So a tick that moves nothing between sections emits nothing and
 * recomposes nothing; only the tick that actually crosses a boundary reaches the
 * screen.
 */
@Immutable
data class EventsState(
    val ready: Boolean = false,
    val sections: EventSections = EventSections(),
    val channels: List<Channel> = emptyList(),
    val today: LocalDate = LocalDate.now(),
) {
    val isEmpty: Boolean get() = sections.isEmpty

    fun channelNameOf(id: Long?): String? =
        id?.let { channelId -> channels.firstOrNull { it.id == channelId }?.name }
}

/** One line of feedback, matching the Notes module's existing notice. */
@Immutable
data class EventsNotice(val message: String, val isError: Boolean = false)

class EventsViewModel(private val repo: NotesRepository) : ViewModel() {

    private val now = MutableStateFlow(LocalDateTime.now())

    private val _notice = MutableStateFlow<EventsNotice?>(null)
    val notice: StateFlow<EventsNotice?> = _notice.asStateFlow()

    init {
        viewModelScope.launch {
            while (true) {
                delay(TickMillis)
                now.value = LocalDateTime.now()
            }
        }
    }

    val state: StateFlow<EventsState> = combine(
        repo.events,
        repo.channels,
        now,
    ) { events, channels, moment ->
        EventsState(
            ready = true,
            sections = groupEvents(events, moment),
            channels = channels.filterNot { it.isFolder },
            today = moment.toLocalDate(),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = EventsState(),
    )

    /** The event behind an editor route, or null when creating a new one. */
    suspend fun eventById(eventId: Long): Event? = repo.eventById(eventId)

    fun setCompleted(eventId: Long, completed: Boolean) {
        viewModelScope.launch {
            repo.setEventCompleted(eventId, completed)
        }
    }

    /**
     * Creates or updates, depending on whether there is an id.
     *
     * One entry point rather than two, because the editor screen is one screen
     * and the difference between "new" and "existing" is a nullable argument it
     * already holds.
     */
    fun save(
        eventId: Long?,
        title: String,
        eventDate: Long,
        eventTime: Int?,
        location: String?,
        details: String?,
        channelId: Long?,
        onSaved: (Boolean) -> Unit = {},
    ) {
        viewModelScope.launch {
            val ok = if (eventId == null) {
                repo.createEvent(
                    title = title,
                    eventDate = eventDate,
                    eventTime = eventTime,
                    location = location,
                    details = details,
                    channelId = channelId,
                ) != null
            } else {
                repo.updateEvent(
                    eventId = eventId,
                    title = title,
                    eventDate = eventDate,
                    eventTime = eventTime,
                    location = location,
                    details = details,
                    channelId = channelId,
                )
            }
            if (!ok) _notice.value = EventsNotice("An event needs a title.", isError = true)
            onSaved(ok)
        }
    }

    fun delete(eventId: Long, onDeleted: () -> Unit = {}) {
        viewModelScope.launch {
            repo.deleteEvent(eventId)
            onDeleted()
        }
    }

    fun dismissNotice() {
        _notice.value = null
    }

    class Factory(private val repo: NotesRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(EventsViewModel::class.java)) {
                "Unknown ViewModel: ${modelClass.name}"
            }
            return EventsViewModel(repo) as T
        }
    }

    private companion object {
        const val TickMillis = 30_000L
    }
}
