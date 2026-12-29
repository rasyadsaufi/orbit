package com.squid.orbit.feature.settings

import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.squid.orbit.ask.CloudAskPreferences
import com.squid.orbit.ask.CloudTokenStore
import com.squid.orbit.ask.CloudflareAskClient
import com.squid.orbit.core.designsystem.theme.OrbitThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin

internal const val SettingsRoute = "settings"
internal const val CloudSettingsRoute = "settings/cloud-ai"
internal const val AppearanceSettingsRoute = "settings/appearance"
internal const val PrivacySettingsRoute = "settings/privacy"
internal val settingsRoutes = setOf(SettingsRoute, CloudSettingsRoute, AppearanceSettingsRoute, PrivacySettingsRoute)

@Composable
internal fun GeneralSettingsScreen(
    mode: OrbitThemeMode,
    onBack: () -> Unit,
    onBackup: () -> Unit,
    onAi: () -> Unit,
    onPrivacy: () -> Unit,
) {
    SettingsPage("Settings", mode, onBack, illustration = true) {
        SettingsRow("Cloud Backup & Restore", "Google Drive and schedules", onBackup)
        SettingsRow("Ask Orbit AI", "Cloudflare connection and providers", onAi)
        SettingsRow("Privacy & Security", "Balance lock, PIN and biometrics", onPrivacy)
    }
}

@Composable
internal fun AppearanceSettingsScreen(mode: OrbitThemeMode, onChange: (OrbitThemeMode) -> Unit, onBack: () -> Unit) {
    SettingsPage("Appearance", mode, onBack) {
        OrbitThemeMode.entries.forEach { option ->
            val label = if (option == OrbitThemeMode.DARK) "Industrial Dark B" else option.label
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .selectable(mode == option, role = Role.RadioButton, onClick = { onChange(option) }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                RadioButton(selected = mode == option, onClick = null)
            }
        }
        HorizontalDivider()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CloudSettingsScreen(mode: OrbitThemeMode, onBack: () -> Unit, onReveal: (Boolean) -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { CloudTokenStore(context.applicationContext) }
    val preferences = remember(context) { CloudAskPreferences(context) }
    var consent by remember { mutableStateOf(preferences.consent) }
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var revealed by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var success by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var verified by remember { mutableStateOf(false) }

    DisposableEffect(Unit) { onDispose { onReveal(false) } }
    LaunchedEffect(store) {
        try {
            saved = withContext(Dispatchers.IO) { store.read() != null }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            notice = "Could not read the saved token. Enter a replacement to continue."
        } finally {
            busy = false
        }
    }

    fun setReveal(value: Boolean) {
        onReveal(value)
        revealed = value
    }

    fun update(remove: Boolean) {
        val replacement = if (remove) null else CloudflareAskClient.pastedToken(token) ?: return
        busy = true
        notice = null
        success = false
        verified = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (replacement == null) store.remove() else store.save(replacement)
                }
                saved = !remove
                token = ""
                setReveal(false)
                notice = if (remove) "Token removed." else "Token saved."
                success = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice = "Could not update the token. Try again."
            } finally {
                busy = false
            }
        }
    }

    fun testConnection() {
        testing = true
        verified = false
        notice = null
        success = false
        scope.launch {
            try {
                val stored = withContext(Dispatchers.IO) { store.read() }
                val error = if (stored == null) "Save an Orbit token first." else CloudflareAskClient.authenticate(stored)
                verified = error == null
                success = verified
                notice = error ?: "Orbit token authenticated."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice = "Could not read the saved Orbit token."
            } finally {
                testing = false
            }
        }
    }

    val working = busy || testing
    SettingsPage("Ask Orbit AI", mode, onBack) {
        Text("Cloudflare Worker", style = MaterialTheme.typography.titleMedium)
        Text(
            when {
                testing -> "Checking authentication…"
                verified -> "Token authenticated"
                saved -> "Token saved · Authentication unverified"
                else -> "No token configured"
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            label = { Text("Orbit Secret Token") },
            modifier = Modifier.fillMaxWidth(),
            enabled = !working,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            visualTransformation = if (revealed) VisualTransformation.None else PasswordVisualTransformation(),
            supportingText = if (token.isNotEmpty() && CloudflareAskClient.pastedToken(token) == null) {
                { Text("Use 32–256 printable characters with no spaces inside the token.") }
            } else null,
            trailingIcon = {
                TextButton({ setReveal(!revealed) }, enabled = token.isNotEmpty() && !working) {
                    Text(if (revealed) "Hide" else "Show")
                }
            },
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ update(false) }, enabled = !working && CloudflareAskClient.pastedToken(token) != null) {
                Text(if (saved) "Replace token" else "Save token")
            }
            if (saved) TextButton({ update(true) }, enabled = !working) { Text("Remove token") }
        }
        AnimatedVisibility(notice != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (success) SuccessMark()
                Text(notice.orEmpty(), style = MaterialTheme.typography.bodyMedium)
            }
        }
        OutlinedButton(::testConnection, enabled = saved && !working) {
            if (testing) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(if (testing) "Testing connection…" else "Test Connection")
        }
        Spacer(Modifier.height(16.dp))
        Text("Cloud question consent", style = MaterialTheme.typography.titleMedium)
        Text(if (consent) "Cloud AI may send the questions you submit to the selected provider."
            else "Consent is requested before your first Cloud AI question.")
        if (consent) {
            TextButton({
                preferences.consent = false
                consent = false
            }) { Text("Revoke cloud consent") }
        }
        Spacer(Modifier.height(16.dp))
        ProviderRow("Money", "Gemini")
        ProviderRow("Notes", "OpenAI")
        ProviderRow("Gym", "Disabled")
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ProviderRow(module: String, provider: String) {
    HorizontalDivider()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(module, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        Text(provider, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SettingsPage(
    title: String,
    mode: OrbitThemeMode,
    onBack: () -> Unit,
    illustration: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val dark = mode.isDark(isSystemInDarkTheme())
    val scheme = if (dark) {
        darkColorScheme(
            background = Color(0xFF121212), onBackground = Color(0xFFF5F5F5),
            surface = Color(0xFF242424), onSurface = Color(0xFFF5F5F5),
            onSurfaceVariant = Color(0xFFAAAAAA), outline = Color(0xFF484848),
            primary = Color(0xFFE8FF47), onPrimary = Color(0xFF111111),
        )
    } else {
        lightColorScheme(
            background = Color(0xFFFAF7EE), onBackground = Color(0xFF111111),
            surface = Color.White, onSurface = Color(0xFF111111),
            onSurfaceVariant = Color(0xFF595959), outline = Color(0xFF111111),
            primary = Color(0xFF111111), onPrimary = Color.White,
        )
    }
    val backdrop by animateColorAsState(scheme.background, tween(240), label = "Settings background")
    val ink by animateColorAsState(scheme.onBackground, tween(240), label = "Settings text")
    MaterialTheme(colorScheme = scheme, typography = Typography()) {
        Surface(Modifier.fillMaxSize(), color = backdrop, contentColor = ink) {
            Column(
                Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 22.dp, end = 22.dp, bottom = 24.dp),
            ) {
                TextButton(onBack, contentPadding = PaddingValues(0.dp)) { Text("‹  Back") }
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), fontSize = 36.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold)
                    if (illustration) OrbitIllustration(scheme.primary)
                }
                content()
            }
        }
    }
}

@Composable
private fun SettingsRow(title: String, detail: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.985f else 1f, spring(), label = "Settings press")
    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
    Row(
        Modifier.fillMaxWidth().graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("›", Modifier.padding(start = 12.dp), color = MaterialTheme.colorScheme.primary, fontSize = 24.sp)
    }
}

@Composable
private fun OrbitIllustration(ink: Color) {
    val resolver = LocalContext.current.contentResolver
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val angle = remember { Animatable(0f) }
    LaunchedEffect(lifecycle, resolver) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f) {
                angle.snapTo(0f)
                angle.animateTo(360f, tween(16000, easing = LinearEasing))
            }
        }
    }
    Canvas(Modifier.size(width = 90.dp, height = 54.dp)) {
        rotate(-20f) {
            val rx = size.width * 0.4f
            val ry = size.height * 0.29f
            drawOval(ink, Offset(center.x - rx, center.y - ry), Size(rx * 2, ry * 2), style = Stroke(1.5.dp.toPx()))
            drawCircle(ink, 5.dp.toPx())
            val radians = Math.toRadians(angle.value.toDouble())
            drawCircle(ink, 3.dp.toPx(), Offset(center.x + rx * cos(radians).toFloat(), center.y + ry * sin(radians).toFloat()))
        }
    }
}

@Composable
private fun SuccessMark() {
    val progress = remember { Animatable(0f) }
    val color = MaterialTheme.colorScheme.primary
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(260)) }
    Canvas(Modifier.size(18.dp)) {
        val start = Offset(size.width * 0.14f, size.height * 0.54f)
        val middle = Offset(size.width * 0.41f, size.height * 0.78f)
        val end = Offset(size.width * 0.88f, size.height * 0.22f)
        drawLine(color, start, start + (middle - start) * (progress.value * 2).coerceAtMost(1f), 2.dp.toPx())
        if (progress.value > 0.5f) {
            drawLine(color, middle, middle + (end - middle) * ((progress.value - 0.5f) * 2), 2.dp.toPx())
        }
    }
}
