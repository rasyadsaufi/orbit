package com.squid.orbit.core.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Rounded geometry is one of the few things every surface in Orbit shares, so the
 * ramp is short and the corners are generous.
 */
val OrbitShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    // icon tiles, pills
    medium = RoundedCornerShape(18.dp),
    // secondary cards
    large = RoundedCornerShape(24.dp),
    // primary cards
    extraLarge = RoundedCornerShape(28.dp),
)
