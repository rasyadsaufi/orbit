package com.squid.orbit

import com.squid.orbit.feature.money.privacy.LocalMoneyPrivacy
import com.squid.orbit.feature.money.privacy.MoneyPrivacy
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.graphics.Color
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.squid.orbit.core.designsystem.theme.HomeAppearance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.navigation.OrbitApp
import kotlinx.coroutines.launch

/**
 * Orbit is a single-activity Compose app. The activity does nothing but go
 * edge-to-edge and hand control to [OrbitApp]; all structure lives in Compose.
 *
 * ## The one restart
 *
 * [restart] exists for exactly one caller: finishing a restore. Replacing the
 * three module databases leaves Room holding closed handles to files that are no
 * longer the files it opened, and no amount of care above that makes the stale
 * singletons safe to keep using. Rather than build a reset path through three
 * modules this feature is not allowed to touch, the app relaunches — which is
 * also the behaviour a person expects after putting a backup back, and which the
 * restore screen says out loud before they agree to it.
 */
class MainActivity : ComponentActivity() {
    private val moneyPrivacy by lazy {
        MoneyPrivacy(applicationContext, hideForRelaunch = intent.getBooleanExtra("hideRestoredAmounts", false))
    }
    private val screenLockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) moneyPrivacy.lockNow()
        }
    }

    override fun onStart() {
        super.onStart()
        moneyPrivacy.foreground()
    }

    override fun onStop() {
        moneyPrivacy.background()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        androidx.core.content.ContextCompat.registerReceiver(
            this, screenLockReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        setContent {
            OrbitTheme(manageSystemBars = false) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalMoneyPrivacy provides moneyPrivacy,
                ) {
                    HomeAppearance { themeMode, onThemeChange ->
                        OrbitApp(onRestartApp = ::restart, themeMode = themeMode, onThemeChange = onThemeChange)
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        unregisterReceiver(screenLockReceiver)
        super.onDestroy()
    }

    /** Relaunches Orbit from scratch. Only a completed restore calls this. */
    private fun restart() {
        lifecycleScope.launch {
            runCatching { moneyPrivacy.hideAfterRestore() }
            relaunch()
        }
    }

    private fun relaunch() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            putExtra("hideRestoredAmounts", true)
        }
        startActivity(intent)
        finish()
        // The process goes too: Room's database singletons are per-process, and
        // a new task in the old process would hand the new screens the closed
        // instances the restore left behind.
        Process.killProcess(Process.myPid())
    }
}
