package com.orbitcontrol.master.core

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.orbitcontrol.shared.models.*
import com.orbitcontrol.shared.ui.*
import com.orbitcontrol.shared.utils.OrbitFormatUtils

@Composable
fun MasterFileManagerScreen(
  ui: OrbitMasterUiState,
  vm: OrbitMasterViewModel,
  onBack: () -> Unit
) {
  val pickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) vm.uploadSelectedFile(uri)
  }
  var newFolderName by remember { mutableStateOf("") }
  var selectedKind by remember { mutableStateOf<FileMediaKind?>(null) }

  LaunchedEffect(ui.selectedDevice?.id) {
    vm.sendCommand(RemoteCommandType.REQUEST_FILES_LIST)
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = OrbitColors.TextPrimary)
      }
      Text("Authorized File Manager", style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
    }

    LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      item {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OrbitGradientButton(
            text = "Upload File (SHA-256)",
            icon = Icons.Default.UploadFile,
            onClick = { pickerLauncher.launch(arrayOf("*/*")) },
            modifier = Modifier.weight(1f)
          )
          OutlinedButton(
            onClick = { vm.sendCommand(RemoteCommandType.REQUEST_FILES_LIST) },
            modifier = Modifier.heightIn(min = 50.dp)
          ) { Text("Refresh") }
        }
      }

      item {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          OutlinedTextField(value = newFolderName, onValueChange = { newFolderName = it }, label = { Text("New Folder") }, modifier = Modifier.weight(1f))
          OutlinedButton(
            onClick = {
              if (newFolderName.isNotBlank()) {
                vm.sendCommand(RemoteCommandType.CREATE_DIRECTORY, mapOf("name" to newFolderName))
                newFolderName = ""
              }
            },
            modifier = Modifier.heightIn(min = 50.dp)
          ) { Text("Create") }
        }
      }

      item {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          FilterChip(selected = selectedKind == null, onClick = { selectedKind = null }, label = { Text("All") })
          FilterChip(selected = selectedKind == FileMediaKind.IMAGE, onClick = { selectedKind = FileMediaKind.IMAGE }, label = { Text("Images") })
          FilterChip(selected = selectedKind == FileMediaKind.VIDEO, onClick = { selectedKind = FileMediaKind.VIDEO }, label = { Text("Videos") })
          FilterChip(selected = selectedKind == FileMediaKind.DOCUMENT, onClick = { selectedKind = FileMediaKind.DOCUMENT }, label = { Text("Docs") })
        }
      }

      if (ui.fileTransfers.isNotEmpty()) {
        item {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Transfers", style = MaterialTheme.typography.titleMedium, color = OrbitColors.CyanPulse)
            TextButton(onClick = { vm.toggleTransferPause() }) {
              Text(if (ui.transferPaused) "Resume Transfer" else "Pause Transfer")
            }
          }
        }
        items(ui.fileTransfers, key = { it.id }) { tr ->
          OrbitGlassCard(contentPadding = PaddingValues(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
              Text(tr.fileName, style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
              OrbitStatusPill(
                label = if (tr.integrityVerified) "SHA-256 OK" else tr.status.name,
                color = if (tr.integrityVerified) OrbitColors.EmeraldOnline else OrbitColors.ElectricBlueGlow
              )
            }
            Spacer(Modifier.height(6.dp))
            val frac = if (tr.totalBytes > 0) (tr.transferredBytes.toFloat() / tr.totalBytes).coerceIn(0f, 1f) else 0f
            LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(4.dp))
            Text("${OrbitFormatUtils.formatBytes(tr.transferredBytes)} / ${OrbitFormatUtils.formatBytes(tr.totalBytes)}", style = MaterialTheme.typography.labelSmall, color = OrbitColors.TextSecondary)
          }
        }
      }

      val filtered = ui.remoteFiles.filter { selectedKind == null || it.kind == selectedKind }
      if (filtered.isEmpty()) {
        item {
          OrbitEmptyState(
            Icons.Default.FolderShared,
            "No Remote Files Listed",
            "Ensure ORBIT NODE has an authorized SAF folder or shared workspace and an active connection."
          )
        }
      } else {
        items(filtered, key = { it.id }) { item ->
          OrbitGlassCard(contentPadding = PaddingValues(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              Icon(
                if (item.isDirectory) Icons.Default.Folder else Icons.Default.InsertDriveFile,
                contentDescription = item.name,
                tint = OrbitColors.CyanPulse
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(item.name, style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
                Text("${item.mimeType} • ${OrbitFormatUtils.formatBytes(item.sizeBytes)}", style = MaterialTheme.typography.labelSmall, color = OrbitColors.TextSecondary)
              }
            }
          }
        }
      }
    }
  }
}

@Composable
fun MasterAppManagerScreen(
  ui: OrbitMasterUiState,
  vm: OrbitMasterViewModel,
  onBack: () -> Unit
) {
  var search by remember { mutableStateOf("") }
  LaunchedEffect(ui.selectedDevice?.id) {
    vm.sendCommand(RemoteCommandType.REQUEST_APPS_LIST)
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = OrbitColors.TextPrimary)
      }
      Text("App Manager", style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
    }

    LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      item {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          OutlinedTextField(value = search, onValueChange = { search = it }, label = { Text("Search apps or packages") }, modifier = Modifier.weight(1f))
          OutlinedButton(onClick = { vm.sendCommand(RemoteCommandType.REQUEST_APPS_LIST) }, modifier = Modifier.heightIn(min = 50.dp)) { Text("Sync") }
        }
      }
      val list = ui.remoteApps.filter {
        search.isBlank() || it.appName.contains(search, true) || it.packageName.contains(search, true)
      }
      if (list.isEmpty()) {
        item {
          OrbitEmptyState(Icons.Default.Apps, "No App Inventory Loaded", "Tap Sync while connected to ORBIT NODE to inspect launchable packages.")
        }
      } else {
        items(list, key = { it.packageName }) { app ->
          OrbitGlassCard(contentPadding = PaddingValues(12.dp)) {
            Text(app.appName, style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
            Text("${app.packageName} • v${app.versionName}", style = MaterialTheme.typography.labelSmall, color = OrbitColors.TextSecondary)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedButton(onClick = { vm.sendCommand(RemoteCommandType.LAUNCH_APP, mapOf("packageName" to app.packageName)) }) { Text("Launch") }
              OutlinedButton(onClick = { vm.sendCommand(RemoteCommandType.OPEN_APP_INFO, mapOf("packageName" to app.packageName)) }) { Text("Info") }
              OutlinedButton(onClick = { vm.sendCommand(RemoteCommandType.UNINSTALL_APP_PROMPT, mapOf("packageName" to app.packageName)) }) { Text("Uninstall") }
            }
          }
        }
      }
    }
  }
}

@Composable
fun MasterPermissionsScreen(ui: OrbitMasterUiState, onBack: () -> Unit) {
  val perms = ui.selectedDevice?.permissions.orEmpty()
  Column(modifier = Modifier.fillMaxSize()) {
    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = OrbitColors.TextPrimary)
      }
      Text("Node Permissions (${perms.size})", style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
    }
    if (perms.isEmpty()) {
      Box(modifier = Modifier.padding(20.dp)) {
        OrbitEmptyState(Icons.Default.AdminPanelSettings, "No Permission Snapshot", "Select an online ORBIT NODE to inspect its granted permissions.")
      }
    } else {
      LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(perms, key = { it.key.name }) { p ->
          OrbitGlassCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
              Text(p.title, style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary, modifier = Modifier.weight(1f))
              OrbitStatusPill(if (p.isGranted) "GRANTED" else "DENIED", if (p.isGranted) OrbitColors.EmeraldOnline else OrbitColors.AmberWarning)
            }
            Spacer(Modifier.height(4.dp))
            Text("${p.category.name} • ${p.reason}", style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextSecondary)
            Text("Dependent: ${p.dependentFeatures.joinToString(", ")}", style = MaterialTheme.typography.labelSmall, color = OrbitColors.CyanPulse)
          }
        }
      }
    }
  }
}

@Composable
fun MasterDevicePoliciesScreen(
  ui: OrbitMasterUiState,
  vm: OrbitMasterViewModel,
  onBack: () -> Unit
) {
  val dev = ui.selectedDevice
  val base = ui.currentPolicy ?: DevicePolicyConfig(
    deviceId = dev?.id.orEmpty(),
    isDeviceOwnerActive = false,
    isDeviceAdminActive = false
  )
  var minPwd by remember(base) { mutableStateOf(base.passwordMinLength.toString()) }
  var camDisabled by remember(base) { mutableStateOf(base.cameraDisabled) }
  var capDisabled by remember(base) { mutableStateOf(base.screenCaptureDisabled) }
  var kioskEnabled by remember(base) { mutableStateOf(base.kioskModeEnabled) }
  var kioskPkg by remember(base) { mutableStateOf(base.kioskPackageName) }
  var updatePol by remember(base) { mutableStateOf(base.autoUpdatePolicy) }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = OrbitColors.TextPrimary)
      }
      Text("Enterprise Device Policies", style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
    }

    LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      item {
        OrbitGlassCard(borderColor = OrbitColors.VioletBorder) {
          Text("DPC Status: Owner=${base.isDeviceOwnerActive} | Admin=${base.isDeviceAdminActive}", style = MaterialTheme.typography.labelSmall, color = OrbitColors.CyanPulse)
          Spacer(Modifier.height(4.dp))
          Text("Policies apply only when ORBIT NODE is activated as Device Admin or provisioned as Android Enterprise Device Owner.", style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextSecondary)
        }
      }
      item {
        OutlinedTextField(value = minPwd, onValueChange = { minPwd = it }, label = { Text("Minimum Password Length") }, modifier = Modifier.fillMaxWidth())
      }
      item {
        OrbitGlassCard {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Disable Camera Hardware Policy", color = OrbitColors.TextPrimary)
            Switch(checked = camDisabled, onCheckedChange = { camDisabled = it })
          }
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Disable Screen Capture (Device Owner)", color = OrbitColors.TextPrimary)
            Switch(checked = capDisabled, onCheckedChange = { capDisabled = it })
          }
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Enable Kiosk LockTask Mode", color = OrbitColors.TextPrimary)
            Switch(checked = kioskEnabled, onCheckedChange = { kioskEnabled = it })
          }
        }
      }
      item {
        OutlinedTextField(value = kioskPkg, onValueChange = { kioskPkg = it }, label = { Text("Kiosk Package Name") }, modifier = Modifier.fillMaxWidth())
      }
      item {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf("SYSTEM_DEFAULT", "AUTOMATIC", "POSTPONED").forEach { mode ->
            FilterChip(selected = updatePol == mode, onClick = { updatePol = mode }, label = { Text(mode) })
          }
        }
      }
      item {
        OrbitGradientButton(
          text = "Save & Enforce Policy",
          icon = Icons.Default.Policy,
          onClick = {
            vm.saveDevicePolicy(
              base.copy(
                deviceId = dev?.id.orEmpty(),
                passwordMinLength = minPwd.toIntOrNull()?.coerceIn(4, 16) ?: 6,
                cameraDisabled = camDisabled,
                screenCaptureDisabled = capDisabled,
                kioskModeEnabled = kioskEnabled,
                kioskPackageName = kioskPkg.trim(),
                autoUpdatePolicy = updatePol
              )
            )
          },
          modifier = Modifier.fillMaxWidth()
        )
      }
      item {
        Button(
          onClick = { vm.sendCommand(RemoteCommandType.LOCK_DEVICE_NOW) },
          colors = ButtonDefaults.buttonColors(containerColor = OrbitColors.CrimsonAlert),
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) {
          Text("Lock Device Immediately", color = Color.White)
        }
      }
    }
  }
}

@Composable
fun MasterNotificationsScreen(ui: OrbitMasterUiState, onBack: () -> Unit) {
  Column(modifier = Modifier.fillMaxSize()) {
    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = OrbitColors.TextPrimary)
      }
      Text("Notifications (${ui.notifications.size})", style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
    }
    if (ui.notifications.isEmpty()) {
      Box(modifier = Modifier.padding(20.dp)) {
        OrbitEmptyState(Icons.Default.NotificationsNone, "All Clear", "Pairing, session, and mirrored node alerts will appear here.")
      }
    } else {
      LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(ui.notifications, key = { it.id }) { n ->
          OrbitGlassCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
              Text(n.title, style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
              OrbitStatusPill(n.severity, OrbitColors.CyanPulse)
            }
            Text(n.body, style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextSecondary)
            Text("${n.sourceApp} • ${OrbitFormatUtils.formatRelativeTime(n.createdAtEpochMs)}", style = MaterialTheme.typography.labelSmall, color = OrbitColors.TextSecondary)
          }
        }
      }
    }
  }
}

@Composable
fun MasterActivityLogsScreen(ui: OrbitMasterUiState, onBack: () -> Unit) {
  Column(modifier = Modifier.fillMaxSize()) {
    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = OrbitColors.TextPrimary)
      }
      Text("Security Audit Logs (${ui.auditLogs.size})", style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
    }
    if (ui.auditLogs.isEmpty()) {
      Box(modifier = Modifier.padding(20.dp)) {
        OrbitEmptyState(Icons.Default.ReceiptLong, "No Audit Events", "Authentication, pairing, policy, and session events are immutably recorded here.")
      }
    } else {
      LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(ui.auditLogs, key = { it.id }) { log ->
          OrbitGlassCard(contentPadding = PaddingValues(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
              Text(log.action, style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
              OrbitStatusPill(log.outcome, if (log.outcome == "SUCCESS") OrbitColors.EmeraldOnline else OrbitColors.AmberWarning)
            }
            Text("Actor: ${log.actorRole} • Target: ${log.target}", style = MaterialTheme.typography.labelSmall, color = OrbitColors.TextSecondary)
            Text(OrbitFormatUtils.formatRelativeTime(log.createdAtEpochMs), style = MaterialTheme.typography.labelSmall, color = OrbitColors.CyanPulse)
          }
        }
      }
    }
  }
}

@Composable
fun MasterSettingsScreen(ui: OrbitMasterUiState, vm: OrbitMasterViewModel, onBack: () -> Unit, onOpenAccount: () -> Unit) {
  val cur = ui.settings ?: UserSettingsRecord(ui.currentUser?.id.orEmpty(), ui.serverUrl)
  var serverUrl by remember(ui.serverUrl) { mutableStateOf(ui.serverUrl) }
  var preset by remember(cur.preferredStreamPreset) { mutableStateOf(cur.preferredStreamPreset) }
  var autoReconnect by remember(cur.autoReconnectEnabled) { mutableStateOf(cur.autoReconnectEnabled) }
  var requireApproval by remember(cur.requireSessionApprovalOnNode) { mutableStateOf(cur.requireSessionApprovalOnNode) }
  var retention by remember(cur.auditRetentionDays) { mutableStateOf(cur.auditRetentionDays.toString()) }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = OrbitColors.TextPrimary)
      }
      Text("Settings", style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
    }

    LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      item {
        OutlinedTextField(value = serverUrl, onValueChange = { serverUrl = it }, label = { Text("ORBIT Backend Server URL") }, modifier = Modifier.fillMaxWidth())
      }
      item {
        OrbitGlassCard {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Auto Reconnect on Network Switch", color = OrbitColors.TextPrimary)
            Switch(checked = autoReconnect, onCheckedChange = { autoReconnect = it })
          }
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Require Explicit Node Approval", color = OrbitColors.TextPrimary)
            Switch(checked = requireApproval, onCheckedChange = { requireApproval = it })
          }
        }
      }
      item {
        OutlinedTextField(value = retention, onValueChange = { retention = it }, label = { Text("Audit Log Retention (Days)") }, modifier = Modifier.fillMaxWidth())
      }
      item {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          StreamQualityPreset.entries.forEach { p ->
            FilterChip(selected = preset == p, onClick = { preset = p }, label = { Text(p.label.substringBefore(" ")) })
          }
        }
      }
      item {
        OrbitGradientButton(
          text = "Save Settings",
          onClick = {
            vm.saveSettings(
              cur.copy(
                serverBaseUrl = serverUrl.trim(),
                preferredStreamPreset = preset,
                autoReconnectEnabled = autoReconnect,
                requireSessionApprovalOnNode = requireApproval,
                auditRetentionDays = retention.toIntOrNull()?.coerceIn(7, 3650) ?: 90
              )
            )
          },
          modifier = Modifier.fillMaxWidth()
        )
      }
      item {
        OutlinedButton(onClick = onOpenAccount, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
          Text("Account Management")
        }
      }
    }
  }
}

@Composable
fun MasterAccountManagementScreen(ui: OrbitMasterUiState, onBack: () -> Unit, onLogout: () -> Unit) {
  Column(modifier = Modifier.fillMaxSize()) {
    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = OrbitColors.TextPrimary)
      }
      Text("Account Management", style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
    }
    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
      OrbitGlassCard {
        Text(ui.currentUser?.displayName ?: "Owner", style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
        Text(ui.currentUser?.email ?: "Not signed in", style = MaterialTheme.typography.bodyLarge, color = OrbitColors.CyanPulse)
        Spacer(Modifier.height(6.dp))
        Text("Master Device UUID: ${ui.masterDeviceId}", style = MaterialTheme.typography.labelSmall, color = OrbitColors.TextSecondary)
      }
      Button(
        onClick = onLogout,
        colors = ButtonDefaults.buttonColors(containerColor = OrbitColors.CrimsonAlert),
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
      ) {
        Text("Sign Out", color = Color.White)
      }
    }
  }
}

@Composable
fun OrbitMasterRoot(vm: OrbitMasterViewModel) {
  val nav = rememberNavController()
  val ui by vm.uiState.collectAsState()
  val conn by vm.connectionQuality.collectAsState()
  val latency by vm.latencyMs.collectAsState()
  val backStack by nav.currentBackStackEntryAsState()
  val currentRoute = backStack?.destination?.route.orEmpty()

  val showBottomBar = ui.isAuthenticated && (
    currentRoute.contains("Dashboard") ||
      currentRoute.contains("Devices") ||
      currentRoute.contains("RemoteControl") ||
      currentRoute.contains("FileManager") ||
      currentRoute.contains("Settings")
    )

  OrbitControlTheme {
    OrbitBackdrop {
      BoxWithConstraints(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        val isExpanded = maxWidth >= 700.dp
        Scaffold(
          containerColor = Color.Transparent,
          bottomBar = {
            if (showBottomBar && !isExpanded) {
              NavigationBar(containerColor = OrbitColors.DeepSpace.copy(alpha = 0.94f)) {
                val items = listOf(
                  Triple(MasterRoute.Dashboard, "Deck", Icons.Default.Dashboard),
                  Triple(MasterRoute.Devices, "Devices", Icons.Default.Devices),
                  Triple(MasterRoute.RemoteControl, "Control", Icons.Default.Gamepad),
                  Triple(MasterRoute.FileManager, "Files", Icons.Default.Folder),
                  Triple(MasterRoute.Settings, "Settings", Icons.Default.Settings)
                )
                items.forEach { (route, label, icon) ->
                  val selected = currentRoute.contains(route::class.simpleName ?: "")
                  NavigationBarItem(
                    selected = selected,
                    onClick = { nav.navigate(route) { launchSingleTop = true } },
                    icon = { Icon(icon, contentDescription = label) },
                    label = { Text(label) }
                  )
                }
              }
            }
          }
        ) { innerPadding ->
          Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (showBottomBar && isExpanded) {
              NavigationRail(containerColor = OrbitColors.DeepSpace.copy(alpha = 0.94f)) {
                val items = listOf(
                  Triple(MasterRoute.Dashboard, "Deck", Icons.Default.Dashboard),
                  Triple(MasterRoute.Devices, "Devices", Icons.Default.Devices),
                  Triple(MasterRoute.RemoteControl, "Control", Icons.Default.Gamepad),
                  Triple(MasterRoute.FileManager, "Files", Icons.Default.Folder),
                  Triple(MasterRoute.Settings, "Settings", Icons.Default.Settings)
                )
                items.forEach { (route, label, icon) ->
                  val selected = currentRoute.contains(route::class.simpleName ?: "")
                  NavigationRailItem(
                    selected = selected,
                    onClick = { nav.navigate(route) { launchSingleTop = true } },
                    icon = { Icon(icon, contentDescription = label) },
                    label = { Text(label) }
                  )
                }
              }
            }

            NavHost(
              navController = nav,
              startDestination = MasterRoute.Splash,
              modifier = Modifier.weight(1f).fillMaxHeight()
            ) {
              composable<MasterRoute.Splash> {
                MasterSplashScreen(ui.isAuthenticated) { authed ->
                  nav.navigate(if (authed) MasterRoute.Dashboard else MasterRoute.Onboarding) {
                    popUpTo<MasterRoute.Splash> { inclusive = true }
                  }
                }
              }
              composable<MasterRoute.Onboarding> {
                MasterOnboardingScreen(
                  onGetStarted = { nav.navigate(MasterRoute.Register) },
                  onSignIn = { nav.navigate(MasterRoute.Login) }
                )
              }
              composable<MasterRoute.Login> {
                BackHandler { nav.popBackStack() }
                MasterLoginScreen(
                  ui = ui,
                  onBack = { nav.popBackStack() },
                  onLogin = { srv, email, pass ->
                    vm.updateServerUrl(srv)
                    vm.login(email, pass) {
                      nav.navigate(MasterRoute.Dashboard) {
                        popUpTo(0) { inclusive = true }
                      }
                    }
                  },
                  onGoRegister = { nav.navigate(MasterRoute.Register) }
                )
              }
              composable<MasterRoute.Register> {
                BackHandler { nav.popBackStack() }
                MasterRegisterScreen(
                  ui = ui,
                  onBack = { nav.popBackStack() },
                  onRegister = { srv, name, email, pass ->
                    vm.updateServerUrl(srv)
                    vm.register(email, pass, name) {
                      nav.navigate(MasterRoute.Dashboard) {
                        popUpTo(0) { inclusive = true }
                      }
                    }
                  }
                )
              }
              composable<MasterRoute.Dashboard> {
                MasterDashboardScreen(
                  ui = ui,
                  connectionQuality = conn,
                  latencyMs = latency,
                  onRefresh = { vm.refreshAll() },
                  onSelectDevice = { id ->
                    vm.selectDevice(id)
                    nav.navigate(MasterRoute.DeviceDetails)
                  },
                  onOpenAddDevice = { nav.navigate(MasterRoute.AddDevice) },
                  onOpenRemoteControl = { nav.navigate(MasterRoute.RemoteControl) },
                  onOpenScreenViewer = { nav.navigate(MasterRoute.ScreenViewer) },
                  onOpenFiles = { nav.navigate(MasterRoute.FileManager) },
                  onOpenApps = { nav.navigate(MasterRoute.AppManager) },
                  onOpenNotifications = { nav.navigate(MasterRoute.Notifications) },
                  onOpenLogs = { nav.navigate(MasterRoute.ActivityLogs) },
                  onOpenSettings = { nav.navigate(MasterRoute.Settings) }
                )
              }
              composable<MasterRoute.Devices> {
                MasterDevicesScreen(
                  ui = ui,
                  onSelectDevice = { id ->
                    vm.selectDevice(id)
                    nav.navigate(MasterRoute.DeviceDetails)
                  },
                  onAddDevice = { nav.navigate(MasterRoute.AddDevice) }
                )
              }
              composable<MasterRoute.AddDevice> {
                BackHandler { nav.popBackStack() }
                MasterAddDeviceScreen(
                  ui = ui,
                  onBack = { nav.popBackStack() },
                  onGenerateToken = { mode -> vm.generatePairingQr(mode) },
                  onApproveNode = { id, ok -> vm.approveClaimedPairing(id, ok) }
                )
              }
              composable<MasterRoute.DeviceDetails> {
                BackHandler { nav.popBackStack() }
                MasterDeviceDetailsScreen(
                  ui = ui,
                  onBack = { nav.popBackStack() },
                  onStartRemoteControl = {
                    vm.startRemoteSession(SessionType.REMOTE_CONTROL) { nav.navigate(MasterRoute.RemoteControl) }
                  },
                  onStartScreenShare = {
                    vm.startRemoteSession(SessionType.SCREEN_SHARE) { nav.navigate(MasterRoute.ScreenViewer) }
                  },
                  onOpenFiles = { nav.navigate(MasterRoute.FileManager) },
                  onOpenApps = { nav.navigate(MasterRoute.AppManager) },
                  onOpenPermissions = { nav.navigate(MasterRoute.Permissions) },
                  onOpenPolicies = { nav.navigate(MasterRoute.DevicePolicies) },
                  onUnpair = { id -> vm.unpairDevice(id) { nav.popBackStack() } }
                )
              }
              composable<MasterRoute.RemoteControl> {
                BackHandler { nav.popBackStack() }
                MasterRemoteControlScreen(
                  ui = ui,
                  vm = vm,
                  onBack = { nav.popBackStack() },
                  onOpenScreenViewer = { nav.navigate(MasterRoute.ScreenViewer) }
                )
              }
              composable<MasterRoute.ScreenViewer> {
                BackHandler { nav.popBackStack() }
                MasterScreenViewerScreen(ui = ui, vm = vm, onBack = { nav.popBackStack() })
              }
              composable<MasterRoute.FileManager> {
                BackHandler { nav.popBackStack() }
                MasterFileManagerScreen(ui = ui, vm = vm, onBack = { nav.popBackStack() })
              }
              composable<MasterRoute.AppManager> {
                BackHandler { nav.popBackStack() }
                MasterAppManagerScreen(ui = ui, vm = vm, onBack = { nav.popBackStack() })
              }
              composable<MasterRoute.Permissions> {
                BackHandler { nav.popBackStack() }
                MasterPermissionsScreen(ui = ui, onBack = { nav.popBackStack() })
              }
              composable<MasterRoute.DevicePolicies> {
                BackHandler { nav.popBackStack() }
                MasterDevicePoliciesScreen(ui = ui, vm = vm, onBack = { nav.popBackStack() })
              }
              composable<MasterRoute.Notifications> {
                BackHandler { nav.popBackStack() }
                MasterNotificationsScreen(ui = ui, onBack = { nav.popBackStack() })
              }
              composable<MasterRoute.ActivityLogs> {
                BackHandler { nav.popBackStack() }
                MasterActivityLogsScreen(ui = ui, onBack = { nav.popBackStack() })
              }
              composable<MasterRoute.Settings> {
                BackHandler { nav.popBackStack() }
                MasterSettingsScreen(
                  ui = ui,
                  vm = vm,
                  onBack = { nav.popBackStack() },
                  onOpenAccount = { nav.navigate(MasterRoute.AccountManagement) }
                )
              }
              composable<MasterRoute.AccountManagement> {
                BackHandler { nav.popBackStack() }
                MasterAccountManagementScreen(
                  ui = ui,
                  onBack = { nav.popBackStack() },
                  onLogout = {
                    vm.logout {
                      nav.navigate(MasterRoute.Onboarding) {
                        popUpTo(0) { inclusive = true }
                      }
                    }
                  }
                )
              }
            }
          }
        }
      }
    }
  }
}
