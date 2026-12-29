package com.squid.orbit.feature.money.privacy

import com.squid.orbit.feature.money.ui.components.LocalTracker
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.outlined.Fingerprint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.CancellationSignal
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.compose.ui.window.DialogProperties
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.ui.components.MoneyBackground
import com.squid.orbit.feature.money.ui.components.MoneyTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun moneyPrivacyState(): PrivacyState =
    LocalMoneyPrivacy.current?.state?.collectAsState()?.value ?: PrivacyState()

@Composable
internal fun BalancePrivacyEye(tint: androidx.compose.ui.graphics.Color) {
    val privacy = LocalMoneyPrivacy.current
    val current = moneyPrivacyState()
    val scope = rememberCoroutineScope()
    var prompt by remember { mutableStateOf(false) }
    IconButton(onClick = {
        if (current.enabled && current.hidden) prompt = true
        else scope.launch { runCatching { privacy?.toggle() } }
    }) {
        Icon(
            if (current.hidden) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
            if (current.hidden) "Show balances" else "Hide balances",
            tint = tint,
        )
    }
    if (prompt) MoneyTheme(tracker = LocalTracker.current) {
        PrivacyPinDialog(PrivacyAction.REVEAL, onDismiss = { prompt = false })
    }
}

@Composable
internal fun MoneyPrivacyGate(onBack: (() -> Unit)? = null, content: @Composable () -> Unit) {
    if (!moneyPrivacyState().hidden) {
        content()
    } else {
        HiddenAmounts(onBack = onBack)
    }
}

@Composable
internal fun HiddenAmounts(onBack: (() -> Unit)? = null) {
    val colors = OrbitTheme.colors
    MoneyBackground {
        onBack?.let {
            IconButton(it, Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.statusBars)) {
                Icon(Icons.Rounded.ArrowBack, "Back", tint = colors.textPrimary)
            }
        }
        Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Financial amounts are hidden", color = colors.textPrimary, style = MaterialTheme.typography.titleLarge)
            BalancePrivacyEye(colors.textPrimary)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HiddenMoneySheet(onDismiss: () -> Unit) {
    MoneyTheme(tracker = LocalTracker.current) {
        ModalBottomSheet(onDismissRequest = onDismiss) {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Financial amounts are hidden")
                BalancePrivacyEye(MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
internal fun MoneyPrivacySettings(onBack: () -> Unit) {
    val state = moneyPrivacyState()
    val activity = LocalContext.current.activity()
    var action by remember { mutableStateOf<PrivacyAction?>(null) }
    var selected by remember { mutableStateOf(AutoLock.IMMEDIATE) }
    var timeMenu by remember { mutableStateOf(false) }
    val colors = OrbitTheme.colors
    MoneyBackground {
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (LocalTracker.current) com.squid.orbit.feature.money.ui.components.TrackerTopBar(onBack, title = "Settings")
            else IconButton(onBack) { Icon(Icons.Rounded.ArrowBack, "Back", tint = colors.textPrimary) }
            Text("Privacy & Security", fontWeight = androidx.compose.ui.text.font.FontWeight.Black, style = MaterialTheme.typography.headlineMedium, color = colors.textPrimary)
            com.squid.orbit.feature.money.ui.components.MoneySurface(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        if (state.enabled) "PIN protection is enabled" else "PIN protection is off",
                        color = colors.textSecondary,
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Balance Privacy Lock", Modifier.weight(1f), color = colors.textPrimary)
                        Switch(state.enabled, { action = if (state.enabled) PrivacyAction.DISABLE else PrivacyAction.ENABLE })
                    }
                    com.squid.orbit.feature.money.ui.components.MoneyButton(
                        text = if (state.enabled) "Change privacy PIN" else "Create privacy PIN",
                        accent = com.squid.orbit.feature.money.ui.components.TuckYellow,
                        onClick = { action = if (state.enabled) PrivacyAction.CHANGE else PrivacyAction.ENABLE },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Use this PIN to lock folders and chats from the Notes menu.", color = colors.textSecondary)
                }
            }
            com.squid.orbit.feature.money.ui.components.MoneySurface(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Biometric unlock", Modifier.weight(1f), color = colors.textPrimary)
                        Switch(
                            state.biometric, { action = PrivacyAction.BIOMETRIC },
                            enabled = state.enabled && (state.biometric || activity?.let(MoneyBiometrics::available) == true),
                        )
                    }
                    Box {
                        OutlinedButton({ timeMenu = true }, modifier = Modifier.fillMaxWidth(), enabled = state.enabled) {
                            Text("Auto-lock · ${state.autoLock.label}")
                            val turn by animateFloatAsState(if (timeMenu) 180f else 0f, label = "menuArrow")
                            if (LocalTracker.current) Text(" ▾", Modifier.graphicsLayer { rotationZ = turn })
                        }
                        DropdownMenu(expanded = timeMenu, onDismissRequest = { timeMenu = false }) {
                            AutoLock.entries.forEach { timeout ->
                                DropdownMenuItem(text = {
                                    var visible by remember { mutableStateOf(false) }
                                    LaunchedEffect(Unit) { visible = true }
                                    val reveal by animateFloatAsState(if (visible) 1f else 0f,
                                        tween(200, delayMillis = 35 * timeout.ordinal), label = "menuItem")
                                    Text(timeout.label, if (!LocalTracker.current) Modifier else Modifier.graphicsLayer {
                                        alpha = reveal
                                        translationY = -7.dp.toPx() * (1f - reveal)
                                    })
                                }, onClick = {
                                    selected = timeout
                                    timeMenu = false
                                    action = PrivacyAction.TIMEOUT
                                })
                            }
                        }
                    }
                }
            }
            Text("Keep your privacy PIN somewhere safe. PIN recovery is unavailable.", color = colors.textSecondary)
        }
    }
    action?.let { PrivacyPinDialog(it, timeout = selected, onDismiss = { action = null }) }
}

@Composable
internal fun PrivacyPinDialog(action: PrivacyAction, onVerified: (() -> Unit)? = null, timeout: AutoLock = AutoLock.IMMEDIATE, onDismiss: () -> Unit) {
    val privacy = LocalMoneyPrivacy.current ?: return
    val current = moneyPrivacyState()
    val scope = rememberCoroutineScope()
    val activity = LocalContext.current.activity()
    var pin by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val signal = remember { CancellationSignal() }
    DisposableEffect(Unit) { onDispose { signal.cancel() } }
    LaunchedEffect(current.cooldownUntil) {
        now = System.currentTimeMillis()
        while (now < current.cooldownUntil) {
            delay(250)
            now = System.currentTimeMillis()
        }
    }
    val cooling = now < current.cooldownUntil
    val setup = action == PrivacyAction.ENABLE || action == PrivacyAction.CHANGE
    val biometricAction: (() -> Unit)? = if (action == PrivacyAction.REVEAL && current.biometric &&
        activity?.let(MoneyBiometrics::available) == true) {
        {
            val ticket = privacy.biometricTicket()
            busy = true
            MoneyBiometrics.authenticate(activity, signal) { ok, message ->
                scope.launch {
                    if (ok && privacy.biometricSuccess(ticket)) onDismiss()
                    else {
                        busy = false
                        error = message
                    }
                }
            }
        }
    } else null
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        icon = { Icon(Icons.Rounded.Lock, null) },
        title = { Text(when (action) {
            PrivacyAction.NOTES -> "Unlock Notes"
            PrivacyAction.REVEAL -> "Unlock balances"
            PrivacyAction.ENABLE -> "Create privacy PIN"
            PrivacyAction.CHANGE -> "Change privacy PIN"
            else -> "Confirm privacy setting"
        }) },
        text = {
            Column(modifier = if (LocalTracker.current) Modifier.verticalScroll(rememberScrollState()) else Modifier,
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (LocalTracker.current) {
                    val changing = action == PrivacyAction.CHANGE
                    val field = when {
                        pin.length < 6 || !setup -> 0
                        changing && replacement.length < 6 -> 1
                        else -> 2
                    }
                    val digits = when (field) { 0 -> pin; 1 -> replacement; else -> confirmation }
                    Text(when {
                        field == 2 -> "Confirm new PIN"
                        field == 1 || action == PrivacyAction.ENABLE -> "New six-digit PIN"
                        else -> "Current PIN"
                    })
                    key(field) {
                        TrackerKeypad(digits.length, !busy && !cooling, field > 0, biometricAction, { digit ->
                            if (digits.length < 6) when (field) {
                                0 -> pin += digit
                                1 -> replacement += digit
                                else -> confirmation += digit
                            }
                        }, {
                            when {
                                field == 2 && confirmation.isNotEmpty() -> confirmation = confirmation.dropLast(1)
                                changing && field > 0 && replacement.isNotEmpty() -> replacement = replacement.dropLast(1)
                                else -> pin = pin.dropLast(1)
                            }
                        })
                    }
                } else if (action == PrivacyAction.REVEAL) {
                    PinKeypad(length = pin.length, enabled = !busy && !cooling,
                        onDigit = { if (pin.length < 6) pin += it },
                        onBackspace = { pin = pin.dropLast(1) })
                } else {
                    PinField(if (action == PrivacyAction.ENABLE) "New six-digit PIN" else "Current PIN", pin, !busy && !cooling) { pin = it }
                }
                if (!LocalTracker.current && action == PrivacyAction.CHANGE) PinField("New six-digit PIN", replacement, !busy && !cooling) { replacement = it }
                if (!LocalTracker.current && setup) PinField("Confirm new PIN", confirmation, !busy && !cooling) { confirmation = it }
                if (cooling) Text("Try again in ${(current.cooldownUntil - now + 999) / 1000}s.")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (!LocalTracker.current && biometricAction != null) {
                    TextButton(enabled = !busy && !cooling, onClick = biometricAction) { Text("Use biometrics") }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && !cooling && pin.length == 6 && (!setup ||
                (confirmation.length == 6 && (action != PrivacyAction.CHANGE || replacement.length == 6))),
                onClick = {
                    if (setup && confirmation != (if (action == PrivacyAction.ENABLE) pin else replacement)) {
                        error = "The new PINs do not match."
                        return@TextButton
                    }
                    val entered = pin.toCharArray()
                    val newPin = if (action == PrivacyAction.CHANGE) replacement.toCharArray() else null
                    pin = ""
                    replacement = ""
                    confirmation = ""
                    busy = true
                    scope.launch {
                        try {
                            val failure = privacy.authenticate(action, entered, newPin, timeout)
                            if (failure == null) (onVerified ?: onDismiss)() else error = failure
                        } finally {
                            entered.fill('\u0000')
                            newPin?.fill('\u0000')
                            busy = false
                        }
                    }
                }) { Text(if (action == PrivacyAction.REVEAL) "Unlock" else "Confirm") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PinKeypad(length: Int, enabled: Boolean, onDigit: (String) -> Unit, onBackspace: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(List(6) { if (it < length) "●" else "○" }.joinToString("  "),
            style = MaterialTheme.typography.titleMedium)
        listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("", "0", "⌫"))
            .forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { key ->
                        if (key.isEmpty()) {
                            Spacer(Modifier.weight(1f))
                        } else {
                            TextButton(
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                enabled = enabled,
                                onClick = { if (key == "⌫") onBackspace() else onDigit(key) },
                            ) { Text(if (key == "⌫") "Delete" else key) }
                        }
                    }
                }
            }
    }
}

@Composable
private fun PinField(label: String, value: String, enabled: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, { next -> onChange(next.filter { it in '0'..'9' }.take(6)) },
        label = { Text(label) }, singleLine = true, enabled = enabled,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
    )
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

@Composable
private fun TrackerKeypad(length: Int, enabled: Boolean, previous: Boolean,
    biometric: (() -> Unit)?, digit: (String) -> Unit, delete: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.Center) {
        repeat(6) { i ->
            val scale by animateFloatAsState(if (i < length) 1.12f else .85f,
                androidx.compose.animation.core.spring(dampingRatio = .42f), label = "dot")
            Box(Modifier.padding(horizontal = 6.dp).size(14.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .background(when { length == 6 -> Color(0xFF168754); i < length -> ink
                    else -> Color.Transparent }, CircleShape)
                .border(1.dp, ink.copy(alpha = .25f), CircleShape))
        }
    }
    listOf("123", "456", "789", " 0⌫").forEach { keys ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            keys.forEach { key ->
                if (key == ' ') {
                    IconButton(onClick = { biometric?.invoke() }, enabled = enabled && biometric != null,
                        modifier = Modifier.size(56.dp)) {
                        Icon(Icons.Outlined.Fingerprint, "Use biometrics")
                    }
                } else {
                    val source = remember { MutableInteractionSource() }
                    val down by source.collectIsPressedAsState()
                    val scale by animateFloatAsState(if (down) .9f else 1f, tween(140), label = "key")
                    IconButton(onClick = { if (key == '⌫') delete() else digit(key.toString()) },
                        enabled = enabled && (key != '⌫' || length > 0 || previous),
                        interactionSource = source,
                        modifier = Modifier.size(56.dp).graphicsLayer { scaleX = scale; scaleY = scale }
                            .border(1.dp, ink.copy(alpha = .18f), CircleShape)) {
                        Text(key.toString(), fontSize = 23.sp)
                    }
                }
            }
        }
    }
}
