package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CandlestickChart
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.CandlestickChart
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.trading.TradeManager
import com.example.notification.SetupNotificationManager
import com.example.ui.screens.ScannerScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SetupDetailScreen
import com.example.ui.screens.TradesScreen
import com.example.ui.theme.OsflScannerTheme
import com.example.ui.theme.OsflTheme
import com.example.ui.viewmodel.ScannerViewModel
import com.example.ui.viewmodel.SettingsViewModel
import com.example.ui.viewmodel.SetupDetailViewModel
import com.example.ui.viewmodel.TradesViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import javax.inject.Inject

@Serializable
object ScannerRoute

@Serializable
object TradesRoute

@Serializable
object SettingsRoute

@Serializable
data class SetupDetailRoute(val setupId: String)

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var tradeManager: TradeManager

    private var pendingDeepLinkSetupId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingDeepLinkSetupId = intent?.getStringExtra(SetupNotificationManager.EXTRA_SETUP_ID)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val hasOpenTrades = runCatching {
                        tradeManager.allTradesFlow.first().any { it.isOpen }
                    }.getOrDefault(false)
                    if (hasOpenTrades) {
                        runCatching { tradeManager.refreshOpenTradesWithLivePrices() }
                    }
                    delay(3_000L)
                }
            }
        }

        setContent {
            OsflScannerTheme {
                OsflRootApp(
                    deepLinkSetupId = pendingDeepLinkSetupId,
                    onConsumeDeepLink = { pendingDeepLinkSetupId = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val setupId = intent.getStringExtra(SetupNotificationManager.EXTRA_SETUP_ID)
        if (!setupId.isNullOrBlank()) {
            pendingDeepLinkSetupId = setupId
        }
    }
}

@Composable
fun OsflRootApp(
    deepLinkSetupId: String?,
    onConsumeDeepLink: () -> Unit,
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination
    val showBottomBar = currentDest?.hasRoute<SetupDetailRoute>() != true

    LaunchedEffect(deepLinkSetupId) {
        if (!deepLinkSetupId.isNullOrBlank()) {
            navController.navigate(SetupDetailRoute(deepLinkSetupId))
            onConsumeDeepLink()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = OsflTheme.colors.bg,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (showBottomBar) {
                NavigationBar(
                    containerColor = OsflTheme.colors.surface,
                    contentColor = OsflTheme.colors.fg,
                    windowInsets = WindowInsets.navigationBars,
                ) {
                    val onScanner = currentDest?.hasRoute<ScannerRoute>() == true
                    val onTrades = currentDest?.hasRoute<TradesRoute>() == true
                    val onSettings = currentDest?.hasRoute<SettingsRoute>() == true

                    NavigationBarItem(
                        selected = onScanner,
                        onClick = {
                            navController.navigate(ScannerRoute) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = if (onScanner) Icons.Filled.CandlestickChart else Icons.Outlined.CandlestickChart,
                                contentDescription = stringResource(R.string.nav_scanner),
                            )
                        },
                        label = { Text(stringResource(R.string.nav_scanner)) },
                        modifier = Modifier.testTag("nav_scanner"),
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = OsflTheme.colors.bg,
                            selectedTextColor = OsflTheme.colors.fg,
                            indicatorColor = OsflTheme.colors.fg,
                            unselectedIconColor = OsflTheme.colors.muted,
                            unselectedTextColor = OsflTheme.colors.muted,
                        ),
                    )

                    NavigationBarItem(
                        selected = onTrades,
                        onClick = {
                            navController.navigate(TradesRoute) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = if (onTrades) Icons.Filled.AccountBalanceWallet else Icons.Outlined.AccountBalanceWallet,
                                contentDescription = stringResource(R.string.nav_trades),
                            )
                        },
                        label = { Text(stringResource(R.string.nav_trades)) },
                        modifier = Modifier.testTag("nav_trades"),
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = OsflTheme.colors.bg,
                            selectedTextColor = OsflTheme.colors.fg,
                            indicatorColor = OsflTheme.colors.fg,
                            unselectedIconColor = OsflTheme.colors.muted,
                            unselectedTextColor = OsflTheme.colors.muted,
                        ),
                    )

                    NavigationBarItem(
                        selected = onSettings,
                        onClick = {
                            navController.navigate(SettingsRoute) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = if (onSettings) Icons.Filled.Settings else Icons.Outlined.Settings,
                                contentDescription = stringResource(R.string.nav_settings),
                            )
                        },
                        label = { Text(stringResource(R.string.nav_settings)) },
                        modifier = Modifier.testTag("nav_settings"),
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = OsflTheme.colors.bg,
                            selectedTextColor = OsflTheme.colors.fg,
                            indicatorColor = OsflTheme.colors.fg,
                            unselectedIconColor = OsflTheme.colors.muted,
                            unselectedTextColor = OsflTheme.colors.muted,
                        ),
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = ScannerRoute,
            modifier = Modifier.fillMaxSize(),
        ) {
            composable<ScannerRoute> {
                val vm: ScannerViewModel = hiltViewModel()
                ScannerScreen(
                    viewModel = vm,
                    onOpenSetupDetail = { setupId ->
                        navController.navigate(SetupDetailRoute(setupId))
                    },
                    modifier = Modifier.padding(innerPadding),
                )
            }
            composable<TradesRoute> {
                val vm: TradesViewModel = hiltViewModel()
                TradesScreen(
                    viewModel = vm,
                    onOpenSetupDetail = { setupId ->
                        navController.navigate(SetupDetailRoute(setupId))
                    },
                    modifier = Modifier.padding(innerPadding),
                )
            }
            composable<SettingsRoute> {
                val vm: SettingsViewModel = hiltViewModel()
                SettingsScreen(
                    viewModel = vm,
                    modifier = Modifier.padding(innerPadding),
                )
            }
            composable<SetupDetailRoute> {
                val vm: SetupDetailViewModel = hiltViewModel()
                SetupDetailScreen(
                    viewModel = vm,
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}
