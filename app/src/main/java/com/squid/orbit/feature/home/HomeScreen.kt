package com.squid.orbit.feature.home

import com.squid.orbit.feature.money.privacy.BalancePrivacyEye
import com.squid.orbit.feature.money.privacy.moneyPrivacyState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TrackChanges
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.squid.orbit.core.designsystem.component.OrbitBentoCard
import com.squid.orbit.core.designsystem.component.OrbitBentoTheme
import com.squid.orbit.core.designsystem.component.OrbitFolderCard
import com.squid.orbit.core.designsystem.component.OrbitQuickAction
import com.squid.orbit.core.designsystem.component.OrbitSectionHeader
import com.squid.orbit.core.designsystem.component.orbitBentoTokens
import com.squid.orbit.core.designsystem.module.OrbitModule
import com.squid.orbit.core.designsystem.theme.OrbitThemeMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

const val HomeRoute = "home"

fun NavGraphBuilder.homeScreen(
    onOpenModule: (OrbitModule) -> Unit,
    onOpenBackup: () -> Unit,
    onAskOrbit: () -> Unit,
    onAddExpense: () -> Unit,
    onLogWorkout: () -> Unit,
    onCreateNote: () -> Unit,
    displayName: () -> String?,
    appearance: () -> OrbitThemeMode,
    onThemeChange: (OrbitThemeMode) -> Unit,
) {
    composable(route = HomeRoute) {
        val context = LocalContext.current.applicationContext
        val today by produceState(initialValue = LocalDate.now()) {
            while (true) {
                delay(30_000)
                value = LocalDate.now()
            }
        }
        val data by remember(context, today) { homeDashboard(context, today) }
            .collectAsState(initial = HomeDashboard())
        HomeScreen(
            onOpenModule, onOpenBackup, onAskOrbit, onAddExpense, onLogWorkout, onCreateNote,
            mode = appearance(), onThemeChange = onThemeChange, dashboard = data, today = today,
            displayName = displayName(),
        )
    }
}

@Composable
internal fun HomeScreen(
    onOpenModule: (OrbitModule) -> Unit,
    onOpenBackup: () -> Unit,
    onAskOrbit: () -> Unit = {},
    onAddExpense: () -> Unit = {},
    onLogWorkout: () -> Unit = {},
    onCreateNote: () -> Unit = {},
    mode: OrbitThemeMode = OrbitThemeMode.DARK,
    onThemeChange: (OrbitThemeMode) -> Unit = {},
    dashboard: HomeDashboard = HomeDashboard(),
    today: LocalDate = LocalDate.now(),
    displayName: String? = null,
    modifier: Modifier = Modifier,
) = OrbitBentoTheme(dark = mode.isDark(isSystemInDarkTheme())) {
    val tokens = orbitBentoTokens
    Box(
        modifier.fillMaxSize().background(tokens.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.widthIn(max = 660.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = tokens.inset).padding(top = 10.dp, bottom = 25.dp),
            verticalArrangement = Arrangement.spacedBy(tokens.gap),
        ) {
            HomeToolbar(mode, onThemeChange, onOpenBackup)
            Greeting(today, displayName)
            MoneyCard(dashboard.money) { onOpenModule(OrbitModule.Money) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OrbitSectionHeader("My spaces")
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(tokens.gap)) {
                    val gym = dashboard.gym
                    val notes = dashboard.notes
                    SpaceCard(
                        title = "Gym",
                        icon = Icons.Rounded.FitnessCenter,
                        accent = tokens.gym,
                        value = when {
                            gym == null -> "Loading…"
                            gym.active -> "In progress"
                            else -> quantity(gym.completed, "workout")
                        },
                        detail = when {
                            gym == null -> null
                            gym.active -> gym.workoutName
                            gym.workoutName != null -> "Last · ${gym.workoutName}"
                            else -> "Start your first workout"
                        },
                        onClick = { onOpenModule(OrbitModule.Gym) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    SpaceCard(
                        title = "Notes",
                        icon = Icons.Rounded.Folder,
                        accent = tokens.notes,
                        value = notes?.let { quantity(it.notes, "note") } ?: "Loading…",
                        detail = notes?.let {
                            if (it.channels == 0) "Create your first channel" else quantity(it.channels, "channel")
                        },
                        onClick = { onOpenModule(OrbitModule.Notes) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
            QuickActions(onAddExpense, onLogWorkout, onCreateNote)
            OrbitBentoCard(tokens.ask, onAskOrbit, Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Rounded.AutoAwesome, tokens.accentInk, tokens.ask)
                    Column(Modifier.weight(1f).padding(horizontal = 11.dp)) {
                        Text("Ask Orbit", color = tokens.accentInk, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Black))
                        Text("Ask about your money, workouts, and notes", color = tokens.accentInk, style = MaterialTheme.typography.bodySmall)
                    }
                    Icon(Icons.Rounded.NorthEast, null, tint = tokens.accentInk, modifier = Modifier.size(19.dp))
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().background(tokens.background, RoundedCornerShape(6.dp))
                        .border(1.dp, tokens.accentInk, RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Ask a question", Modifier.weight(1f), color = tokens.text, style = MaterialTheme.typography.labelLarge)
                    Icon(Icons.Rounded.NorthEast, null, tint = tokens.text, modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}

@Composable
private fun HomeToolbar(
    mode: OrbitThemeMode,
    onThemeChange: (OrbitThemeMode) -> Unit,
    onOpenBackup: () -> Unit,
) {
    val tokens = orbitBentoTokens
    var showThemes by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.TrackChanges, null, tint = tokens.text, modifier = Modifier.size(27.dp))
        Text(
            "Orbit",
            Modifier.weight(1f).padding(start = 5.dp),
            color = tokens.text,
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Black, letterSpacing = (-1.7).sp),
        )
        Box {
            ToolbarButton(if (tokens.isDark) Icons.Rounded.DarkMode else Icons.Rounded.LightMode, "Theme") { showThemes = true }
            DropdownMenu(expanded = showThemes, onDismissRequest = { showThemes = false }) {
                OrbitThemeMode.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label) },
                        onClick = {
                            onThemeChange(option)
                            showThemes = false
                        },
                        leadingIcon = if (option == mode) {
                            { Icon(Icons.Rounded.Check, "Selected") }
                        } else null,
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        ToolbarButton(Icons.Rounded.Settings, "Settings", onOpenBackup)
    }
}

@Composable
private fun ToolbarButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val tokens = orbitBentoTokens
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp)
            .background(tokens.surface, RoundedCornerShape(8.dp))
            .border(tokens.outlineWidth, tokens.outline, RoundedCornerShape(8.dp)),
    ) {
        Icon(icon, label, tint = tokens.text, modifier = Modifier.size(21.dp))
    }
}

@Composable
private fun Greeting(today: LocalDate, displayName: String?) {
    val tokens = orbitBentoTokens
    Column(Modifier.padding(top = 1.dp, bottom = 3.dp)) {
        Text(
            today.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")) + (displayName?.let { " · $it" } ?: ""),
            color = tokens.secondary,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "Your life.\nIn one orbit.",
            color = tokens.text,
            style = MaterialTheme.typography.displayLarge.copy(
                fontSize = 43.sp, lineHeight = 45.sp, letterSpacing = (-2.7).sp, fontWeight = FontWeight.Black,
            ),
        )
        Spacer(Modifier.height(8.dp))
        Box(Modifier.width(62.dp).height(4.dp).background(if (tokens.isDark) tokens.ask else tokens.text))
    }
}

@Composable
private fun MoneyCard(money: HomeMoney?, onClick: () -> Unit) {
    val tokens = orbitBentoTokens
    val ink = tokens.accentInk
    val secondary = tokens.accentInk.copy(alpha = 0.78f)
    val hidden = moneyPrivacyState().hidden
    OrbitBentoCard(tokens.money, onClick, Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.AccountBalanceWallet, Color.White, tokens.accentInk)
            Text(
                "Money",
                Modifier.weight(1f).padding(start = 8.dp),
                color = ink,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Black),
            )
            BalancePrivacyEye(ink)
            Icon(Icons.Rounded.NorthEast, null, tint = ink, modifier = Modifier.size(18.dp))
        }
        Text(
            if (money?.includesAllAccounts == false) "Overview balance" else "Total balance",
            color = secondary,
            style = MaterialTheme.typography.labelMedium,
        )
        val first = when {
            hidden -> money?.maskedBalances?.firstOrNull() ?: "••••••"
            money == null -> "Loading…"
            money.accountCount == 0 -> "No accounts yet"
            else -> money.balances.firstOrNull() ?: "No accounts in overview"
        }
        Text(
            first,
            modifier = if (hidden) Modifier.semantics { contentDescription = "Balance hidden" } else Modifier,
            color = ink,
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Black, letterSpacing = (-0.95).sp),
        )
        if (money != null) {
            (if (hidden) money.maskedBalances else money.balances).drop(1).forEach { balance ->
                Text(balance, color = ink, style = MaterialTheme.typography.titleSmall)
            }
        }
        Spacer(Modifier.height(5.dp))
        if (!hidden && money != null && money.history.isNotEmpty()) {
            BalanceHistory(money.history, ink)
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                money?.let { quantity(it.accountCount, "account") }.orEmpty(),
                color = secondary,
                style = MaterialTheme.typography.labelLarge,
            )
            if (!hidden && money?.history.isNullOrEmpty() && money?.monthSpending != null) {
                Text("Spent this month · ${money.monthSpending}", color = secondary, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun BalanceHistory(values: List<Long>, ink: Color) {
    val low = values.min().toDouble()
    val spread = (values.max().toDouble() - low).coerceAtLeast(1.0)
    Text("Recent balance history", color = ink, style = MaterialTheme.typography.labelSmall)
    Canvas(Modifier.fillMaxWidth().height(30.dp).padding(vertical = 4.dp)) {
        drawLine(ink.copy(alpha = 0.22f), Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
        val path = Path()
        values.forEachIndexed { i, cents ->
            val x = size.width * i / (values.size - 1)
            val y = size.height * (1 - ((cents - low) / spread)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, ink, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
private fun SpaceCard(
    title: String,
    icon: ImageVector,
    accent: Color,
    value: String,
    detail: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = orbitBentoTokens
    val ink = if (tokens.isDark) tokens.text else tokens.accentInk
    OrbitFolderCard(tokens.surface, accent, onClick, modifier) {
        Column(Modifier.heightIn(min = 98.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconBadge(icon, accent, tokens.accentInk)
                Spacer(Modifier.weight(1f))
                Icon(Icons.Rounded.NorthEast, null, tint = ink, modifier = Modifier.size(17.dp))
            }
            Spacer(Modifier.height(6.dp))
            Text(title, color = ink, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black, letterSpacing = (-0.6).sp))
            Text(value, color = ink, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
            if (detail != null) {
                Text(
                    detail,
                    color = if (tokens.isDark) tokens.secondary else ink.copy(alpha = 0.76f),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun IconBadge(icon: ImageVector, fill: Color, ink: Color) {
    val tokens = orbitBentoTokens
    val shape = RoundedCornerShape(tokens.radius - 3.dp)
    Box(
        Modifier.size(32.dp).background(fill, shape).border(1.dp, ink, shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = ink, modifier = Modifier.size(17.dp))
    }
}

@Composable
private fun QuickActions(onAddExpense: () -> Unit, onLogWorkout: () -> Unit, onCreateNote: () -> Unit) {
    val tokens = orbitBentoTokens
    val accents = listOf(tokens.money, tokens.gym, tokens.notes)
    val actions = listOf(
        Triple("Add expense", Icons.Rounded.Add, onAddExpense),
        Triple("Log workout", Icons.Rounded.FitnessCenter, onLogWorkout),
        Triple("Create note", Icons.Rounded.Edit, onCreateNote),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OrbitSectionHeader("Quick actions")
        BoxWithConstraints {
            if (maxWidth < 300.dp || LocalDensity.current.fontScale > 1.3f) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    actions.forEachIndexed { i, (label, icon, click) ->
                        OrbitQuickAction(label, icon, accents[i], click, Modifier.fillMaxWidth())
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    actions.forEachIndexed { i, (label, icon, click) ->
                        OrbitQuickAction(label, icon, accents[i], click, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

private fun quantity(count: Int, label: String): String = "$count $label" + if (count == 1) "" else "s"
