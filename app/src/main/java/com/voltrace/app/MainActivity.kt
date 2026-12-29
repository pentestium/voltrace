package com.voltrace.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBar
import com.voltrace.app.ui.AlertsScreen
import com.voltrace.app.ui.AppsScreen
import com.voltrace.app.ui.BlocklistsScreen
import com.voltrace.app.ui.CamerasScreen
import com.voltrace.app.ui.InsightsScreen
import com.voltrace.app.ui.OutageScreen
import com.voltrace.app.ui.RecapScreen
import com.voltrace.app.ui.RulesScreen
import com.voltrace.app.ui.SmbScreen
import com.voltrace.app.ui.SpeedScreen
import com.voltrace.app.ui.ToolsScreen
import com.voltrace.app.ui.TroubleScreen
import com.voltrace.app.ui.CapturesScreen
import com.voltrace.app.ui.ConnectionsScreen
import com.voltrace.app.ui.DetailScreen
import com.voltrace.app.ui.VoltraceTheme
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            VoltraceTheme {
                VoltraceApp()
            }
        }
    }
}

@Composable
fun VoltraceApp(vm: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val activity = context as FragmentActivity

    // With the app lock on, anything that changes rules goes through this and may ask to unlock.
    val guard: (() -> Unit) -> Unit = { action ->
        if (!vm.appLock.value || vm.isUnlocked()) {
            action()
        } else {
            Lock.prompt(activity) {
                vm.markUnlocked()
                action()
            }
        }
    }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var detailId by rememberSaveable { mutableStateOf<Long?>(null) }
    var toolId by rememberSaveable { mutableStateOf<String?>(null) }

    val running by vm.running.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    val labels = remember(apps) { apps.orEmpty().associate { it.pkg to it.label } }

    LifecycleResumeEffect(Unit) {
        vm.refreshUsage()
        onPauseOrDispose { }
    }

    // Turning protection on: notification permission (Android 13+), then VPN consent, then start.
    val vpnConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) vm.startVpn()
    }
    val askVpn = {
        val intent = VpnService.prepare(context)
        if (intent != null) vpnConsent.launch(intent) else vm.startVpn()
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        askVpn()
    }
    val onToggle: (Boolean) -> Unit = { on ->
        if (!on) {
            guard { vm.stopVpn() }
        } else if (!vm.hasRules()) {
            scope.launch { snackbar.showSnackbar("Mark at least one app as Watch or Block first") }
        } else if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            askVpn()
        }
    }

    val openId = detailId
    if (openId != null) {
        BackHandler { detailId = null }
        DetailScreen(id = openId, labels = labels, vm = vm, guard = guard, onBack = { detailId = null })
        return
    }

    val openTool = toolId
    if (openTool != null) {
        val close = { toolId = null }
        BackHandler(onBack = close)
        when (openTool) {
            "recap" -> RecapScreen(close)
            "cameras" -> CamerasScreen(close)
            "outage" -> OutageScreen(close)
            "speed" -> SpeedScreen(close)
            "alerts" -> AlertsScreen(vm, labels, guard, close)
            "blocklists" -> BlocklistsScreen(vm, guard, close)
            "smb" -> SmbScreen(close)
            "trouble" -> TroubleScreen(close)
            else -> CapturesPage(vm, running, guard, close)
        }
        return
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(painterResource(R.drawable.ic_apps), contentDescription = null) },
                    label = { Text("Apps") },
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(painterResource(R.drawable.ic_swap), contentDescription = null) },
                    label = { Text("Traffic") },
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = { Icon(painterResource(R.drawable.ic_chart), contentDescription = null) },
                    label = { Text("Insights") },
                )
                NavigationBarItem(
                    selected = tab == 3,
                    onClick = { tab = 3 },
                    icon = { Icon(painterResource(R.drawable.ic_build), contentDescription = null) },
                    label = { Text("Tools") },
                )
                NavigationBarItem(
                    selected = tab == 4,
                    onClick = { tab = 4 },
                    icon = { Icon(painterResource(R.drawable.ic_tune), contentDescription = null) },
                    label = { Text("Rules") },
                )
            }
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (tab) {
                0 -> AppsScreen(
                    vm = vm,
                    running = running,
                    onToggle = onToggle,
                    onOpenConnections = { pkg ->
                        vm.filterPkg.value = pkg
                        tab = 1
                    },
                    guard = guard,
                )
                1 -> ConnectionsScreen(vm = vm, labels = labels, guard = guard, onOpen = { detailId = it })
                2 -> InsightsScreen(labels = labels, guard = guard)
                3 -> ToolsScreen(onOpen = { toolId = it })
                else -> RulesScreen(vm = vm, guard = guard, onOpenBlocklists = { toolId = "blocklists" })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CapturesPage(vm: MainViewModel, running: Boolean, guard: (() -> Unit) -> Unit, onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Packet captures", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) { CapturesScreen(vm = vm, running = running, guard = guard) }
    }
}
