package com.squid.orbit.feature.money.ui.more

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.data.*
import com.squid.orbit.feature.money.domain.asMoney
import com.squid.orbit.feature.money.ui.components.MoneySurface
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.*

private fun YearMonth.label() = format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH))
private fun Long.dayLabel() = LocalDate.ofEpochDay(this).format(DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH))
private fun CommitmentPayment.details(account: String) =
    "For " + YearMonth.parse(period).label() + "\n" + paidDay.dayLabel() + " · " + account

private fun String.cents(): Long? {
    if (!matches(Regex("[0-9]{1,10}([.,][0-9]{1,2})?"))) return null
    return replace(',', '.').toBigDecimal().movePointRight(2).longValueExact().takeIf { it > 0 }
}

@Composable
internal fun CommitmentsScreen(viewModel: com.squid.orbit.feature.money.ui.MoneyViewModel, onBack: () -> Unit, modifier: Modifier) {
    val ctx = LocalContext.current.applicationContext
    val dao = remember { MoneyDatabase.get(ctx).commitments() }
    val money by viewModel.state.collectAsState()
    val accounts = money.accounts.filter { it.currencyCode == "MYR" && it.decimalPrecision == 2 }
    var sourceId by rememberSaveable { mutableLongStateOf(0L) }
    fun payer(payment: CommitmentPayment): String {
        if (payment.txnId == null) return "Legacy payment · no account charged"
        val txn = money.txnOf(payment.txnId)
        return money.accounts.find { it.id == txn?.accountId }?.name ?: "Linked expense"
    }
    val rows by remember { dao.observe() }.collectAsState(emptyList())
    val today by produceState(YearMonth.now()) {
        while (true) { value = YearMonth.now(); delay(1000) }
    }
    var selectedMonth by rememberSaveable { mutableStateOf<String?>(null) }
    val month = maxOf(today, selectedMonth?.let { YearMonth.parse(it) } ?: today)
    val period = month.toString()
    val colors = OrbitTheme.colors
    val scope = rememberCoroutineScope()
    var panel by rememberSaveable { mutableStateOf("") }
    var id by rememberSaveable { mutableLongStateOf(0) }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var reverse by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var insufficient by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val selected = rows.find { it.item.id == id }
    fun write(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { action(); panel = "" }
            catch (e: CancellationException) { throw e }
            catch (_: com.squid.orbit.feature.money.data.CommitmentDao.InsufficientFunds) { insufficient = true }
            catch (_: Exception) { error = true }
            finally { busy = false }
        }
    }
    val available = rows.filter { it.item.startPeriod.orEmpty() <= period }
    val (closed, active) = available.partition { it.closed() }
    val groups = listOf(active, active.filter { it.due(period) > 0 },
        active.filter { it.payment(period) != null }, closed)
    val visible = if (filter == 3) emptyList() else groups[filter]
    fun history(record: CommitmentRecord) {
        id = record.item.id
        panel = "history"
    }
    fun undo(payment: CommitmentPayment) {
        id = payment.owner
        panel = "undo:${payment.period}"
    }
    UtilityScaffold("Commitments", null, colors.money, onBack, modifier) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            TextButton({ selectedMonth = month.minusMonths(1).toString() }, enabled = month > today) {
                Text("‹", fontSize = 24.sp, modifier = Modifier.semantics { contentDescription = "Previous month" })
            }
            TextButton({ selectedMonth = null }) { Text(month.label(), color = colors.textPrimary) }
            TextButton({ selectedMonth = month.plusMonths(1).toString() }) {
                Text("›", fontSize = 24.sp, modifier = Modifier.semantics { contentDescription = "Next month" })
            }
        }
        MoneySurface(Modifier.fillMaxWidth(), fill = com.squid.orbit.feature.money.ui.components.TuckYellow) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Baki perlu bayar", color = androidx.compose.ui.graphics.Color.Black)
                Text(active.sumOf { it.due(period) }.asMoney(), color = androidx.compose.ui.graphics.Color.Black,
                    fontSize = 26.sp, fontWeight = FontWeight.Black)
                Text("Baki hutang   " + active.sumOf { it.debt ?: 0L }.asMoney(),
                    color = androidx.compose.ui.graphics.Color.Black, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MoneySurface(Modifier.weight(1f), onClick = { id = 0; panel = "edit" },
                padding = PaddingValues(14.dp), contentAlignment = Alignment.Center) {
                Text("+ Add commitment", color = colors.textPrimary, fontWeight = FontWeight.Bold)
            }
            MoneySurface(Modifier.weight(.55f), onClick = { panel = "all" }, padding = PaddingValues(14.dp),
                contentAlignment = Alignment.Center,
                fill = androidx.compose.ui.graphics.Color(0xFFC7B9FF)) {
                Text("History", color = androidx.compose.ui.graphics.Color.Black, fontWeight = FontWeight.Bold)
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("All", "Due", "Paid", "Closed").forEachIndexed { i, label ->
                FilterChip(filter == i, { filter = i }, { Text("$label ${groups[i].size}") })
            }
        }
        Text("Tick to pay or pay ahead. Tap a name for history and settings.",
            color = colors.textSecondary, fontSize = 13.sp)
        if (visible.isEmpty() && closed.isEmpty()) {
            Spacer(Modifier.height(22.dp))
            Text(if (rows.isEmpty()) "Add a bill or loan to get started." else "No matching commitments.",
                color = colors.textPrimary)
        }
        visible.groupBy { it.item.category }.forEach { (category, records) ->
            val hasLoans = records.any { it.item.principal != null }
            val nameWeight = if (hasLoans) 1.2f else 2.2f
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(category, Modifier.weight(1f), color = colors.textPrimary, fontWeight = FontWeight.Black)
                Text("Due  " + records.sumOf { it.due(period) }.asMoney(),
                    color = colors.textPrimary, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(8.dp))
            MoneySurface(Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
                Column {
                    Row(Modifier.fillMaxWidth().background(colors.money.copy(alpha = .18f))
                        .heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (reverse) "Nama ↓" else "Nama ↑", Modifier.weight(nameWeight)
                            .clickable { reverse = !reverse }.padding(8.dp), fontSize = 12.sp,
                            color = colors.textPrimary, fontWeight = FontWeight.Bold)
                        val headings = if (hasLoans) listOf("Baki", "Bulanan") else listOf("Bulanan")
                        headings.forEach { t ->
                            Text(t, Modifier.weight(1f), fontSize = 12.sp, textAlign = TextAlign.End,
                                fontWeight = FontWeight.Bold, color = colors.textPrimary)
                        }
                        Text("Tick", Modifier.width(48.dp), fontSize = 12.sp, textAlign = TextAlign.Center,
                            fontWeight = FontWeight.Bold, color = colors.textPrimary)
                    }
                    (if (reverse) records.reversed() else records).forEach { record ->
                        val item = record.item
                        HorizontalDivider(color = colors.hairline)
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f).clickable { history(record) }.padding(vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(item.name, Modifier.weight(nameWeight).padding(horizontal = 8.dp),
                                    color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                if (hasLoans) Text(record.debt?.asMoney(false) ?: "—", Modifier.weight(1f),
                                    color = colors.textPrimary, textAlign = TextAlign.End, fontSize = 12.sp)
                                Text(item.monthly.asMoney(false), Modifier.weight(1f),
                                    color = colors.textPrimary, textAlign = TextAlign.End, fontSize = 12.sp)
                            }
                            Checkbox(checked = false, enabled = !busy,
                                modifier = Modifier.width(48.dp).semantics { contentDescription = "Pay ${item.name}" },
                                onCheckedChange = {
                                    id = item.id
                                    sourceId = 0L
                                    panel = "pay:${record.nextPeriod(month)}"
                                })
                        }
                        record.receiptsFor(month).forEach { payment ->
                            Row(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color(0xFFE1F7DE))
                                .padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Paid · " + payment.cents.asMoney(), color = androidx.compose.ui.graphics.Color.Black,
                                        fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    Text(payment.details(payer(payment)), color = androidx.compose.ui.graphics.Color(0xFF143824),
                                        fontSize = 12.sp, lineHeight = 17.sp)
                                }
                                TextButton({ undo(payment) }, enabled = !busy) {
                                    Text("Undo", color = androidx.compose.ui.graphics.Color.Black)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (closed.isNotEmpty()) {
            Spacer(Modifier.height(22.dp))
            Text("Completed & cancelled", fontWeight = FontWeight.Black, color = colors.textPrimary)
            closed.forEach { record ->
                val item = record.item
                val status = when {
                    record.debt == 0L -> "Paid off"
                    item.principal != null -> "Archived"
                    else -> "Cancelled"
                }
                val day = if (item.archived) item.stoppedDay else record.payments.maxOfOrNull { it.paidDay }
                Spacer(Modifier.height(10.dp))
                MoneySurface(Modifier.fillMaxWidth(), onClick = { history(record) }) {
                    Column {
                        Text(item.name, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                        Text(status + (day?.let { " · " + it.dayLabel() } ?: ""), color = colors.textSecondary)
                        Text("Total paid · " + record.payments.sumOf { it.cents }.asMoney(), color = colors.textPrimary)
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        Text("Amounts in RM. Baki shows the remaining loan debt.", color = colors.textSecondary, fontSize = 12.sp)
    }

    if (panel == "all") {
        val logs = rows.flatMap { record -> record.payments.map { record to it } }
        AlertDialog(onDismissRequest = { panel = "" }, title = { Text("Commitment history") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Total paid · " + logs.sumOf { it.second.cents }.asMoney())
                    if (logs.isEmpty()) Text("No payments yet")
                    logs.groupBy { it.second.period }.toSortedMap(reverseOrder()).forEach { (key, values) ->
                        Text(YearMonth.parse(key).label(), fontWeight = FontWeight.Black)
                        values.sortedByDescending { it.second.paidDay }.forEach { (record, payment) ->
                            HorizontalDivider()
                            Column(Modifier.fillMaxWidth().clickable { history(record) }.padding(vertical = 6.dp)) {
                                Text(record.item.name + " · " + payment.cents.asMoney(), fontWeight = FontWeight.Bold)
                                Text(payment.paidDay.dayLabel() + " · " + payer(payment), fontSize = 13.sp)
                            }
                        }
                    }
                }
            }, confirmButton = { TextButton({ panel = "" }) { Text("Close") } })
    }
    if (panel == "edit" && (id == 0L || selected != null)) {
        CommitmentEditor(selected, rows.map { it.item.category }.distinct(), busy, { panel = "" }) { item ->
            write {
                if (item.id == 0L) dao.create(item.copy(startPeriod = period)) else dao.update(item)
                filter = 0
            }
        }
    }
    if (panel.startsWith("pay:") && selected != null) {
        val target = YearMonth.parse(panel.substringAfter(':'))
        val amount = selected.due(target.toString())
        val source = accounts.find { it.id == sourceId }
        if (target < today || amount == 0L) {
            LaunchedEffect(panel) { panel = "" }
        } else AlertDialog(
            onDismissRequest = { if (!busy) panel = "" },
            title = { Text("Pay " + selected.item.name) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(amount.asMoney(), fontWeight = FontWeight.Black, fontSize = 24.sp)
                    Text((if (target > today) "Pay early for " else "For ") + target.label(), fontWeight = FontWeight.Bold)
                    Text("Choose an account · MYR")
                    if (accounts.isEmpty()) Text("Add a MYR account in More → Accounts first.")
                    accounts.forEach { account ->
                        val balance = com.squid.orbit.feature.money.domain.balanceOf(account, money.transactions)
                        val chosen = account.id == sourceId
                        MoneySurface(Modifier.fillMaxWidth(), padding = PaddingValues(10.dp),
                            onClick = { if (!busy) sourceId = account.id }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = chosen, onClick = null)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(account.name, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                                    Text(balance.asMoney(), color = colors.textSecondary)
                                    if (chosen) Text(if (balance < amount) "Insufficient funds" else "After: " + (balance - amount).asMoney(),
                                        color = if (balance < amount) MaterialTheme.colorScheme.error else colors.textPrimary)
                                }
                            }
                        }
                    }
                    Text("Records an expense in Orbit. No bank transfer is made.", fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton({
                    if (source != null && com.squid.orbit.feature.money.domain.balanceOf(source, money.transactions) < amount)
                        insufficient = true
                    else if (source != null) write { dao.pay(selected.item.id, target.toString(), source.id, amount); filter = 0 }
                }, enabled = !busy && source != null) { Text(if (target > today) "Confirm early payment" else "Confirm payment") }
            },
            dismissButton = { TextButton({ panel = "" }, enabled = !busy) { Text("Cancel") } },
        )
    }
    if (panel == "history" && selected != null) {
        val item = selected.item
        AlertDialog(onDismissRequest = { panel = "" }, title = { Text(item.name + " · History") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(item.category + " · " + item.monthly.asMoney() + " / month")
                    selected.debt?.let { Text("Baki hutang  " + it.asMoney()) }
                    Text("Total paid  " + selected.payments.sumOf { it.cents }.asMoney(), fontWeight = FontWeight.Bold)
                    if (selected.payments.isEmpty()) Text("No payments yet")
                    selected.payments.sortedByDescending { it.period }.forEach { payment ->
                        HorizontalDivider()
                        Text(payment.cents.asMoney(), fontWeight = FontWeight.Bold)
                        Text(payment.details(payer(payment)))
                        TextButton({ undo(payment) }) { Text("Undo payment") }
                    }
                }
            }, confirmButton = { TextButton({ panel = "" }) { Text("Close") } },
            dismissButton = { TextButton({ panel = "settings" }) { Text("Settings") } })
    }
    if (panel == "delete" && selected != null) {
        val item = selected.item
        AlertDialog(
            onDismissRequest = { if (!busy) panel = "settings" },
            title = { Text("Delete commitment?") },
            text = {
                Text("Permanently delete “${item.name}” and its payment history? " +
                    "Transactions and account balances will stay unchanged. This cannot be undone.")
            },
            confirmButton = {
                TextButton({
                    write {
                        dao.deleteCommitment(item.id)
                        filter = 0
                    }
                }, enabled = !busy) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ panel = "settings" }, enabled = !busy) { Text("Cancel") } }
        )
    }
    if (panel == "settings" && selected != null) {
        val item = selected.item
        AlertDialog(onDismissRequest = { panel = "" }, title = { Text("Settings · " + item.name) },
            text = {
                Column {
                    TextButton({ panel = "edit" }) { Text("Edit commitment") }
                    if (item.archived || selected.debt != 0L) {
                        TextButton({ panel = "archive" }) {
                            Text(when {
                                item.archived -> "Reactivate"
                                item.principal != null -> "Archive loan"
                                item.category.contains("subscription", true) -> "Cancel subscription"
                                else -> "Stop recurring bill"
                            })
                        }
                    }
                    TextButton({ panel = "delete" }, enabled = !busy) {
                        Text("Delete commitment", color = MaterialTheme.colorScheme.error)
                    }
                }
            }, confirmButton = { TextButton({ panel = "history" }) { Text("View history") } })
    }
    if ((panel.startsWith("undo:") || panel == "archive") && selected != null) {
        val undo = panel.startsWith("undo:")
        val receipt = selected.payment(panel.substringAfter(':'))
        val item = selected.item
        AlertDialog(onDismissRequest = { panel = "" },
            title = { Text(if (undo) "Undo payment?" else if (item.archived) "Reactivate commitment?" else "Stop commitment?") },
            text = { Text(if (undo && receipt != null) {
                val reversal = if (receipt.txnId == null) "No account was charged."
                    else "Delete the linked expense and return ${receipt.cents.asMoney()} to ${payer(receipt)}."
                "Remove the ${receipt.period} payment for ${item.name}? $reversal"
            } else if (undo) "Payment already removed."
                else "Payment history and transactions stay saved. This only changes tracking in Orbit.") },
            confirmButton = { TextButton({
                write {
                    if (undo) { if (receipt != null) dao.undo(receipt) }
                    else {
                        dao.update(item.copy(archived = !item.archived,
                            stoppedDay = if (item.archived) null else LocalDate.now().toEpochDay()))
                        filter = 0
                    }
                }
            }, enabled = !busy) { Text("Confirm") } },
            dismissButton = { TextButton({ panel = "" }) { Text("Cancel") } })
    }
    if (insufficient) AlertDialog(onDismissRequest = { insufficient = false },
        title = { Text("Insufficient funds") },
        text = { Text("Baki akaun tak cukup untuk bayaran ini. Pilih akaun lain atau tambah duit dahulu.") },
        confirmButton = { TextButton({ insufficient = false }) { Text("OK") } })
    if (error) AlertDialog(onDismissRequest = { error = false }, title = { Text("Could not save changes") },
        confirmButton = { TextButton({ error = false }) { Text("OK") } })
}

@Composable
private fun CommitmentEditor(record: CommitmentRecord?, categories: List<String>, busy: Boolean,
    close: () -> Unit, save: (Commitment) -> Unit) {
    val item = record?.item
    var name by rememberSaveable { mutableStateOf(item?.name.orEmpty()) }
    var category by rememberSaveable { mutableStateOf(item?.category ?: "Bills") }
    fun raw(n: Long?) = n?.let { BigDecimal.valueOf(it, 2).toPlainString() }.orEmpty()
    var monthly by rememberSaveable { mutableStateOf(raw(item?.monthly)) }
    var debt by rememberSaveable { mutableStateOf(raw(item?.principal)) }
    val paid = record?.payments?.sumOf { it.cents } ?: 0L
    val validDebt = debt.isBlank() || (debt.cents()?.let { it >= paid } == true)
    val keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    AlertDialog(onDismissRequest = close, title = { Text(if (item == null) "New commitment" else "Edit commitment") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(60) }, label = { Text("Nama") }, singleLine = true)
                OutlinedTextField(category, { category = it.take(40) }, label = { Text("Category") }, singleLine = true)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (listOf("Bills","Loans","Subscriptions") + categories).distinct().forEach { label ->
                        FilterChip(category == label, { category = label }, { Text(label) })
                    }
                }
                OutlinedTextField(monthly, { monthly = it }, keyboardOptions = keyboard, singleLine = true,
                    isError = monthly.isNotBlank() && monthly.cents() == null, label = { Text("Monthly (RM)") })
                OutlinedTextField(debt, { debt = it }, keyboardOptions = keyboard, singleLine = true,
                    isError = !validDebt, label = { Text("Opening debt (RM)") })
                Text(if (!validDebt) "Enter a positive amount at least equal to " + paid.asMoney()
                    else "Leave debt blank for recurring bills. Enter the balance before payments logged here. The final instalment is capped at the remaining debt.",
                    fontSize = 13.sp)
            }
        },
        confirmButton = { TextButton({
            save((item ?: Commitment(name = "", category = "", monthly = 0)).copy(
                name = name.trim(), category = category.trim(), monthly = monthly.cents()!!, principal = debt.cents()))
        }, enabled = !busy && name.isNotBlank() && category.isNotBlank() && monthly.cents() != null && validDebt) { Text("Save") } },
        dismissButton = { TextButton(close) { Text("Cancel") } })
}