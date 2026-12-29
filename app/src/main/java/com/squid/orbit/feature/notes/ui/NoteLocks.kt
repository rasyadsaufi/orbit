package com.squid.orbit.feature.notes.ui

import android.content.Context
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.squid.orbit.feature.money.privacy.*
import com.squid.orbit.feature.money.ui.components.MoneyTheme
import com.squid.orbit.feature.notes.data.Channel
import com.squid.orbit.feature.notes.domain.descendantIdsOf

internal fun lockIds(context: Context) = context.getSharedPreferences("notes_workspace", 0)
    .getStringSet("locked", emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

internal fun protectedIds(channels: List<Channel>, locks: Set<Long>): Set<Long> =
    locks.flatMapTo(mutableSetOf()) { descendantIdsOf(channels, it) + it }

@Composable
internal fun NotesPin(onCancel: () -> Unit, success: () -> Unit) {
    MoneyTheme(tracker = true) {
        val enabled = moneyPrivacyState().enabled
        val action = remember { if (enabled) PrivacyAction.NOTES else PrivacyAction.ENABLE }
        key(action) {
            PrivacyPinDialog(action, onVerified = success, onDismiss = onCancel)
        }
    }
}

@Composable
internal fun OnNotesStop(clear: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val current by rememberUpdatedState(clear)
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) current()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

@Composable
internal fun NotesAccess(required: Boolean, cancel: () -> Unit, content: @Composable () -> Unit) {
    var verified by remember(required) { mutableStateOf(false) }
    OnNotesStop { verified = false }
    if (!required || verified) content()
    else NotesPin(cancel) { verified = true }
}
