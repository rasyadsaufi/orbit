package com.squid.orbit.feature.money.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.TypeConverter
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

class MoneyConverters {
    @TypeConverter
    fun typeToString(value: TxnType): String = value.name

    /**
     * Stored as the enum name, so adding [TxnType.ADJUSTMENT] needed no schema
     * change — the column was already TEXT and no existing row can hold the new
     * value.
     */
    @TypeConverter
    fun stringToType(value: String): TxnType =
        runCatching { TxnType.valueOf(value) }.getOrDefault(TxnType.EXPENSE)

    @TypeConverter
    fun budgetTypeToString(value: BudgetType): String = value.name

    @TypeConverter
    fun stringToBudgetType(value: String): BudgetType =
        runCatching { BudgetType.valueOf(value) }.getOrDefault(BudgetType.EXPENSE)

    /**
     * A budget's category rules as a comma-separated list.
     *
     * A join table would be the textbook answer; at personal scale (a handful of
     * budgets, a few dozen categories) it would be a second table, a second DAO
     * and a second migration to express a list that is only ever read whole.
     */
    @TypeConverter
    fun longsToString(value: List<Long>): String = value.joinToString(",")

    @TypeConverter
    fun stringToLongs(value: String): List<Long> =
        value.split(",").mapNotNull { it.trim().toLongOrNull() }
}

/**
 * One DAO for the whole module.
 *
 * Everything the UI needs is derived in Kotlin from four observed lists rather than
 * from a pile of aggregate SQL. At personal-tracker scale (thousands of rows at
 * most) that is fast, and it keeps every total in one readable place —
 * `domain/MoneyCalc.kt` — instead of scattered across query strings.
 */
@Dao
interface MoneyDao {

    @Query("SELECT * FROM accounts ORDER BY sortOrder ASC, createdAt ASC")
    fun observeAccounts(): Flow<List<Account>>

    @Query("SELECT * FROM categories ORDER BY sortOrder ASC")
    fun observeCategories(): Flow<List<Category>>

    @Query("SELECT * FROM budgets ORDER BY startEpochDay DESC")
    fun observeBudgets(): Flow<List<Budget>>

    @Query("SELECT * FROM transactions ORDER BY timestamp DESC")
    fun observeTransactions(): Flow<List<Txn>>

    @Query("SELECT COUNT(*) FROM categories")
    suspend fun countCategories(): Int

    @Query("SELECT COUNT(*) FROM accounts")
    suspend fun countAccounts(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAccount(account: Account): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAccounts(accounts: List<Account>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategories(categories: List<Category>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategory(category: Category): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBudget(budget: Budget): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTxn(txn: Txn): Long

    /** Matches on the primary key, so an edit never becomes a second row. */
    @Update
    suspend fun updateTxn(txn: Txn)

    @Query("SELECT * FROM transactions WHERE id = :txnId LIMIT 1")
    suspend fun txnById(txnId: Long): Txn?

    @Update
    suspend fun updateAccount(account: Account)

    /** One transaction for the whole reorder, so the list never renders half-moved. */
    @Update
    suspend fun updateAccounts(accounts: List<Account>)

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM accounts")
    suspend fun maxAccountSortOrder(): Int

    @Update
    suspend fun updateBudget(budget: Budget)

    @Delete
    suspend fun deleteTxn(txn: Txn)

    @Delete
    suspend fun deleteBudget(budget: Budget)

    @Delete
    suspend fun deleteAccount(account: Account)

    @Query("UPDATE budgets SET featured = 0")
    suspend fun clearFeaturedBudgets()

    /** Exactly one primary account: cleared then set, inside one repository call. */
    @Query("UPDATE accounts SET isPrimary = 0")
    suspend fun clearPrimaryAccounts()

    @Query("SELECT * FROM accounts ORDER BY createdAt ASC LIMIT 1")
    suspend fun firstAccount(): Account?

    @Query("SELECT * FROM accounts WHERE id = :accountId LIMIT 1")
    suspend fun accountById(accountId: Long): Account?

    @Query("SELECT * FROM budgets WHERE id = :budgetId LIMIT 1")
    suspend fun budgetById(budgetId: Long): Budget?

    /** A deleted budget must not take its transactions with it. */
    @Query("UPDATE transactions SET budgetId = NULL WHERE budgetId = :budgetId")
    suspend fun detachBudgetFromTransactions(budgetId: Long)

    @Query("SELECT COUNT(*) FROM transactions WHERE accountId = :accountId OR toAccountId = :accountId")
    suspend fun countTransactionsForAccount(accountId: Long): Int

    /**
     * Every row that touches this account, for a one-shot balance read.
     *
     * The UI gets its balance from the observed list; this exists so the
     * repository can compute the *same* figure itself at write time rather than
     * trusting a number the screen passed in.
     */
    @Query("SELECT * FROM transactions WHERE accountId = :accountId OR toAccountId = :accountId")
    suspend fun transactionsForAccount(accountId: Long): List<Txn>

    /** Used when an account is removed: its history stays, unattached. */
    @Query("UPDATE transactions SET toAccountId = NULL WHERE toAccountId = :accountId")
    suspend fun detachTransferDestination(accountId: Long)
}
