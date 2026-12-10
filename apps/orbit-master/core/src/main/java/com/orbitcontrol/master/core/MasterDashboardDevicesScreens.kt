package com.orbitcontrol.master.core

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.orbitcontrol.shared.models.ConnectionQuality
import com.orbitcontrol.shared.models.DeviceRecord
import com.orbitcontrol.shared.models.PairingMode
import com.orbitcontrol.shared.models.SessionType
import com.orbitcontrol.shared.ui.*
import com.orbitcontrol.shared.utils.OrbitFormatUtils

@Composable
fun MasterDashboardScreen(
  ui: OrbitMasterUiState,
  connectionQuality: ConnectionQuality,
  latencyMs: Int,
  onRefresh: () -> Unit,
  onSelectDevice: (String) -> Unit,
  onOpenAddDevice: () -> Unit,
  onOpenRemoteControl: () -> Unit,
  onOpenScreenViewer: () -> Unit,
  onOpenFiles: () -> Unit,
  onOpenApps: () -> Unit,
  onOpenNotifications: () -> Unit,
  onOpenLogs: () -> Unit,
  onOpenSettings: () -> Unit
) {
  val onlineCount = ui.devices.count { it.isOnline }
  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(18.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    item {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(175.dp)
          .clip(RoundedCornerShape(22.dp))
      ) {
        Image(
          painter = painterResource(id = com.orbitcontrol.shared.ui.R.drawable.img_orbit_hero),
          contentDescription = "ORBIT Command Banner",
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize()
        )
        Column(
          modifier = Modifier
            .fillMaxSize()
            .padding(18.dp),
          verticalArrangement = Arrangement.SpaceBetween
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            OrbitStatusPill(
              label = "${connectionQuality.name} ${if (latencyMs > 0) "${latencyMs}ms" else ""}",
              color = if (connectionQuality == ConnectionQuality.OFFLINE) OrbitColors.AmberWarning else OrbitColors.EmeraldOnline
            )
            IconButton(onClick = onRefresh, modifier = Modifier.minimumInteractiveComponentSize()) {
              Icon(Icons.Default.Refresh, contentDescription = "Refresh Fleet", tint = OrbitColors.TextPrimary)
            }
          }
          Column {
            Text("ORBIT COMMAND DECK", style = MaterialTheme.typography.headlineMedium, color = OrbitColors.TextPrimary)
            Text(
              ui.currentUser?.email ?: "Owner Session",
              style = MaterialTheme.typography.bodyMedium,
              color = OrbitColors.CyanPulse
            )
          }
        }
      }
    }

    item {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OrbitMetricTile("Paired Devices", "${ui.devices.size}", Icons.Default.Devices, OrbitColors.ElectricBlue, Modifier.weight(1f))
        OrbitMetricTile("Online Now", "$onlineCount", Icons.Default.Sensors, OrbitColors.EmeraldOnline, Modifier.weight(1f))
      }
    }

    item {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OrbitGradientButton(
          text = "Pair New Device",
          icon = Icons.Default.QrCode2,
          onClick = onOpenAddDevice,
          testTag = "dashboard_add_device_button",
          modifier = Modifier.weight(1f)
        )
        OutlinedButton(
          onClick = onOpenScreenViewer,
          modifier = Modifier.weight(1f).heightIn(min = 50.dp),
          shape = RoundedCornerShape(14.dp)
        ) {
          Icon(Icons.Default.Cast, contentDescription = null, tint = OrbitColors.CyanPulse)
          Spacer(Modifier.width(6.dp))
          Text("Screen View")
        }
      }
    }

    item {
      Text("Quick Modules", style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextSecondary)
      Spacer(Modifier.height(6.dp))
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QuickModuleChip("Control", Icons.Default.TouchApp, onOpenRemoteControl, Modifier.weight(1f))
        QuickModuleChip("Files", Icons.Default.FolderOpen, onOpenFiles, Modifier.weight(1f))
        QuickModuleChip("Apps", Icons.Default.Apps, onOpenApps, Modifier.weight(1f))
        QuickModuleChip("Logs", Icons.Default.ReceiptLong, onOpenLogs, Modifier.weight(1f))
      }
      Spacer(Modifier.height(8.dp))
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QuickModuleChip("Alerts (${ui.notifications.size})", Icons.Default.Notifications, onOpenNotifications, Modifier.weight(1f))
        QuickModuleChip("Settings", Icons.Default.Settings, onOpenSettings, Modifier.weight(1f))
      }
    }

    item {
      Text("Managed Fleet", style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextSecondary)
    }

    if (ui.devices.isEmpty()) {
      item {
        OrbitEmptyState(
          icon = Icons.Default.PhonelinkSetup,
          title = "No Remote Nodes Paired Yet",
          subtitle = "Tap 'Pair New Device' to generate an encrypted QR code and scan it from ORBIT NODE on your secondary Android phone.",
          actionLabel = "Generate Pairing QR",
          onAction = onOpenAddDevice
        )
      }
    } else {
      items(ui.devices, key = { it.id }) { dev ->
        DeviceSummaryCard(device = dev, isSelected = dev.id == ui.selectedDevice?.id) {
          onSelectDevice(dev.id)
        }
      }
    }
  }
}

@Composable
private fun QuickModuleChip(
  label: String,
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  onClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  OrbitGlassCard(onClick = onClick, modifier = modifier, contentPadding = PaddingValues(12.dp)) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Icon(icon, contentDescription = label, tint = OrbitColors.ElectricBlueGlow, modifier = Modifier.size(20.dp))
      Text(label, style = MaterialTheme.typography.labelSmall, color = OrbitColors.TextPrimary, maxLines = 1)
    }
  }
}

@Composable
fun DeviceSummaryCard(
  device: DeviceRecord,
  isSelected: Boolean,
  onClick: () -> Unit
) {
  OrbitGlassCard(
    onClick = onClick,
    borderColor = if (isSelected) OrbitColors.ElectricBlue else OrbitColors.GlassBorder
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(device.deviceName, style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
        Text(
          "${device.manufacturer} ${device.model} • Android ${device.androidVersion} • ${device.role.name}",
          style = MaterialTheme.typography.bodyMedium,
          color = OrbitColors.TextSecondary
        )
      }
      OrbitStatusPill(
        label = if (device.isOnline) "ONLINE" else "OFFLINE",
        color = if (device.isOnline) OrbitColors.EmeraldOnline else OrbitColors.TextSecondary
      )
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
      Text("Bat: ${device.telemetry.batteryPercent}%", style = MaterialTheme.typography.labelSmall, color = OrbitColors.CyanPulse)
      Text("Net: ${device.telemetry.networkType}", style = MaterialTheme.typography.labelSmall, color = OrbitColors.TextSecondary)
      Text("Seen: ${OrbitFormatUtils.formatRelativeTime(device.lastSeenEpochMs)}", style = MaterialTheme.typography.labelSmall, color = OrbitColors.TextSecondary)
    }
  }
}

@Composable
fun MasterDevicesScreen(
  ui: OrbitMasterUiState,
  onSelectDevice: (String) -> Unit,
  onAddDevice: () -> Unit
) {
  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(18.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text("All Devices (${ui.devices.size})", style = MaterialTheme.typography.headlineMedium, color = OrbitColors.TextPrimary)
        IconButton(onClick = onAddDevice, modifier = Modifier.minimumInteractiveComponentSize()) {
          Icon(Icons.Default.AddCircle, contentDescription = "Add Device", tint = OrbitColors.CyanPulse)
        }
      }
    }
    if (ui.devices.isEmpty()) {
      item {
        OrbitEmptyState(
          icon = Icons.Default.DevicesOther,
          title = "Fleet Empty",
          subtitle = "Register or pair your first ORBIT NODE device to see live status and remote tools.",
          actionLabel = "Pair Device",
          onAction = onAddDevice
        )
      }
    } else {
      items(ui.devices, key = { it.id }) { dev ->
        DeviceSummaryCard(dev, dev.id == ui.selectedDevice?.id) {
          onSelectDevice(dev.id)
        }
      }
    }
  }
}

@Composable
fun MasterAddDeviceScreen(
  ui: OrbitMasterUiState,
  onBack: () -> Unit,
  onGenerateToken: (PairingMode) -> Unit,
  onApproveNode: (String, Boolean) -> Unit
) {
  var selectedMode by remember { mutableStateOf(PairingMode.ONE_TIME) }
  var claimedNodeIdInput by remember { mutableStateOf("") }

  LaunchedEffect(Unit) {
    if (ui.currentPairingToken == null) onGenerateToken(selectedMode)
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = OrbitColors.TextPrimary)
      }
      Text("Add Device via QR", style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
    }

    LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
      item {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(
            selected = selectedMode == PairingMode.ONE_TIME,
            onClick = { selectedMode = PairingMode.ONE_TIME; onGenerateToken(PairingMode.ONE_TIME) },
            label = { Text("One-Time Token") }
          )
          FilterChip(
            selected = selectedMode == PairingMode.PERMANENT_ENROLLMENT,
            onClick = { selectedMode = PairingMode.PERMANENT_ENROLLMENT; onGenerateToken(PairingMode.PERMANENT_ENROLLMENT) },
            label = { Text("Permanent Code") }
          )
        }
      }
      item {
        val qrUri = ui.currentPairingQrUri
        val tok = ui.currentPairingToken
        if (qrUri != null && tok != null) {
          OrbitQrCard(
            qrContent = qrUri,
            caption = "Code: ${tok.code} • Mode: ${tok.mode.name}",
            modifier = Modifier.fillMaxWidth()
          )
        }
      }
      item {
        OrbitGradientButton(
          text = "Regenerate QR Token",
          icon = Icons.Default.Refresh,
          onClick = { onGenerateToken(selectedMode) },
          modifier = Modifier.fillMaxWidth()
        )
      }
      item {
        OrbitGlassCard {
          Text("Approve Claimed Node", style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
          Spacer(Modifier.height(6.dp))
          OutlinedTextField(
            value = claimedNodeIdInput,
            onValueChange = { claimedNodeIdInput = it },
            label = { Text("Node Device UUID (after Node scans QR)") },
            modifier = Modifier.fillMaxWidth()
          )
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OrbitGradientButton(
              text = "Approve & Issue Key",
              enabled = claimedNodeIdInput.isNotBlank(),
              onClick = { onApproveNode(claimedNodeIdInput.trim(), true) },
              modifier = Modifier.weight(1f)
            )
            OutlinedButton(
              onClick = { onApproveNode(claimedNodeIdInput.trim(), false) },
              enabled = claimedNodeIdInput.isNotBlank(),
              modifier = Modifier.heightIn(min = 50.dp)
            ) {
              Text("Reject", color = OrbitColors.CrimsonAlert)
            }
          }
        }
      }
      if (!ui.bannerMessage.isNullOrBlank()) {
        item { Text(ui.bannerMessage, color = OrbitColors.CyanPulse) }
      }
    }
  }
}

@Composable
fun MasterDeviceDetailsScreen(
  ui: OrbitMasterUiState,
  onBack: () -> Unit,
  onStartRemoteControl: () -> Unit,
  onStartScreenShare: () -> Unit,
  onOpenFiles: () -> Unit,
  onOpenApps: () -> Unit,
  onOpenPermissions: () -> Unit,
  onOpenPolicies: () -> Unit,
  onUnpair: (String) -> Unit
) {
  val dev = ui.selectedDevice
  Column(modifier = Modifier.fillMaxSize()) {
    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = OrbitColors.TextPrimary)
      }
      Text(dev?.deviceName ?: "Device Details", style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
    }

    if (dev == null) {
      Box(modifier = Modifier.padding(20.dp)) {
        OrbitEmptyState(Icons.Default.PhoneAndroid, "No Device Selected", "Select a paired device from the fleet list first.")
      }
      return@Column
    }

    LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      item {
        OrbitGlassCard(borderColor = OrbitColors.VioletBorder) {
          Text("${dev.manufacturer} ${dev.model}", style = MaterialTheme.typography.titleLarge, color = OrbitColors.TextPrimary)
          Text("Android ${dev.androidVersion} (API ${dev.sdkInt}) • Node v${dev.nodeAppVersion}", style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextSecondary)
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OrbitStatusPill("Battery ${dev.telemetry.batteryPercent}% ${if (dev.telemetry.isCharging) "⚡" else ""}", OrbitColors.EmeraldOnline)
            OrbitStatusPill(if (dev.screenSharingActive) "SCREEN LIVE" else "SCREEN IDLE", if (dev.screenSharingActive) OrbitColors.CyanPulse else OrbitColors.TextSecondary)
          }
          Spacer(Modifier.height(8.dp))
          Text(
            "Storage: ${OrbitFormatUtils.formatBytes(dev.telemetry.storageUsedBytes)} / ${OrbitFormatUtils.formatBytes(dev.telemetry.storageTotalBytes)}",
            style = MaterialTheme.typography.labelSmall,
            color = OrbitColors.TextSecondary
          )
          Text(
            "Network: ${dev.telemetry.networkType} | Wi-Fi: ${dev.telemetry.wifiEnabled} | BT: ${dev.telemetry.bluetoothEnabled} | GPS: ${dev.telemetry.gpsEnabled}",
            style = MaterialTheme.typography.labelSmall,
            color = OrbitColors.TextSecondary
          )
          Text("Session: ${dev.activeSessionId ?: "None"}", style = MaterialTheme.typography.labelSmall, color = OrbitColors.CyanPulse)
        }
      }

      item {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
          OrbitGradientButton("Remote Control", onClick = onStartRemoteControl, icon = Icons.Default.Gamepad, modifier = Modifier.weight(1f))
          OrbitGradientButton("View Screen", onClick = onStartScreenShare, icon = Icons.Default.ScreenShare, modifier = Modifier.weight(1f))
        }
      }

      item {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          OutlinedButton(onClick = onOpenFiles, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Files") }
          OutlinedButton(onClick = onOpenApps, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Apps") }
          OutlinedButton(onClick = onOpenPermissions, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Perms") }
          OutlinedButton(onClick = onOpenPolicies, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Policy") }
        }
      }

      item {
        Text("Capability Detection Engine (${dev.capabilities.size})", style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextSecondary)
      }

      items(dev.capabilities) { cap ->
        OrbitGlassCard(contentPadding = PaddingValues(12.dp)) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(cap.label, style = MaterialTheme.typography.bodyLarge, color = OrbitColors.TextPrimary, modifier = Modifier.weight(1f))
            OrbitStatusPill(
              label = when {
                !cap.supported -> "UNSUPPORTED"
                cap.enabledNow -> "READY"
                else -> "NEEDS PERM"
              },
              color = when {
                !cap.supported -> OrbitColors.CrimsonAlert
                cap.enabledNow -> OrbitColors.EmeraldOnline
                else -> OrbitColors.AmberWarning
              }
            )
          }
          cap.reasonIfUnavailable?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, style = MaterialTheme.typography.labelSmall, color = OrbitColors.TextSecondary)
          }
        }
      }

      item {
        Button(
          onClick = { onUnpair(dev.id) },
          colors = ButtonDefaults.buttonColors(containerColor = OrbitColors.CrimsonAlert),
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) {
          Text("Unpair Device")
        }
      }
    }
  }
}
