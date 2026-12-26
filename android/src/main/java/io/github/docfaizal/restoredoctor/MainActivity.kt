package io.github.docfaizal.restoredoctor

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.docfaizal.restoredoctor.ui.DoctorViewModel
import io.github.docfaizal.restoredoctor.ui.HistoryScreen
import io.github.docfaizal.restoredoctor.ui.RdPalette
import io.github.docfaizal.restoredoctor.ui.RepairScreen
import io.github.docfaizal.restoredoctor.ui.RestoreDoctorTheme
import io.github.docfaizal.restoredoctor.ui.RootToolsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app is always AMOLED black, so the system bars are transparent with light icons
        // even when the phone itself is in light mode.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.Transparent),
            navigationBarStyle = SystemBarStyle.dark(Color.Transparent),
        )
        setContent {
            RestoreDoctorTheme {
                RestoreDoctorApp()
            }
        }
    }
}

/** The one ViewModel shared by all tabs. It outlives screen rotation and process configuration changes. */
@Composable
private fun rememberDoctorState(): DoctorViewModel {
    val context = LocalContext.current
    return remember(context) {
        val owner = context as ViewModelStoreOwner
        val app = context.applicationContext as Application
        ViewModelProvider(owner, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[DoctorViewModel::class.java]
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RestoreDoctorApp() {
    val context = LocalContext.current
    val state = rememberDoctorState()
    val snackbar = remember { SnackbarHostState() }
    var tab by remember { mutableIntStateOf(0) }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, state) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) state.refreshEnvironment()
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    // The snackbar only carries short confirmations. Errors and warnings live on their card.
    LaunchedEffect(state, state.toast) {
        state.toast?.let { msg ->
            snackbar.showSnackbar(msg.text)
            state.dismissToast()
        }
    }

    state.previewDialog?.let { dlg ->
        AlertDialog(
            onDismissRequest = { state.previewDialog = null },
            containerColor = RdPalette.CardHigh,
            titleContentColor = RdPalette.TextPrimary,
            textContentColor = RdPalette.TextSecondary,
            title = { Text(dlg.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(dlg.body)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = dlg.onConfirm,
                    colors = if (dlg.destructive) {
                        ButtonDefaults.textButtonColors(contentColor = RdPalette.Error)
                    } else {
                        ButtonDefaults.textButtonColors(contentColor = RdPalette.Accent)
                    },
                ) { Text(dlg.confirmLabel) }
            },
            dismissButton = {
                TextButton(
                    onClick = { state.previewDialog = null },
                    colors = ButtonDefaults.textButtonColors(contentColor = RdPalette.TextSecondary),
                ) { Text("Cancel") }
            },
        )
    }

    Scaffold(
        containerColor = RdPalette.Black,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (tab) {
                            0 -> "RestoreDoctor"
                            1 -> "Root tools"
                            else -> "History & Undo"
                        },
                    )
                },
                actions = {
                    IconButton(onClick = { state.refreshEnvironment() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh status")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = RdPalette.Black,
                    scrolledContainerColor = RdPalette.Black,
                    titleContentColor = RdPalette.TextPrimary,
                    actionIconContentColor = RdPalette.TextSecondary,
                ),
            )
        },
        snackbarHost = {
            SnackbarHost(snackbar) { data ->
                Snackbar(
                    data,
                    containerColor = RdPalette.CardHigh,
                    contentColor = RdPalette.TextPrimary,
                    actionColor = RdPalette.Accent,
                    dismissActionContentColor = RdPalette.TextSecondary,
                )
            }
        },
        bottomBar = {
            Column {
                HorizontalDivider(thickness = 1.dp, color = RdPalette.Hairline)
                NavigationBar(containerColor = RdPalette.Black, tonalElevation = 0.dp) {
                    val colors = NavigationBarItemDefaults.colors(
                        indicatorColor = RdPalette.CardRaised,
                        selectedIconColor = RdPalette.Accent,
                        selectedTextColor = RdPalette.Accent,
                        unselectedIconColor = RdPalette.TextSecondary,
                        unselectedTextColor = RdPalette.TextSecondary,
                    )
                    NavigationBarItem(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        icon = { Icon(Icons.Filled.Build, contentDescription = null) },
                        label = { Text("Repair") },
                        colors = colors,
                    )
                    NavigationBarItem(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                        label = { Text("Root tools") },
                        colors = colors,
                    )
                    NavigationBarItem(
                        selected = tab == 2,
                        onClick = { tab = 2 },
                        icon = { Icon(Icons.Filled.DateRange, contentDescription = null) },
                        label = { Text("History") },
                        colors = colors,
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(Modifier.padding(innerPadding)) {
            when (tab) {
                0 -> RepairScreen(
                    state = state,
                    onRequestStoragePermission = {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:${context.packageName}"),
                        )
                        runCatching { context.startActivity(intent) }.onFailure {
                            context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                        }
                    },
                )
                1 -> RootToolsScreen(state = state)
                else -> HistoryScreen(state = state)
            }
        }
    }
}
