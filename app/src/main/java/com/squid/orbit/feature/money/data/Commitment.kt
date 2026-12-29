package com.squid.orbit.feature.money.data

import androidx.room.*
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "commitments")
data class Commitment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val category: String,
    val monthly: Long,
    val principal: Long? = null,
    val archived: Boolean = false,
    val startPeriod: String? = null,
    val stoppedDay: Long? = null,
)

@Entity(tableName = "commitment_payments", primaryKeys = ["owner", "period"],
    foreignKeys = [ForeignKey(entity = Commitment::class, parentColumns = ["id"],
        childColumns = ["owner"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = Txn::class, parentColumns = ["id"], childColumns = ["txnId"],
            onDelete = ForeignKey.RESTRICT)],
    indices = [Index(value = ["txnId"], unique = true)])
data class CommitmentPayment(val owner: Long, val period: String, val paidDay: Long, val cents: Long, val txnId: Long? = null)

data class CommitmentRecord(
    @Embedded val item: Commitment,
    @Relation(parentColumn = "id", entityColumn = "owner") val payments: List<CommitmentPayment>,
) {
    val debt get() = item.principal?.let { (it - payments.sumOf { p -> p.cents }).coerceAtLeast(0) }
    fun nextPeriod(from: YearMonth): YearMonth {
        val used = payments.mapTo(hashSetOf()) { it.period }
        var next = maxOf(from, item.startPeriod?.let { YearMonth.parse(it) } ?: from)
        while (next.toString() in used) next = next.plusMonths(1)
        return next
    }

    fun closed() = item.archived || debt == 0L

    fun receiptsFor(month: YearMonth) = payments.filter {
        it.period == month.toString() || YearMonth.from(LocalDate.ofEpochDay(it.paidDay)) == month
    }.sortedByDescending { it.period }

    fun payment(period: String) = payments.find { it.period == period }
    fun due(period: String): Long = if (item.archived || period < item.startPeriod.orEmpty() || payment(period) != null) 0
        else minOf(item.monthly, debt ?: item.monthly)
}

@Dao
abstract class CommitmentDao {
    @Transaction
    @Query("SELECT * FROM commitments ORDER BY category COLLATE NOCASE, name COLLATE NOCASE")
    abstract fun observe(): Flow<List<CommitmentRecord>>

    @Transaction
    @Query("SELECT * FROM commitments WHERE id = :id")
    abstract suspend fun read(id: Long): CommitmentRecord?

    @Insert abstract suspend fun create(item: Commitment)
    @Update abstract suspend fun update(item: Commitment)
    @Insert protected abstract suspend fun insertPayment(payment: CommitmentPayment)
    @Delete protected abstract suspend fun removePayment(payment: CommitmentPayment)

    @Query("SELECT EXISTS(SELECT 1 FROM commitment_payments WHERE txnId = :id)")
    abstract suspend fun linked(id: Long): Boolean

    class InsufficientFunds : IllegalStateException()

    @Query("SELECT * FROM transactions WHERE accountId = :id OR toAccountId = :id")
    protected abstract suspend fun ledger(id: Long): List<Txn>

    @Query("SELECT * FROM accounts WHERE id = :id")
    protected abstract suspend fun account(id: Long): Account?

    @Query("""SELECT id FROM categories WHERE forIncome = 0 AND
        (name = :category COLLATE NOCASE OR name = 'Bills' COLLATE NOCASE)
        ORDER BY CASE WHEN name = :category COLLATE NOCASE THEN 0 ELSE 1 END, id LIMIT 1""")
    protected abstract suspend fun expenseCategory(category: String): Long?

    @Insert protected abstract suspend fun insertExpense(txn: Txn): Long
    @Query("DELETE FROM transactions WHERE id = :txnId AND type = 'EXPENSE' AND amountCents = :amount")
    protected abstract suspend fun deleteExpense(txnId: Long, amount: Long): Int

    @Transaction
    open suspend fun pay(id: Long, period: String, accountId: Long, expected: Long) {
        val now = java.time.ZonedDateTime.now()
        check(YearMonth.parse(period) >= YearMonth.from(now))
        val record = checkNotNull(read(id))
        if (record.payment(period) != null) return
        check(record.due(period) == expected && expected > 0)
        val source = checkNotNull(account(accountId))
        check(source.currencyCode == "MYR" && source.decimalPrecision == 2)
        if (com.squid.orbit.feature.money.domain.balanceOf(source, ledger(source.id)) < expected)
            throw InsufficientFunds()
        val expense = record.expense(period, source.id, expenseCategory(record.item.category),
            now.toInstant().toEpochMilli())
        val txnId = insertExpense(expense)
        insertPayment(CommitmentPayment(id, period, now.toLocalDate().toEpochDay(), expected, txnId))
    }

    @Transaction
    open suspend fun deleteCommitment(id: Long) {
        clearReceipts(id)
        check(deleteItem(id) == 1)
    }

    @Query("DELETE FROM commitment_payments WHERE owner = :id")
    protected abstract suspend fun clearReceipts(id: Long)

    @Query("DELETE FROM commitments WHERE id = :id")
    protected abstract suspend fun deleteItem(id: Long): Int

    @Transaction
    open suspend fun undo(payment: CommitmentPayment) {
        val record = read(payment.owner) ?: return
        if (record.payment(payment.period) != payment) return
        removePayment(payment)
        // Pre-v6 payments never charged an account.
        payment.txnId?.let { check(deleteExpense(it, payment.cents) == 1) }
    }
}

internal fun CommitmentRecord.expense(period: String, accountId: Long, categoryId: Long?, time: Long): Txn {
    val amount = due(period)
    require(amount > 0)
    return Txn(type = TxnType.EXPENSE, amountCents = amount, accountId = accountId,
        categoryId = categoryId, title = item.name, notes = "Commitment · ${item.category} · $period",
        timestamp = time)
}
