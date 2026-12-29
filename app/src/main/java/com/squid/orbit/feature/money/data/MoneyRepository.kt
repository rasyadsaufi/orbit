package com.squid.orbit.feature.money.data

import androidx.room.withTransaction
import com.squid.orbit.feature.money.domain.balanceCorrection
import com.squid.orbit.feature.money.domain.balanceOf
import kotlinx.coroutines.flow.Flow

/**
 * A thin seam over the DAO. It exists for three reasons only: first-run seeding,
 * the few operations that must be atomic across rows (primary account, featured
 * budget, safe account deletion, a balance correction), and giving the ViewModel
 * something that is not a Room type to talk to.
 *
 * It holds the database rather than only the DAO so multi-row writes can run
 * inside one `withTransaction` — a corrected balance must never be observable
 * half-applied.
 */
class MoneyRepository(private val db: MoneyDatabase) {

    private val dao: MoneyDao = db.moneyDao()

    val accounts: Flow<List<Account>> = dao.observeAccounts()
    val categories: Flow<List<Category>> = dao.observeCategories()
    val budgets: Flow<List<Budget>> = dao.observeBudgets()
    val transactions: Flow<List<Txn>> = dao.observeTransactions()

    /**
     * Idempotent. Runs on every start and does nothing once there is data, so a
     * user who deletes every category does not get them silently resurrected —
     * only a genuinely empty table is seeded.
     */
    suspend fun seedIfEmpty() {
        if (dao.countCategories() == 0 && dao.countAccounts() == 0) {
            dao.insertCategories(DefaultMoneyData.categories)
            dao.insertAccount(DefaultMoneyData.starterAccount)
        }
    }

    suspend fun addTransaction(txn: Txn): Long = dao.insertTxn(txn)

    /**
     * Saves an edit to an existing row. The id is taken from the stored record,
     * so saving can only ever update — never insert a near-duplicate beside it.
     *
     * A balance correction is protected here rather than only in the editor: it
     * exists to reconcile what a wallet holds, so letting an edit restate its
     * amount, its kind or its account would silently move a balance the user
     * already reconciled. Its date, title and notes stay editable.
     */
    suspend fun updateTransaction(txn: Txn) {
        val stored = dao.txnById(txn.id) ?: return
        val safe = if (stored.type == TxnType.ADJUSTMENT) {
            txn.copy(
                id = stored.id,
                type = stored.type,
                amountCents = stored.amountCents,
                accountId = stored.accountId,
                toAccountId = null,
                categoryId = null,
                budgetId = null,
            )
        } else {
            txn.copy(id = stored.id)
        }
        dao.updateTxn(safe)
    }

    suspend fun deleteTransaction(txn: Txn) = dao.deleteTxn(txn)

    // ------------------------------------------------------------- accounts

    /**
     * The first account ever created becomes primary automatically; after that,
     * a new account joins as an ordinary one and primary is an explicit choice.
     *
     * A new account's `openingBalanceCents` is the balance the user says the
     * wallet holds today: it is the account's starting position, so the wallet
     * reads that figure immediately with no transaction, and income stays zero.
     */
    suspend fun addAccount(account: Account): Long = db.withTransaction {
        val isFirst = dao.countAccounts() == 0
        val toInsert = account.copy(
            isPrimary = account.isPrimary || isFirst,
            createdAt = if (account.createdAt == 0L) System.currentTimeMillis() else account.createdAt,
            updatedAt = System.currentTimeMillis(),
            // New wallets join the end of the manual order.
            sortOrder = dao.maxAccountSortOrder() + 1,
        )
        if (toInsert.isPrimary) dao.clearPrimaryAccounts()
        dao.insertAccount(toInsert)
    }

    /**
     * Saves an account's metadata. **The opening balance is not editable here** —
     * whatever the caller passes is discarded in favour of the stored value, so
     * no edit screen can retroactively restate what the wallet started with.
     * Use [setAccountBalance] to change what it holds now.
     */
    suspend fun updateAccount(account: Account) = db.withTransaction {
        val stored = dao.accountById(account.id) ?: return@withTransaction
        dao.updateAccount(
            account.copy(
                openingBalanceCents = stored.openingBalanceCents,
                createdAt = stored.createdAt,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    /**
     * Saves an account's metadata **and** makes its balance equal
     * [desiredBalanceCents], in one transaction.
     *
     * The difference between what the ledger says and what the user typed is
     * written as a single signed `ADJUSTMENT` row — a balance correction. Nothing
     * historical moves: no income is rewritten, no expense is rewritten, no
     * transfer is touched, and the opening balance stays exactly as it was.
     *
     * The current balance is read here, inside the transaction, from the stored
     * account and its own rows — not taken from the screen — so a stale UI can
     * never write a wrong correction. A delta of zero writes nothing.
     *
     * @return the correction written, in cents; 0 when none was needed.
     */
    suspend fun setAccountBalance(account: Account, desiredBalanceCents: Long): Long =
        db.withTransaction {
            val stored = dao.accountById(account.id) ?: return@withTransaction 0L
            val current = balanceOf(stored, dao.transactionsForAccount(stored.id))

            dao.updateAccount(
                account.copy(
                    openingBalanceCents = stored.openingBalanceCents,
                    createdAt = stored.createdAt,
                    updatedAt = System.currentTimeMillis(),
                ),
            )

            val delta = desiredBalanceCents - current
            if (delta != 0L) dao.insertTxn(balanceCorrection(stored.id, delta))
            delta
        }

    suspend fun setPrimaryAccount(accountId: Long) {
        dao.clearPrimaryAccounts()
        val account = dao.accountById(accountId) ?: return
        dao.updateAccount(account.copy(isPrimary = true, updatedAt = System.currentTimeMillis()))
    }

    /**
     * Rewrites every row's [Account.sortOrder] from the given id order.
     *
     * Positions are reassigned densely (0, 1, 2…) rather than patched, so the
     * order can never drift into duplicates or gaps, and the whole list is
     * written in one `@Update` so the UI never observes a half-moved state.
     */
    suspend fun reorderAccounts(orderedIds: List<Long>) {
        val distinct = orderedIds.distinct()
        val now = System.currentTimeMillis()
        val moved = distinct.mapIndexedNotNull { index, id ->
            dao.accountById(id)
                ?.takeIf { it.sortOrder != index }
                ?.copy(sortOrder = index, updatedAt = now)
        }
        if (moved.isNotEmpty()) dao.updateAccounts(moved)
    }

    suspend fun setIncludedInOverview(accountId: Long, included: Boolean) {
        val account = dao.accountById(accountId) ?: return
        dao.updateAccount(
            account.copy(includeInOverview = included, updatedAt = System.currentTimeMillis()),
        )
    }

    suspend fun transactionCountFor(accountId: Long): Int =
        dao.countTransactionsForAccount(accountId)

    /**
     * Deleting an account never deletes financial history.
     *
     * Transfers that pointed *into* this account have their destination cleared
     * so they stop referencing a row that no longer exists; the transactions
     * themselves, and their amounts, remain. If the deleted account was primary,
     * the oldest surviving account inherits the flag — and if none survives, the
     * app is legitimately in the "no primary account" state, which the UI handles.
     */
    suspend fun deleteAccount(account: Account) {
        dao.detachTransferDestination(account.id)
        dao.deleteAccount(account)
        if (account.isPrimary) {
            dao.firstAccount()?.let { next ->
                dao.updateAccount(next.copy(isPrimary = true, updatedAt = System.currentTimeMillis()))
            }
        }
    }

    // ------------------------------------------------------- categories etc.

    suspend fun addCategory(category: Category): Long = dao.insertCategory(category)

    suspend fun addBudget(budget: Budget): Long {
        if (budget.featured) dao.clearFeaturedBudgets()
        return dao.insertBudget(
            budget.copy(
                createdAt = if (budget.createdAt == 0L) System.currentTimeMillis() else budget.createdAt,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    /**
     * Saves an edited budget. Featured is exclusive, so promoting this one demotes
     * whatever held the Money home slot before it.
     *
     * Nothing here touches the transaction table: changing a budget's amount,
     * period or category rules only changes *what counts*, and progress is
     * recomputed from the ledger on read (see `domain/BudgetCalc.kt`).
     */
    suspend fun updateBudget(budget: Budget) {
        if (budget.featured) dao.clearFeaturedBudgets()
        dao.updateBudget(budget.copy(updatedAt = System.currentTimeMillis()))
    }

    /**
     * Deleting a budget deletes the plan, never the spending.
     *
     * Every transaction that was tagged to it has its `budgetId` cleared first, so
     * no row is left pointing at a budget that no longer exists — the amounts,
     * dates, accounts and categories all stay exactly where they were, and account
     * balances do not move.
     */
    suspend fun deleteBudget(budget: Budget) {
        dao.detachBudgetFromTransactions(budget.id)
        dao.deleteBudget(budget)
    }

    /** Promotes one budget onto Money home, or clears the slot entirely. */
    suspend fun setBudgetFeatured(budgetId: Long, featured: Boolean) {
        val budget = dao.budgetById(budgetId) ?: return
        if (featured) dao.clearFeaturedBudgets()
        dao.updateBudget(
            budget.copy(featured = featured, updatedAt = System.currentTimeMillis()),
        )
    }
}
