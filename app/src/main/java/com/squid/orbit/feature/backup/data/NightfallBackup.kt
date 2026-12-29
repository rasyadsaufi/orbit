package com.squid.orbit.feature.backup.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.squid.orbit.feature.gym.ui.home.JogStore
import java.io.File
import org.json.JSONObject

/** Only the staged copy carries this table. Keep routes inside the verified Gym payload. */
internal object NightfallBackup {
    private val namePattern = Regex("[0-9]+[.]run|draft")
    internal fun open(file: File) = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).apply {
        rawQuery("PRAGMA journal_mode=DELETE", null).use { check(it.moveToFirst() && it.getString(0).equals("delete", true)) }
    }

    fun capture(context: Context, file: File) = JogStore.serialized {
        val prefs = context.getSharedPreferences("nightfall", 0)
        val root = File(context.noBackupFilesDir, "nightfall")
        open(file).use { db ->
            db.beginTransaction()
            try {
                db.execSQL("CREATE TABLE orbit_nightfall (name TEXT, part INTEGER, data BLOB, PRIMARY KEY(name, part))")
                fun put(name: String, part: Int, bytes: ByteArray) =
                    db.execSQL("INSERT INTO orbit_nightfall VALUES (?, ?, ?)", arrayOf(name, part, bytes))
                put("settings", 0, JSONObject(prefs.all).toString().toByteArray())
                if (root.exists()) for (route in checkNotNull(root.listFiles())) {
                    if (!route.name.matches(namePattern)) continue
                    JogStore.decode(route)
                    route.inputStream().buffered().use { input ->
                        var part = 0
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            put(route.name, part++, buffer.copyOf(count))
                        }
                    }
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
    }

    fun prepare(context: Context, file: File): () -> Unit {
        val incoming = File(file.parentFile, "incoming-routes")
        val prefs = context.getSharedPreferences("nightfall", 0)
        val edit = prefs.edit().clear()
        open(file).use { db ->
            db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='orbit_nightfall'", null).use {
                if (!it.moveToFirst()) return {}
            }
            check(incoming.mkdir())
            var settings = false
            db.rawQuery("SELECT name, part, data FROM orbit_nightfall ORDER BY name, part", null).use { rows ->
                var last = ""
                var expected = 0
                while (rows.moveToNext()) {
                    val name = rows.getString(0)
                    if (name != last) { last = name; expected = 0 }
                    check(rows.getLong(1) == expected++.toLong())
                    val bytes = rows.getBlob(2)
                    if (name == "settings") {
                        check(!settings)
                        settings = true
                        val obj = JSONObject(String(bytes, Charsets.UTF_8))
                        for (key in obj.keys()) when (key) {
                            "rest" -> edit.putLong(key, obj.getLong(key))
                            "auto" -> edit.putBoolean(key, obj.getBoolean(key))
                            "goal" -> edit.putInt(key, obj.getInt(key))
                            "assigned" -> edit.putString(key, obj.getString(key))
                            else -> error("Unsupported Nightfall preference")
                        }
                    } else {
                        require(name.matches(namePattern))
                        File(incoming, name).appendBytes(bytes)
                    }
                }
            }
            check(settings)
            for (route in checkNotNull(incoming.listFiles())) {
                val track = JogStore.decode(route)
                require(route.name == "draft" || route.name == "${track.id}.run")
            }
            db.execSQL("DROP TABLE orbit_nightfall")
        }
        return {
            JogStore.serialized {
                check(JogStore.live.value == null) { "Finish the current run before restoring Gym." }
                val root = File(context.noBackupFilesDir, "nightfall")
                val previous = File(incoming.parentFile, "previous-routes")
                val hadRoutes = root.exists()
                if (hadRoutes) check(root.renameTo(previous))
                try {
                    check(incoming.renameTo(root))
                    check(edit.commit())
                } catch (e: Exception) {
                    if (root.exists()) check(root.renameTo(incoming))
                    if (hadRoutes) check(previous.renameTo(root))
                    throw e
                }
            }
        }
    }
}
