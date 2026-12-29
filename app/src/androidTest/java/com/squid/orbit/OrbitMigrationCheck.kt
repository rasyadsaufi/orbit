package com.squid.orbit

import android.app.Instrumentation
import com.squid.orbit.feature.money.privacy.*
import com.squid.orbit.feature.notes.ui.protectedIds
import com.squid.orbit.feature.notes.data.Channel
import android.os.Bundle
import androidx.room.Room
import com.squid.orbit.feature.backup.data.NightfallBackup
import com.squid.orbit.feature.money.data.*
import com.squid.orbit.feature.gym.ui.home.JogStore
import java.io.File
import java.time.YearMonth
import kotlinx.coroutines.runBlocking

/** Run exclusively in the isolated .migrationcheck application. */
class OrbitMigrationCheck : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { start() }
    override fun onStart() {
        val result = Bundle()
        try {
            val ctx = targetContext
            check(ctx.packageName == "com.squid.orbit.migrationcheck")
            val stage = kotlin.io.path.createTempDirectory(ctx.cacheDir.toPath(), "check").toFile()
            val file = File(stage, "gym.db")
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use {
                it.execSQL("CREATE TABLE sample (id INTEGER PRIMARY KEY)")
                it.execSQL("INSERT INTO sample VALUES (1)")
            }
            NightfallBackup.prepare(ctx, file).invoke()
            val prefs = ctx.getSharedPreferences("nightfall", 0)
            check(prefs.edit().putLong("rest", 123).putString("assigned", "a,b").putInt("goal", 10).putBoolean("auto", true).commit())
            val original = prefs.all.toMap()
            val root = File(ctx.noBackupFilesDir, "nightfall").apply { mkdirs() }
            val route = File(root, "123.run")
            val draft = File(root, "draft")
            val points = List(8000) { "[3.1,101.7,null,$it,$it,false]" }.joinToString(",")
            val data = "[123,10,true,false,100,120,1,[$points]]"
            route.writeText(data)
            draft.writeText("[124,5,false,false,0,0,0,[]]")
            NightfallBackup.capture(ctx, file)
            check(prefs.edit().clear().commit())
            check(route.delete() && draft.delete())
            NightfallBackup.prepare(ctx, file).invoke()
            check(route.readText() == data && JogStore.decode(draft).id == 124L)
            check(prefs.all == original)
            NightfallBackup.open(file).use { db ->
                db.rawQuery("SELECT id FROM sample", null).use { check(it.moveToFirst() && it.getInt(0) == 1) }
            }
            val db = Room.inMemoryDatabaseBuilder(ctx, MoneyDatabase::class.java).build()
            runBlocking {
                val account = Account(id = 1, name = "Cash", colorArgb = 0)
                val dao = db.commitments()
                val ledger = db.moneyDao()
                ledger.insertAccount(account)
                dao.create(Commitment(id = 1, name = "Test", category = "Loans", monthly = 500, principal = 720))
                val month = YearMonth.now()
                suspend fun reject(period: YearMonth, cents: Long) {
                    check(runCatching { dao.pay(1, period.toString(), 1, cents) }.exceptionOrNull() is CommitmentDao.InsufficientFunds)
                }
                reject(month, 500)
                ledger.updateAccount(account.copy(openingBalanceCents = 499))
                reject(month, 500)
                check(ledger.transactionsForAccount(1).isEmpty() && dao.read(1)!!.payments.isEmpty())
                ledger.updateAccount(account.copy(openingBalanceCents = 500))
                dao.pay(1, month.toString(), 1, 500)
                reject(month.plusMonths(1), 220)
                check(dao.read(1)!!.debt == 220L)
                dao.undo(dao.read(1)!!.payments.single())
                check(ledger.transactionsForAccount(1).isEmpty() && dao.read(1)!!.debt == 720L)
            }
            db.close()
            val tree = listOf(Channel(id=1, name="Folder"), Channel(id=2, name="Chat", parentChannelId=1),
                Channel(id=3, name="Child", parentChannelId=2), Channel(id=4, name="Public"))
            check(protectedIds(tree, setOf(1L)) == setOf(1L, 2L, 3L))
            runBlocking {
                val privacy = MoneyPrivacy(ctx)
                val pin = "123456".toCharArray()
                if (!privacy.state.value.enabled) check(privacy.authenticate(PrivacyAction.ENABLE, pin) == null)
                check(privacy.authenticate(PrivacyAction.NOTES, "000000".toCharArray()) != null)
                check(privacy.authenticate(PrivacyAction.NOTES, pin) == null)
                check(privacy.state.value.hidden)
            }
            result.putString("result", "PASS PIN, nested locks, routes, draft, preferences, legacy, ledger, early payment and undo")
            finish(-1, result)
        } catch (e: Throwable) {
            result.putString("error", e.stackTraceToString().take(2500))
            finish(0, result)
        }
    }
}
