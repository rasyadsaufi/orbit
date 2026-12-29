package com.squid.orbit.ask

import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.squid.orbit.core.designsystem.component.orbitBentoTokens
import com.squid.orbit.core.designsystem.component.orbitHardShadow
import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiMoneyMetric
import com.squid.orbit.feature.ai.domain.AiNotesMetric
import com.squid.orbit.feature.ai.domain.AiQueryPeriod

@Composable
private fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }
}

/**
 * Global Ask Orbit sheet — Orbit Neo-Brutalist design with subtle native
 * transitions, automatic Cloud AI routing, and local Quick Ask shortcuts.
 */
@Composable
internal fun AskOrbitSheet(
    state: AskOrbitState,
    onCloudAsk: (String) -> Unit,
    onQuickAsk: (String, AiAction) -> Unit,
    preferences: CloudAskPreferences,
    hasToken: Boolean?,
    cloudAuthFailure: Boolean,
    onOpenCloudSettings: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onEdit: () -> Unit,
    onOpenOfflineAi: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = rememberReducedMotion()

    AnimatedContent(
        targetState = state,
        transitionSpec = {
            if (reducedMotion) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                (fadeIn(tween(240)) +
                    slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it / 8 } +
                    scaleIn(tween(240), initialScale = 0.96f)) togetherWith
                    (fadeOut(tween(150)) + slideOutVertically(tween(160)) { -it / 16 })
            }
        },
        contentKey = { it::class },
        label = "AskOrbitSheetState",
    ) { current ->
        when (current) {
            is AskOrbitState.Unavailable -> UnavailableBody(current, onOpenOfflineAi, onCancel, modifier)
            is AskOrbitState.Idle -> AskBody(
                onCloudAsk = onCloudAsk,
                onQuickAsk = onQuickAsk,
                preferences = preferences,
                hasToken = hasToken,
                reducedMotion = reducedMotion,
                onOpenCloudSettings = onOpenCloudSettings,
                onCancel = onCancel,
                modifier = modifier,
            )
            is AskOrbitState.Thinking -> ThinkingBody(current, reducedMotion, onCancel, modifier)
            is AskOrbitState.Failed -> FailedBody(
                state = current,
                onRetry = onRetry,
                onEdit = onEdit,
                onCancel = onCancel,
                onOpenCloudSettings = if (cloudAuthFailure) onOpenCloudSettings else null,
                modifier = modifier,
            )
            is AskOrbitState.Routed -> Unit
        }
    }
}

// --------------------------------------------------------------------- asking

@Composable
private fun AskBody(
    onCloudAsk: (String) -> Unit,
    onQuickAsk: (String, AiAction) -> Unit,
    preferences: CloudAskPreferences,
    hasToken: Boolean?,
    reducedMotion: Boolean,
    onOpenCloudSettings: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    val tokens = orbitBentoTokens
    var text by remember { mutableStateOf("") }
    var showConsent by remember { mutableStateOf(false) }
    var chipsVisible by remember { mutableStateOf(reducedMotion) }

    LaunchedEffect(reducedMotion) {
        if (!reducedMotion) {
            kotlinx.coroutines.delay(90)
            chipsVisible = true
        }
    }

    val canSend = text.isNotBlank() && hasToken == true && text.trim().length <= 1200

    SheetColumn(modifier) {
        BentoSheetHeader(title = "Ask Orbit", onClose = onCancel)

        if (hasToken == false) {
            Spacer(Modifier.height(12.dp))
            BentoTokenNotice(onOpenSettings = onOpenCloudSettings)
        }

        Spacer(Modifier.height(14.dp))
        BentoAskField(
            value = text,
            onValueChange = { text = it },
            placeholder = "Ask about your spending, events, or notes…",
        )

        Spacer(Modifier.height(14.dp))
        BentoQuickAskGrid(
            visible = chipsVisible,
            reducedMotion = reducedMotion,
            onPick = { item -> onQuickAsk(item.prompt, item.action) },
        )

        Spacer(Modifier.height(16.dp))
        BentoActionButton(
            text = "Ask Orbit",
            icon = Icons.AutoMirrored.Rounded.ArrowForward,
            fill = Color(0xFFFFD223),
            ink = Color(0xFF111111),
            enabled = canSend,
            reducedMotion = reducedMotion,
            onClick = {
                if (preferences.consent) {
                    onCloudAsk(text)
                } else {
                    showConsent = true
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (showConsent) {
        AlertDialog(
            onDismissRequest = { showConsent = false },
            title = { Text("Allow Cloud AI?", fontWeight = FontWeight.ExtraBold) },
            containerColor = tokens.surface,
            titleContentColor = tokens.text,
            textContentColor = tokens.secondary,
            text = {
                Text(
                    "Orbit sends the question you type to Cloudflare to route to Money or Notes AI. " +
                        "Your saved records stay on your device. You can revoke this anytime in Settings.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        preferences.consent = true
                        showConsent = false
                        onCloudAsk(text)
                    },
                ) {
                    Text("Allow & send", color = tokens.text, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConsent = false }) {
                    Text("Cancel", color = tokens.secondary)
                }
            },
        )
    }
}

private data class QuickAskItem(
    val label: String,
    val prompt: String,
    val domain: String,
    val action: AiAction,
)

private val QuickAskItems = listOf(
    QuickAskItem(
        label = "Spent this month",
        prompt = "how much did I spend this month?",
        domain = "money",
        action = AiAction.QueryMoney(
            metric = AiMoneyMetric.ExpenseTotal,
            period = AiQueryPeriod.ThisMonth,
        ),
    ),
    QuickAskItem(
        label = "Spent today",
        prompt = "how much did I spend today?",
        domain = "money",
        action = AiAction.QueryMoney(
            metric = AiMoneyMetric.ExpenseTotal,
            period = AiQueryPeriod.Today,
        ),
    ),
    QuickAskItem(
        label = "Upcoming events",
        prompt = "what events do I have this week?",
        domain = "notes",
        action = AiAction.QueryNotes(
            metric = AiNotesMetric.EventsList,
            period = AiQueryPeriod.ThisWeek,
        ),
    ),
    QuickAskItem(
        label = "Recent transactions",
        prompt = "show my transactions this month",
        domain = "money",
        action = AiAction.QueryMoney(
            metric = AiMoneyMetric.Transactions,
            period = AiQueryPeriod.ThisMonth,
        ),
    ),
)

@Composable
private fun BentoQuickAskGrid(
    visible: Boolean,
    reducedMotion: Boolean,
    onPick: (QuickAskItem) -> Unit,
) {
    val tokens = orbitBentoTokens
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        QuickAskItems.chunked(2).forEachIndexed { rowIndex, rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowItems.forEachIndexed { colIndex, item ->
                    val index = rowIndex * 2 + colIndex
                    val chipFill = when (item.domain) {
                        "money" -> when {
                            tokens.isDark -> Color(0xFF203B37)
                            index == 0 -> Color(0xFFBCF3D4)
                            index == 1 -> Color(0xFFC5E5FF)
                            else -> Color(0xFFDED4FF)
                        }
                        "notes" -> if (tokens.isDark) tokens.surface else Color(0xFFFFE598)
                        else -> tokens.surface
                    }
                    AnimatedVisibility(
                        visible = visible,
                        enter = if (reducedMotion) {
                            EnterTransition.None
                        } else {
                            fadeIn(tween(220, delayMillis = index * 55)) +
                                slideInVertically(
                                    tween(240, delayMillis = index * 55, easing = FastOutSlowInEasing),
                                ) { it / 2 }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        BentoChip(
                            text = item.label,
                            fill = chipFill,
                            reducedMotion = reducedMotion,
                            onClick = { onPick(item) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BentoChip(
    text: String,
    fill: Color,
    reducedMotion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = orbitBentoTokens
    val shape = RoundedCornerShape(8.dp)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val shadow = 3.dp
    val pressOffset by animateDpAsState(
        targetValue = if (pressed && !reducedMotion) 3.dp else 0.dp,
        animationSpec = tween(if (reducedMotion) 0 else 110),
        label = "QuickAskChipPress",
    )
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.98f else 1f,
        animationSpec = tween(if (reducedMotion) 0 else 110),
        label = "QuickAskChipScale",
    )

    Box(modifier = modifier.padding(end = shadow, bottom = shadow)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .scale(pressScale)
                .offset(x = pressOffset, y = pressOffset)
                .orbitHardShadow(shape, tokens.shadow, (shadow - pressOffset).coerceAtLeast(0.dp))
                .clip(shape)
                .background(fill)
                .border(1.5.dp, tokens.outline, shape)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = tokens.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun BentoTokenNotice(onOpenSettings: () -> Unit) {
    val tokens = orbitBentoTokens
    val shape = RoundedCornerShape(10.dp)
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(tokens.surface)
            .border(1.5.dp, tokens.outline, shape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onOpenSettings,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Settings,
            contentDescription = null,
            tint = tokens.text,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = "Add your Orbit token in Settings to enable Cloud AI.",
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = tokens.text,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
            contentDescription = null,
            tint = tokens.text,
            modifier = Modifier.size(16.dp),
        )
    }
}

// ------------------------------------------------------------------- working

@Composable
private fun ThinkingBody(
    state: AskOrbitState.Thinking,
    reducedMotion: Boolean,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    val tokens = orbitBentoTokens
    val pulse = if (!reducedMotion) rememberInfiniteTransition(label = "ThinkingPulse") else null

    SheetColumn(modifier) {
        BentoSheetHeader(title = "Thinking", onClose = onCancel)
        Spacer(Modifier.height(14.dp))
        BentoSurfaceBox(fill = tokens.surface) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(3) { index ->
                        val dy by pulse?.animateFloat(
                            initialValue = 0f,
                            targetValue = -5f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(
                                    durationMillis = 420,
                                    delayMillis = index * 120,
                                    easing = FastOutSlowInEasing,
                                ),
                                repeatMode = RepeatMode.Reverse,
                            ),
                            label = "ThinkingDot$index",
                        ) ?: remember { mutableStateOf(0f) }
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .offset(y = dy.dp)
                                .clip(CircleShape)
                                .background(tokens.ask)
                                .border(1.5.dp, tokens.outline, CircleShape),
                        )
                    }
                }
                Text(
                    text = "“${state.prompt}”",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = tokens.text,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        BentoActionButton(
            text = "Cancel",
            icon = Icons.Rounded.Close,
            fill = tokens.surface,
            ink = tokens.text,
            enabled = true,
            reducedMotion = reducedMotion,
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ------------------------------------------------------------------ failures

@Composable
private fun FailedBody(
    state: AskOrbitState.Failed,
    onRetry: () -> Unit,
    onEdit: () -> Unit,
    onCancel: () -> Unit,
    onOpenCloudSettings: (() -> Unit)?,
    modifier: Modifier,
) {
    val tokens = orbitBentoTokens
    SheetColumn(modifier) {
        BentoSheetHeader(title = state.reason.headline(), onClose = onCancel)
        Spacer(Modifier.height(12.dp))
        BentoSurfaceBox(fill = tokens.surface) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = state.reason.explain(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.text,
                )
                if (state.reason == AskFailure.TwoRequests && state.prompt.isNotBlank()) {
                    Text(
                        text = "“${state.prompt}”",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.secondary,
                    )
                }
                for (reason in state.reasons) {
                    Text(
                        text = reason,
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = tokens.secondary,
                    )
                }
                if (state.diagnostic.isNotBlank()) {
                    Text(
                        text = state.diagnostic,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.secondary.copy(alpha = 0.75f),
                    )
                }
            }
        }

        if (onOpenCloudSettings != null) {
            Spacer(Modifier.height(12.dp))
            BentoTokenNotice(onOpenSettings = onOpenCloudSettings)
        }

        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.reason.offersRetry && state.prompt.isNotBlank()) {
                BentoActionButton(
                    text = "Try again",
                    icon = Icons.Rounded.Refresh,
                    fill = Color(0xFFFFD223),
                    ink = Color(0xFF111111),
                    enabled = true,
                    onClick = onRetry,
                    modifier = Modifier.weight(1f),
                )
            } else {
                BentoActionButton(
                    text = "Edit",
                    icon = Icons.Rounded.Edit,
                    fill = Color(0xFFFFD223),
                    ink = Color(0xFF111111),
                    enabled = true,
                    onClick = onEdit,
                    modifier = Modifier.weight(1f),
                )
            }
            BentoActionButton(
                text = "Close",
                icon = Icons.Rounded.Close,
                fill = tokens.surface,
                ink = tokens.text,
                enabled = true,
                onClick = onCancel,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun UnavailableBody(
    state: AskOrbitState.Unavailable,
    onOpenOfflineAi: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    val tokens = orbitBentoTokens
    SheetColumn(modifier) {
        BentoSheetHeader(title = "Ask Orbit", onClose = onCancel)
        Spacer(Modifier.height(12.dp))
        BentoSurfaceBox(fill = tokens.surface) {
            Text(
                text = state.reason.explain(),
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.text,
            )
        }
        Spacer(Modifier.height(16.dp))
        if (state.reason.offersSetup) {
            BentoActionButton(
                text = "Cloud settings",
                icon = AskOrbitIcon,
                fill = Color(0xFFFFD223),
                ink = Color(0xFF111111),
                enabled = true,
                onClick = onOpenOfflineAi,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
        }
        BentoActionButton(
            text = "Close",
            icon = Icons.Rounded.Close,
            fill = tokens.surface,
            ink = tokens.text,
            enabled = true,
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ---------------------------------------------------------------- primitives

@Composable
private fun SheetColumn(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .imePadding()
            .padding(horizontal = 20.dp)
            .padding(top = 4.dp, bottom = 24.dp),
    ) { content() }
}

@Composable
private fun BentoSheetHeader(
    title: String,
    onClose: () -> Unit,
) {
    val tokens = orbitBentoTokens
    val iconShape = RoundedCornerShape(8.dp)
    val closeInteraction = remember { MutableInteractionSource() }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(iconShape)
                .background(tokens.ask)
                .border(tokens.outlineWidth, tokens.outline, iconShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = AskOrbitIcon,
                contentDescription = null,
                tint = tokens.accentInk,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
            color = tokens.text,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(iconShape)
                .background(tokens.surface)
                .border(1.5.dp, tokens.outline, iconShape)
                .clickable(
                    interactionSource = closeInteraction,
                    indication = null,
                    role = Role.Button,
                    onClick = onClose,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Close",
                tint = tokens.text,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun BentoSurfaceBox(
    fill: Color,
    content: @Composable () -> Unit,
) {
    val tokens = orbitBentoTokens
    val shape = RoundedCornerShape(10.dp)
    val shadow = 4.dp
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = shadow, bottom = shadow),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .orbitHardShadow(shape, tokens.shadow, shadow)
                .clip(shape)
                .background(fill)
                .border(tokens.outlineWidth, tokens.outline, shape)
                .padding(14.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun BentoAskField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
) {
    val tokens = orbitBentoTokens
    val shape = RoundedCornerShape(10.dp)
    val shadow = 4.dp

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = shadow, bottom = shadow),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 84.dp)
                .orbitHardShadow(shape, tokens.shadow, shadow)
                .clip(shape)
                .background(tokens.surface)
                .border(tokens.outlineWidth, tokens.outline, shape)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.secondary.copy(alpha = 0.7f),
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = tokens.text, fontSize = 17.sp, lineHeight = 24.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif, fontWeight = FontWeight.SemiBold,
                ),
                cursorBrush = SolidColor(tokens.text),
                singleLine = false,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun BentoActionButton(
    text: String,
    icon: ImageVector,
    fill: Color,
    ink: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    reducedMotion: Boolean = false,
) {
    val tokens = orbitBentoTokens
    val shape = RoundedCornerShape(10.dp)
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val shadow = if (enabled) 4.dp else 0.dp
    val pressOffset by animateDpAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 4.dp else 0.dp,
        animationSpec = tween(if (reducedMotion) 0 else 110),
        label = "AskBentoPress",
    )
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 0.98f else 1f,
        animationSpec = tween(if (reducedMotion) 0 else 110),
        label = "AskBentoScale",
    )
    val effectiveFill = if (enabled) fill else tokens.surface.copy(alpha = 0.6f)
    val effectiveInk = if (enabled) ink else tokens.secondary.copy(alpha = 0.6f)
    val effectiveOutline = if (enabled) tokens.outline else tokens.outline.copy(alpha = 0.35f)

    Box(modifier = modifier.padding(end = 4.dp, bottom = 4.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .scale(pressScale)
                .offset(x = pressOffset, y = pressOffset)
                .then(
                    if (shadow > 0.dp) {
                        Modifier.orbitHardShadow(shape, tokens.shadow, (shadow - pressOffset).coerceAtLeast(0.dp))
                    } else {
                        Modifier
                    },
                )
                .clip(shape)
                .background(effectiveFill)
                .border(tokens.outlineWidth, effectiveOutline, shape)
                .clickable(
                    interactionSource = interactions,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = effectiveInk,
                )
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = effectiveInk,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** The sparkle every Ask Orbit entry point uses. Named once. */
val AskOrbitIcon = Icons.Rounded.AutoAwesome
