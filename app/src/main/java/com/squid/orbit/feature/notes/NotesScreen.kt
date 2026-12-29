package com.squid.orbit.feature.notes

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.first
import com.squid.orbit.feature.notes.ui.WorkspaceAction
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavOptions
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.compose.animation.AnimatedContentScope
import androidx.navigation.NamedNavArgument
import com.squid.orbit.feature.notes.ui.components.NotesTheme
import androidx.navigation.compose.navigation
import androidx.navigation.navArgument
import com.squid.orbit.feature.notes.data.NotesGraph
import com.squid.orbit.feature.notes.ui.NotesHomeScreen
import com.squid.orbit.feature.notes.ui.NotesViewModel
import com.squid.orbit.feature.notes.ui.events.EventEditorScreen
import com.squid.orbit.feature.notes.ui.events.EventsScreen
import com.squid.orbit.feature.notes.ui.events.EventsViewModel
import com.squid.orbit.feature.notes.ui.media.MediaViewerScreen
import com.squid.orbit.feature.notes.ui.media.VideoPlayerScreen
import com.squid.orbit.feature.notes.ui.pdf.PdfWorkspaceScreen
import com.squid.orbit.feature.notes.ui.search.NotesSearchScreen

/**
 * The Notes module's public surface.
 *
 * To the rest of the app, Notes is one destination: `OrbitNavHost` calls
 * [notesScreen] and knows nothing about what is inside — the same contract Money
 * and Gym have.
 *
 * ## What is a route and what is not
 *
 * The channel tree is **not** a route. It is a drawer on a phone and a panel on a
 * tablet, and both are the same screen — making it a destination would mean
 * navigating sideways every time you switched channel, and would break the
 * two-pane layout entirely.
 *
 * What *is* a route is anything that covers the whole screen and has its own back
 * behaviour: search, the media viewer, the video player, and the events list and
 * its editor.
 *
 * ## Why the ViewModel is scoped to the graph
 *
 * One [NotesViewModel] against the graph's back-stack entry, so the media viewer
 * and the search screen read the same state the feed does — and so the composer's
 * in-progress attachments survive a trip into the viewer and back.
 */
const val NotesRoute = "notes"

private const val HomeRoute = "notes/home?compose={compose}"
private const val TimelineRoute = "notes/channel/{channelId}?action={action}"
private const val SearchRoute = "notes/search?channelId={channelId}"
private const val MediaViewerRoute = "notes/media/{noteId}?index={index}"
private const val VideoRoute = "notes/video/{attachmentId}"
private const val PdfRoute = "notes/pdf/{attachmentId}"
private const val EventsRoute = "notes/events"
private const val EventEditorRoute = "notes/events/edit?eventId={eventId}"

private const val ArgChannelId = "channelId"
private const val ArgNoteId = "noteId"
private const val ArgIndex = "index"
private const val ArgAttachmentId = "attachmentId"
private const val ArgEventId = "eventId"

/** Sentinel for "no channel scope" — a Bundle has no nullable Long. */
private const val NoChannel = -1L

/** The same trick for "this is a new event, not an existing one". */
private const val NewEvent = -1L

fun NavController.navigateToNotes(navOptions: NavOptions? = null) {
    navigate(NotesRoute, navOptions)
}

fun NavController.navigateToNoteComposer() {
    navigate("notes/home?compose=true") { launchSingleTop = true }
}

fun NavGraphBuilder.notesScreen(
    navController: NavHostController,
    onExitNotes: () -> Unit,
    onAskOrbit: () -> Unit,
) {
    navigation(route = NotesRoute, startDestination = HomeRoute) {

        val back: () -> Unit = { navController.popBackStack() }

        fun openTimeline(channelId: Long, action: WorkspaceAction? = null) {
            if (action == null && navController.currentDestination?.route == TimelineRoute &&
                navController.currentBackStackEntry?.arguments?.getLong(ArgChannelId) == channelId
            ) return
            navController.navigate("notes/channel/$channelId?action=${action?.name.orEmpty()}") {
                if (navController.currentDestination?.route == TimelineRoute) {
                    popUpTo(TimelineRoute) { inclusive = true }
                }
                launchSingleTop = true
            }
        }

        notesDestination(
            route = HomeRoute,
            arguments = listOf(navArgument("compose") { type = NavType.BoolType; defaultValue = false }),
        ) { entry ->
            NotesHomeScreen(
                eventsViewModel = entry.eventsViewModel(navController),
                composeOnOpen = entry.arguments?.getBoolean("compose") == true,
                viewModel = entry.notesViewModel(navController),
                onExitNotes = onExitNotes,
                onOpenTimeline = ::openTimeline,
                onOpenSearch = { navController.navigate("notes/search?channelId=$NoChannel") },
                onOpenEvents = { navController.navigate(EventsRoute) },
                onNewEvent = { navController.navigate("notes/events/edit?eventId=$NewEvent") },
                onOpenAttachment = { _, _ -> },
                onOpenDocument = {},
                onAskOrbit = onAskOrbit,
            )
        }

        notesDestination(
            route = TimelineRoute,
            arguments = listOf(
                navArgument(ArgChannelId) { type = NavType.LongType },
                navArgument("action") { defaultValue = "" },
            ),
        ) { entry ->
            val action = WorkspaceAction.entries.firstOrNull { it.name == entry.arguments?.getString("action") }
            NotesHomeScreen(
                eventsViewModel = entry.eventsViewModel(navController),
                timelineChannelId = entry.arguments?.getLong(ArgChannelId),
                timelineAction = action,
                viewModel = entry.notesViewModel(navController),
                onExitNotes = back,
                onOpenTimeline = ::openTimeline,
                onOpenSearch = { channelId ->
                    navController.navigate("notes/search?channelId=${channelId ?: NoChannel}")
                },
                onOpenAttachment = { noteId, index -> navController.navigate("notes/media/$noteId?index=$index") },
                onOpenDocument = { navController.navigate("notes/pdf/$it") },
                onOpenEvents = { navController.navigate(EventsRoute) },
                onNewEvent = { navController.navigate("notes/events/edit?eventId=$NewEvent") },
                onAskOrbit = onAskOrbit,
            )
        }

        notesDestination(route = EventsRoute) { entry ->
            EventsScreen(
                viewModel = entry.eventsViewModel(navController),
                onBack = back,
                onNewEvent = { navController.navigate("notes/events/edit?eventId=$NewEvent") },
                onOpenEvent = { id -> navController.navigate("notes/events/edit?eventId=$id") },
            )
        }

        notesDestination(
            route = EventEditorRoute,
            arguments = listOf(
                navArgument(ArgEventId) {
                    type = NavType.LongType
                    defaultValue = NewEvent
                },
            ),
        ) { entry ->
            EventEditorScreen(
                viewModel = entry.eventsViewModel(navController),
                eventId = entry.arguments
                    ?.getLong(ArgEventId, NewEvent)
                    ?.takeIf { it != NewEvent },
                onBack = back,
            )
        }

        notesDestination(
            route = SearchRoute,
            arguments = listOf(
                navArgument(ArgChannelId) {
                    type = NavType.LongType
                    defaultValue = NoChannel
                },
            ),
        ) { entry ->
            val viewModel = entry.notesViewModel(navController)
            val scope = entry.arguments
                ?.getLong(ArgChannelId, NoChannel)
                ?.takeIf { it != NoChannel }

            NotesSearchScreen(
                viewModel = viewModel,
                scopeChannelId = scope,
                onBack = {
                    viewModel.clearSearch()
                    back()
                },
                onOpenChannel = { channelId ->
                    viewModel.clearSearch()
                    back()
                    openTimeline(channelId)
                },
                onOpenNote = { channelId, noteId ->
                    // The feed scrolls to it and highlights it; see NotesViewModel.
                    viewModel.openNote(channelId, noteId)
                    viewModel.clearSearch()
                    back()
                    openTimeline(channelId)
                },
                onOpenEvent = { eventId ->
                    viewModel.clearSearch()
                    navController.navigate("notes/events/edit?eventId=$eventId")
                },
            )
        }

        notesDestination(
            route = MediaViewerRoute,
            arguments = listOf(
                navArgument(ArgNoteId) { type = NavType.LongType },
                navArgument(ArgIndex) {
                    type = NavType.IntType
                    defaultValue = 0
                },
            ),
        ) { entry ->
            MediaViewerScreen(
                viewModel = entry.notesViewModel(navController),
                noteId = entry.arguments?.getLong(ArgNoteId) ?: 0L,
                initialIndex = entry.arguments?.getInt(ArgIndex) ?: 0,
                onBack = back,
                onPlayVideo = { attachmentId ->
                    navController.navigate("notes/video/$attachmentId")
                },
            )
        }

        notesDestination(
            route = VideoRoute,
            arguments = listOf(navArgument(ArgAttachmentId) { type = NavType.LongType }),
        ) { entry ->
            VideoPlayerScreen(
                viewModel = entry.notesViewModel(navController),
                attachmentId = entry.arguments?.getLong(ArgAttachmentId) ?: 0L,
                onBack = back,
            )
        }

        /*
         * The PDF workspace.
         *
         * Its own destination rather than a sheet over the feed, because it is
         * a full-screen tool with its own gestures: a bottom sheet would put a
         * drag-to-dismiss handle directly in the path of a stylus stroke, and
         * the system back gesture needs to mean "leave the document" rather
         * than "close a sheet".
         *
         * It takes its own view model, scoped to this entry, so the annotations
         * and undo history for one document are released when the document is
         * left rather than living for as long as Notes is open.
         */
        notesDestination(
            route = PdfRoute,
            arguments = listOf(navArgument(ArgAttachmentId) { type = NavType.LongType }),
        ) { entry ->
            PdfWorkspaceScreen(
                attachmentId = entry.arguments?.getLong(ArgAttachmentId) ?: 0L,
                onBack = back,
            )
        }
    }
}

/**
 * Resolves the one [NotesViewModel] shared by the whole module, scoped to the
 * Notes graph's back-stack entry so it is cleared when you leave Notes entirely —
 * which is also when an abandoned draft's copied files are cleaned up.
 */
@Composable
private fun NavBackStackEntry.notesViewModel(navController: NavHostController): NotesViewModel {
    val graphEntry = remember(this) { navController.getBackStackEntry(NotesRoute) }
    val context = LocalContext.current.applicationContext
    val factory = remember(context) { NotesViewModel.Factory(NotesGraph.repository(context), context.getSharedPreferences("notes_workspace", 0)) }
    return viewModel(viewModelStoreOwner = graphEntry, factory = factory)
}

/**
 * The events half of the module, scoped to the same graph entry.
 *
 * A second ViewModel rather than more state on [NotesViewModel], because the two
 * share a repository and nothing else: the events screen does not care which
 * channel is selected, and the feed does not care what time it is. What they do
 * share is a lifetime — one instance across the list and the editor, so opening
 * an event and coming back does not rebuild the list from scratch.
 */
@Composable
private fun NavBackStackEntry.eventsViewModel(navController: NavHostController): EventsViewModel {
    val graphEntry = remember(this) { navController.getBackStackEntry(NotesRoute) }
    val context = LocalContext.current.applicationContext
    val factory = remember(context) { EventsViewModel.Factory(NotesGraph.repository(context)) }
    return viewModel(viewModelStoreOwner = graphEntry, factory = factory)
}

private fun NavGraphBuilder.notesDestination(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) {
    composable(route = route, arguments = arguments) { entry ->
        val scope = this
        val back = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
        NotesTheme {
            val context = LocalContext.current
            val locks = com.squid.orbit.feature.notes.ui.lockIds(context)
            val required = if (locks.isEmpty() || route == HomeRoute || route == TimelineRoute) false
            else androidx.compose.runtime.produceState<Boolean?>(null, entry, locks) {
                val repo = NotesGraph.repository(context)
                val channels = repo.channels.first()
                val protected = com.squid.orbit.feature.notes.ui.protectedIds(channels, locks)
                val args = entry.arguments
                value = when (route) {
                    MediaViewerRoute, VideoRoute, PdfRoute -> {
                        val note = if (route == MediaViewerRoute) args?.getLong(ArgNoteId)
                            else repo.attachmentById(args?.getLong(ArgAttachmentId) ?: 0L)?.noteId
                        val owner = note?.let { repo.ownerChannel(it) }
                        owner == null || owner in protected
                    }
                    EventsRoute, EventEditorRoute -> repo.events.first().any { it.channelId in protected }
                    SearchRoute -> {
                        val root = args?.getLong(ArgChannelId) ?: NoChannel
                        root == NoChannel || root in protected ||
                            com.squid.orbit.feature.notes.domain.descendantIdsOf(channels, root).any { it in protected }
                    }
                    else -> true
                }
            }.value
            if (required != null) com.squid.orbit.feature.notes.ui.NotesAccess(
                required,
                { back?.onBackPressed() },
            ) { scope.content(entry) }
        }
    }
}
