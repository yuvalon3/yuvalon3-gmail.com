package com.ayelet.brides

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.ayelet.brides.data.Store
import com.ayelet.brides.logic.Scheduler
import com.ayelet.brides.ui.Brand
import com.ayelet.brides.ui.BrandTheme
import com.ayelet.brides.ui.BrideDetailScreen
import com.ayelet.brides.ui.BrideEditScreen
import com.ayelet.brides.ui.BridesScreen
import com.ayelet.brides.ui.CalendarScreen
import com.ayelet.brides.ui.SettingsScreen
import com.ayelet.brides.ui.TodayScreen

/** Screens shown on top of the tabs. */
sealed class Route {
    data class Detail(val id: String) : Route()
    data class Edit(val id: String?, val prefillName: String = "", val linkEventId: Long? = null) : Route()
}

class Nav {
    var tab by mutableStateOf(0)
    var stack by mutableStateOf<List<Route>>(emptyList())
    fun push(r: Route) { stack = stack + r }
    fun pop() { stack = stack.dropLast(1) }
    fun replaceTop(r: Route) { stack = stack.dropLast(1) + r }
}

class MainActivity : ComponentActivity() {
    companion object { const val EXTRA_BRIDE = "bride_id" }

    private val nav = Nav()

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        Store.calendarVersion++
        Thread { Scheduler.rescheduleAll(this) }.start()
    }

    fun requestPermissions() {
        val perms = mutableListOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        permLauncher.launch(perms.toTypedArray())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Store.load(this)
        handleIntent(intent)
        val prefs = getSharedPreferences("app", MODE_PRIVATE)
        if (!prefs.getBoolean("asked_perms", false)) {
            prefs.edit().putBoolean("asked_perms", true).apply()
            requestPermissions()
        }
        setContent { BrandTheme { App(nav, ::requestPermissions) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        Store.calendarVersion++
        Thread { Scheduler.rescheduleAll(this) }.start()
    }

    private fun handleIntent(i: Intent?) {
        val id = i?.getStringExtra(EXTRA_BRIDE) ?: return
        i.removeExtra(EXTRA_BRIDE)
        if (Store.bride(id) != null) { nav.stack = listOf(Route.Detail(id)) }
    }
}

@Composable
fun App(nav: Nav, requestPermissions: () -> Unit) {
    val top = nav.stack.lastOrNull()
    BackHandler(enabled = top != null || nav.tab != 0) {
        if (top != null) nav.pop() else nav.tab = 0
    }
    when (top) {
        is Route.Detail -> { BrideDetailScreen(top.id, nav); return }
        is Route.Edit -> { BrideEditScreen(top, nav); return }
        null -> {}
    }
    val tabs = listOf(
        Triple("היום", Icons.Filled.Home, 0),
        Triple("כלות", Icons.Filled.Favorite, 1),
        Triple("יומן", Icons.Filled.DateRange, 2),
        Triple("הגדרות", Icons.Filled.Settings, 3),
    )
    Scaffold(
        containerColor = Brand.BlushLight,
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                tabs.forEach { (label, icon, i) ->
                    NavigationBarItem(
                        selected = nav.tab == i,
                        onClick = { nav.tab = i },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Brand.GoldDark,
                            selectedTextColor = Brand.GoldDark,
                            indicatorColor = Brand.Blush,
                        ),
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad)) {
            when (nav.tab) {
                0 -> TodayScreen(nav, requestPermissions)
                1 -> BridesScreen(nav)
                2 -> CalendarScreen(nav)
                else -> SettingsScreen(requestPermissions)
            }
        }
    }
}
