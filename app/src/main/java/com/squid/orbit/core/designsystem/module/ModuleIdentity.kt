package com.squid.orbit.core.designsystem.module

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.StickyNote2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.squid.orbit.R
import com.squid.orbit.core.designsystem.theme.OrbitTheme

/** The three top-level areas of the app. */
enum class OrbitModule {
    Money,
    Gym,
    Notes,
}

/**
 * Everything the UI needs to present a module consistently, wherever it appears:
 * home card, placeholder screen, and (later) each module's own screens.
 *
 * Keeping this in the design system — rather than in the home feature — is what
 * lets Money, Gym and Notes look like siblings while still owning their own code.
 */
@Immutable
data class ModuleIdentity(
    val module: OrbitModule,
    val title: String,
    val tagline: String,
    val icon: ImageVector,
    val accent: Color,
)

@Composable
@ReadOnlyComposable
private fun accentFor(module: OrbitModule): Color = when (module) {
    OrbitModule.Money -> OrbitTheme.colors.money
    OrbitModule.Gym -> OrbitTheme.colors.gym
    OrbitModule.Notes -> OrbitTheme.colors.notes
}

private fun iconFor(module: OrbitModule): ImageVector = when (module) {
    OrbitModule.Money -> Icons.Rounded.AccountBalanceWallet
    OrbitModule.Gym -> Icons.Rounded.FitnessCenter
    OrbitModule.Notes -> Icons.Rounded.StickyNote2
}

@Composable
fun rememberModuleIdentity(module: OrbitModule): ModuleIdentity {
    val titleRes = when (module) {
        OrbitModule.Money -> R.string.module_money
        OrbitModule.Gym -> R.string.module_gym
        OrbitModule.Notes -> R.string.module_notes
    }
    val taglineRes = when (module) {
        OrbitModule.Money -> R.string.module_money_tagline
        OrbitModule.Gym -> R.string.module_gym_tagline
        OrbitModule.Notes -> R.string.module_notes_tagline
    }
    return ModuleIdentity(
        module = module,
        title = stringResource(titleRes),
        tagline = stringResource(taglineRes),
        icon = iconFor(module),
        accent = accentFor(module),
    )
}
