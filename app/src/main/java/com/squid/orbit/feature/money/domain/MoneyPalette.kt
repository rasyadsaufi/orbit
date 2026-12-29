package com.squid.orbit.feature.money.domain

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.DirectionsBus
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material.icons.rounded.Work
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Icon keys are stored as strings so a category survives an icon set change and so
 * user-created categories can pick one later without a schema change.
 */
object CategoryIcons {

    /** Offered when creating a category. Order is the order shown in the picker. */
    val keys = listOf(
        "dining", "groceries", "shopping", "transit", "fuel", "bills",
        "home", "health", "entertainment", "education", "gifts", "travel",
        "family", "salary", "bonus", "savings", "refund", "transfer", "other", "bank", "coffee", "card", "power", "calendar", "investments",
    )

    fun icon(key: String): ImageVector = when (key) {
        "dining" -> Icons.Rounded.Restaurant
        "groceries" -> Icons.Rounded.ShoppingCart
        "shopping" -> Icons.Rounded.ShoppingBag
        "transit" -> Icons.Rounded.DirectionsBus
        "fuel" -> Icons.Rounded.LocalGasStation
        "bills" -> Icons.Rounded.ReceiptLong
        "home" -> Icons.Rounded.Home
        "health" -> Icons.Rounded.Favorite
        "entertainment" -> Icons.Rounded.Movie
        "education" -> Icons.Rounded.School
        "gifts" -> Icons.Rounded.CardGiftcard
        "travel" -> Icons.Rounded.Flight
        "family" -> Icons.Rounded.Groups
        "salary" -> Icons.Rounded.Payments
        "bonus" -> Icons.Rounded.Work
        "savings" -> Icons.Rounded.Savings
        "refund" -> Icons.Rounded.Undo
        "transfer" -> Icons.Rounded.SwapHoriz
        "coffee" -> Icons.Outlined.LocalCafe
        "card" -> Icons.Outlined.CreditCard
        "power" -> Icons.Outlined.Bolt
        "calendar" -> Icons.Outlined.CalendarMonth
        "investments" -> Icons.Outlined.BarChart
        "bank" -> Icons.Rounded.AccountBalance
        else -> Icons.Rounded.Category
    }
}
