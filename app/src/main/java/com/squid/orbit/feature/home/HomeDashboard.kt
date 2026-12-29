package com.squid.orbit.feature.home

import com.squid.orbit.feature.money.privacy.maskedAmount
import android.content.Context
import com.squid.orbit.feature.gym.data.GymGraph
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.MoneyGraph
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.domain.balanceSeriesForAccounts
import com.squid.orbit.feature.money.domain.effectOnAccount
import com.squid.orbit.feature.money.domain.formatCents
import com.squid.orbit.feature.money.domain.inMonth
import com.squid.orbit.feature.money.domain.summarise
import com.squid.orbit.feature.money.domain.toLocalDate
import com.squid.orbit.feature.money.domain.totalsByCurrency
import com.squid.orbit.feature.notes.data.NotesGraph
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

internal data class HomeDashboard(
    val money: HomeMoney? = null,
    val gym: HomeGym? = null,
    val notes: HomeNotes? = null,
)

internal data class HomeMoney(
    val accountCount: Int,
    val balances: List<String>,
    val includesAllAccounts: Boolean,
    val history: List<Long>,
    val monthSpending: String?,
    val maskedBalances: List<String>,
)

internal data class HomeGym(val completed: Int, val workoutName: String?, val active: Boolean)
internal data class HomeNotes(val notes: Int, val channels: Int)

internal fun homeDashboard(context: Context, today: LocalDate): Flow<HomeDashboard> {
    val money = MoneyGraph.repository(context)
    val gym = GymGraph.repository(context)
    val notes = NotesGraph.repository(context)
    return combine(
        combine(money.accounts, money.transactions) { accounts, txns -> homeMoney(accounts, txns, today) },
        gym.sessions,
        notes.channels,
        notes.noteCounts,
    ) { balances, sessions, channels, counts ->
        val active = sessions.firstOrNull { it.isActive }
        val finished = sessions.filterNot { it.isActive }
        val latest = active ?: finished.maxByOrNull { it.startedAt }
        HomeDashboard(
            money = balances,
            gym = HomeGym(finished.size, latest?.name, active != null),
            notes = HomeNotes(counts.sumOf { it.noteCount }, channels.size),
        )
    }.flowOn(Dispatchers.Default)
}

internal fun homeMoney(accounts: List<Account>, txns: List<Txn>, today: LocalDate): HomeMoney {
    val overview = accounts.filter { it.includeInOverview }
    val primary = overview.firstOrNull { it.isPrimary }?.currencyCode
    val totals = totalsByCurrency(accounts, txns).entries.sortedBy { it.key != primary }
    val balances = totals.map { (currency, value) ->
        formatCents(value, currency, overview.first { it.currencyCode == currency }.decimalPrecision)
    }
    val soleCurrency = totals.singleOrNull()?.key
    val oldestAccountDate = overview.maxOfOrNull { it.createdAt.toLocalDate() }
    val horizon = today.minusDays(29)
    val chartStart = oldestAccountDate?.let { maxOf(it, horizon) } ?: today
    val relevant = txns.filter { txn -> overview.any { txn.effectOnAccount(it.id) != 0L } }
    val chartDays = java.time.temporal.ChronoUnit.DAYS.between(chartStart, today).toInt() + 1
    val series = if (soleCurrency != null && chartDays in 2..30 &&
        relevant.none { it.timestamp.toLocalDate() > today } &&
        relevant.any { it.timestamp.toLocalDate() > chartStart }
    ) {
        balanceSeriesForAccounts(overview, relevant, days = chartDays, today = today)
            .map { it.balanceCents }
            .takeIf { it.distinct().size > 1 }.orEmpty()
    } else {
        emptyList()
    }

    val monthSpending = soleCurrency?.let { currency ->
        val ids = overview.map { it.id }.toSet()
        val month = txns.filter { it.accountId in ids && it.timestamp.toLocalDate() <= today }
            .inMonth(YearMonth.from(today))
        formatCents(month.summarise().expenseCents, currency, overview.first().decimalPrecision)
    }

    val masked = totals.map { maskedAmount(it.key) }
    return HomeMoney(accounts.size, balances, overview.size == accounts.size, series, monthSpending, masked)
}
