package com.squid.orbit.feature.money.ui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Budget
import com.squid.orbit.feature.money.data.Category
import com.squid.orbit.feature.money.data.MoneyRepository
import com.squid.orbit.feature.money.data.Txn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.YearMonth

/**
 * One state object for the whole module: the four tables, observed live.
 *
 * Every screen derives what it needs from this with the functions in
 * `domain/MoneyCalc.kt`. That is deliberate — a single source means the balance on
 * the home screen, the month total on Transactions and the chart can never
 * disagree with each other.
 */
@Immutable
data class MoneyState(
    val ready: Boolean = false,
    val accounts: List<Account> = emptyList(),
    val categories: List<Category> = emptyList(),
    val budgets: List<Budget> = emptyList(),
    val transactions: List<Txn> = emptyList(),
) {
    /**
     * The budget promoted onto Money home, or null.
     *
     * No fallback to "the first budget" — *Hide from Money home* has to actually
     * hide, and a home screen quietly featuring a budget the user never chose is
     * worse than an empty slot that offers to create one.
     */
    val featuredBudget: Budget?
        get() = budgets.firstOrNull { it.featured }

    val expenseCategories: List<Category> get() = categories.filter { !it.forIncome }
    val incomeCategories: List<Category> get() = categories.filter { it.forIncome }

    /** The wallet new transactions default to. Null only when there are none. */
    val primaryAccount: Account?
        get() = accounts.firstOrNull { it.isPrimary } ?: accounts.firstOrNull()

    /** Wallets the user has kept in the Money home totals. */
    val overviewAccounts: List<Account> get() = accounts.filter { it.includeInOverview }

    fun accountOf(id: Long?): Account? = accounts.firstOrNull { it.id == id }
    fun categoryOf(id: Long?): Category? = categories.firstOrNull { it.id == id }
    fun budgetOf(id: Long?): Budget? = budgets.firstOrNull { it.id == id }
    fun txnOf(id: Long?): Txn? = transactions.firstOrNull { it.id == id }
}

class MoneyViewModel(private val repo: MoneyRepository) : ViewModel() {

    val state: StateFlow<MoneyState> = combine(
        repo.accounts,
        repo.categories,
        repo.budgets,
        repo.transactions,
    ) { accounts, categories, budgets, transactions ->
        MoneyState(
            ready = true,
            accounts = accounts,
            categories = categories,
            budgets = budgets,
            transactions = transactions,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MoneyState(),
    )

    /** Shared by Transactions so the chosen month survives a tab switch. */
    private val _selectedMonth = MutableStateFlow(YearMonth.now())
    val selectedMonth: StateFlow<YearMonth> = _selectedMonth.asStateFlow()

    init {
        viewModelScope.launch { repo.seedIfEmpty() }
    }

    fun selectMonth(month: YearMonth) {
        _selectedMonth.value = month
    }

    fun addTransaction(txn: Txn) = viewModelScope.launch { repo.addTransaction(txn) }

    /** Updates the row in place. See the repository for the correction rules. */
    fun updateTransaction(txn: Txn) = viewModelScope.launch { repo.updateTransaction(txn) }

    fun deleteTransaction(txn: Txn) = viewModelScope.launch { repo.deleteTransaction(txn) }

    fun addAccount(account: Account) = viewModelScope.launch { repo.addAccount(account) }

    /** Metadata only. The opening balance and creation date are never rewritten. */
    fun updateAccount(account: Account) = viewModelScope.launch { repo.updateAccount(account) }

    /**
     * Saves metadata and makes the account read [desiredBalanceCents] now,
     * recording the difference as a balance correction. See
     * [com.squid.orbit.feature.money.data.MoneyRepository.setAccountBalance].
     */
    fun setAccountBalance(account: Account, desiredBalanceCents: Long) =
        viewModelScope.launch { repo.setAccountBalance(account, desiredBalanceCents) }

    fun setPrimaryAccount(accountId: Long) =
        viewModelScope.launch { repo.setPrimaryAccount(accountId) }

    fun setIncludedInOverview(accountId: Long, included: Boolean) =
        viewModelScope.launch { repo.setIncludedInOverview(accountId, included) }

    fun reorderAccounts(orderedIds: List<Long>) =
        viewModelScope.launch { repo.reorderAccounts(orderedIds) }

    fun deleteAccount(account: Account) = viewModelScope.launch { repo.deleteAccount(account) }

    fun addCategory(category: Category) = viewModelScope.launch { repo.addCategory(category) }

    fun addBudget(budget: Budget) = viewModelScope.launch { repo.addBudget(budget) }

    fun updateBudget(budget: Budget) = viewModelScope.launch { repo.updateBudget(budget) }

    /** Removes the plan; the transactions behind it are kept and simply untagged. */
    fun deleteBudget(budget: Budget) = viewModelScope.launch { repo.deleteBudget(budget) }

    fun setBudgetFeatured(budgetId: Long, featured: Boolean) =
        viewModelScope.launch { repo.setBudgetFeatured(budgetId, featured) }

    class Factory(private val repo: MoneyRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(MoneyViewModel::class.java)) {
                "Unknown ViewModel: ${modelClass.name}"
            }
            return MoneyViewModel(repo) as T
        }
    }
}
