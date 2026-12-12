package com.phonebudget.tracker.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.phonebudget.tracker.AppContainer
import com.phonebudget.tracker.ui.screens.CategoriesScreen
import com.phonebudget.tracker.ui.screens.DashboardScreen
import com.phonebudget.tracker.ui.screens.EditorScreen
import com.phonebudget.tracker.ui.screens.ImageViewerScreen
import com.phonebudget.tracker.ui.screens.InboxScreen
import com.phonebudget.tracker.ui.screens.SettingsScreen
import com.phonebudget.tracker.ui.screens.TransactionsScreen
import kotlinx.coroutines.flow.MutableStateFlow

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("dashboard", "Overview", Icons.Filled.Home),
    Tab("inbox", "Inbox", Icons.Filled.Email),
    Tab("transactions", "History", Icons.AutoMirrored.Filled.List),
    Tab("settings", "Settings", Icons.Filled.Settings),
)

@Composable
fun AppRoot(
    container: AppContainer,
    navRequests: MutableStateFlow<String?>,
    importing: MutableStateFlow<Int>,
    onImportUris: (List<Uri>, String) -> Unit,
) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val reviewCount by container.repo.needsReviewCount.collectAsStateWithLifecycle(0)
    val request by navRequests.collectAsStateWithLifecycle()
    val importCount by importing.collectAsStateWithLifecycle()

    LaunchedEffect(request) {
        val r = request ?: return@LaunchedEffect
        navRequests.value = null
        nav.navigate(r) { launchSingleTop = true }
    }

    fun goTab(r: String) = nav.navigate(r) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    Scaffold(
        bottomBar = {
            if (tabs.any { it.route == route }) {
                NavigationBar {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = route == tab.route,
                            onClick = { goTab(tab.route) },
                            icon = {
                                if (tab.route == "inbox" && reviewCount > 0) {
                                    BadgedBox(badge = { Badge { Text(reviewCount.toString()) } }) { Icon(tab.icon, null) }
                                } else {
                                    Icon(tab.icon, null)
                                }
                            },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        val bottom = PaddingValues(bottom = padding.calculateBottomPadding())
        NavHost(
            navController = nav,
            startDestination = "dashboard",
            modifier = Modifier
                .padding(bottom)
                .consumeWindowInsets(bottom),
        ) {
            composable("dashboard") {
                DashboardScreen(
                    container = container,
                    onOpenTx = { nav.navigate("edit/$it") },
                    onOpenInbox = { goTab("inbox") },
                    onOpenSettings = { goTab("settings") },
                    onSeeAll = { goTab("transactions") },
                )
            }
            composable("inbox") {
                InboxScreen(container = container, onOpenTx = { nav.navigate("edit/$it") })
            }
            composable("transactions") {
                TransactionsScreen(
                    container = container,
                    onOpenTx = { nav.navigate("edit/$it") },
                    onAddManual = { nav.navigate("edit/0") },
                    onImportUris = onImportUris,
                )
            }
            composable("settings") {
                SettingsScreen(container = container, onOpenCategories = { nav.navigate("categories") })
            }
            composable("categories") {
                CategoriesScreen(container = container, onBack = { nav.popBackStack() })
            }
            composable("edit/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                EditorScreen(
                    container = container,
                    id = entry.arguments?.getLong("id") ?: 0L,
                    onBack = { if (!nav.popBackStack()) goTab("dashboard") },
                    onOpenImage = { name -> nav.navigate("image/$name") },
                )
            }
            composable("image/{name}") { entry ->
                ImageViewerScreen(name = entry.arguments?.getString("name").orEmpty(), onBack = { nav.popBackStack() })
            }
        }
    }

    if (importCount > 0) {
        Dialog(onDismissRequest = {}) {
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(
                    Modifier.padding(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(28.dp))
                    Text(if (importCount == 1) "Reading receipt…" else "Reading $importCount receipts…")
                }
            }
        }
    }
}
