package com.orbitcontrol.node.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.orbitcontrol.node.services.OrbitNodeRuntime
import com.orbitcontrol.node.services.OrbitScreenShareService
import com.orbitcontrol.shared.models.ConnectionQuality
import com.orbitcontrol.shared.models.PermissionCategory
import com.orbitcontrol.shared.ui.*
import com.orbitcontrol.shared.utils.OemCompatibilityProfile
import com.orbitcontrol.shared.utils.OrbitFormatUtils
import kotlinx.serialization.Serializable

@Serializable sealed interface NodeRoute {
  @Serializable data object Welcome : NodeRoute
  @Serializable data object DeviceRegistration : NodeRoute
  @Serializable data object QrPairing : NodeRoute
  @Serializable data object PairingApproval : NodeRoute
  @Serializable data object PermissionSetup : NodeRoute
  @Serializable data object ConnectionStatus : NodeRoute
  @Serializable data object ActiveSession : NodeRoute
  @Serializable data object PrivacyControls : NodeRoute
  @Serializable data object ActivityHistory : NodeRoute
  @Serializable data object UnpairDevice : NodeRoute
  @Serializable data object Settings : NodeRoute
}

@Composable
fun OrbitNodeRoot(vm: OrbitNodeViewModel) {
  val nav = rememberNavController()
  val ui by vm.uiState.collectAsState()
  val conn by vm.connectionQuality.collectAsState()
  val latency by vm.latencyMs.collectAsState()
  val activeSession by vm.activeSession.collectAsState()
  val activityLog by vm.activityLog.collectAsState()

  OrbitControlTheme {
    OrbitBackdrop {
      NavHost(
        navController = nav,
        startDestination = if (ui.isPaired) NodeRoute.ConnectionStatus else NodeRoute.Welcome,
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
      ) {
        composable<NodeRoute.Welcome> {
          NodeWelcomeScreen(
            onScanQr = { nav.navigate(NodeRoute.QrPairing) },
            onRegisterDirect = { nav.navigate(NodeRoute.DeviceRegistration) }
          )
        }
        composable<NodeRoute.DeviceRegistration> {
          BackHandler { nav.popBackStack() }
          NodeRegistrationScreen(
            ui = ui,
            onBack = { nav.popBackStack() },
            onRegister = { srv, name, email, pass ->
              vm.updateServerAndName(srv, name)
              vm.registerAndSignIn(email, pass) {
                nav.navigate(NodeRoute.PermissionSetup) {
                  popUpTo<NodeRoute.Welcome> { inclusive = false }
                }
              }
            }
          )
        }
        composable<NodeRoute.QrPairing> {
          BackHandler { nav.popBackStack() }
          NodeQrPairingScreen(
            ui = ui,
            onBack = { nav.popBackStack() },
            onSubmitQrOrCode = { raw ->
              vm.parseQrOrCode(raw) {
                nav.navigate(NodeRoute.PairingApproval)
              }
            }
          )
        }
        composable<NodeRoute.PairingApproval> {
          BackHandler { nav.popBackStack() }
          NodePairingApprovalScreen(
            ui = ui,
            onApprove = {
              vm.approvePendingPairing(true) {
                nav.navigate(NodeRoute.PermissionSetup) {
                  popUpTo<NodeRoute.Welcome> { inclusive = false }
                }
              }
            },
            onReject = {
              vm.approvePendingPairing(false) { nav.popBackStack() }
            }
          )
        }
        composable<NodeRoute.PermissionSetup> {
          BackHandler { nav.popBackStack() }
          NodePermissionSetupScreen(
            vm = vm,
            ui = ui,
            onBack = { nav.popBackStack() },
            onContinue = { nav.navigate(NodeRoute.ConnectionStatus) }
          )
        }
        composable<NodeRoute.ConnectionStatus> {
          NodeConnectionStatusScreen(
            ui = ui,
            connectionQuality = conn,
            latencyMs = latency,
            hasActiveSession = activeSession != null,
            onReconnect = { vm.connectStandby() },
            onRefresh = { vm.refreshDiagnostics() },
            onOpenActiveSession = { nav.navigate(NodeRoute.ActiveSession) },
            onOpenPermissions = { nav.navigate(NodeRoute.PermissionSetup) },
            onOpenPrivacy = { nav.navigate(NodeRoute.PrivacyControls) },
            onOpenHistory = { nav.navigate(NodeRoute.ActivityHistory) },
            onOpenSettings = { nav.navigate(NodeRoute.Settings) },
            onOpenUnpair = { nav.navigate(NodeRoute.UnpairDevice) },
            onOpenPairing = { nav.navigate(NodeRoute.QrPairing) }
          )
        }
        composable<NodeRoute.ActiveSession> {
          BackHandler { nav.popBackStack() }
          NodeActiveSessionScreen(
            vm = vm,
            onBack = { nav.popBackStack() }
          )
        }
        composable<NodeRoute.PrivacyControls> {
          BackHandler { nav.popBackStack() }
          NodePrivacyControlsScreen(
            vm = vm,
            onBack = { nav.popBackStack() }
          )
        }
        composable<NodeRoute.ActivityHistory> {
          BackHandler { nav.popBackStack() }
          NodeActivityHistoryScreen(
            logs = activityLog,
            onBack = { nav.popBackStack() }
          )
        }
        composable<NodeRoute.UnpairDevice> {
          BackHandler { nav.popBackStack() }
          NodeUnpairScreen(
            ui = ui,
            onBack = { nav.popBackStack() },
            onConfirmUnpair = {
              vm.unpairDevice {
                nav.navigate(NodeRoute.Welcome) {
                  popUpTo(0) { inclusive = true }
                }
              }
            }
          )
        }
        composable<NodeRoute.Settings> {
          BackHandler { nav.popBackStack() }
          NodeSettingsScreen(
            vm = vm,
            ui = ui,
            onBack = { nav.popBackStack() }
          )
        }
      }
    }
  }
}

@Composable
private fun NodeTopBar(title: String, onBack: (() -> Unit)? = null) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    if (onBack != null) {
      IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = OrbitColors.TextPrimary)
      }
    }
    Text(title, style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
  }
}

@Composable
private fun NodeWelcomeScreen(
  onScanQr: () -> Unit,
  onRegisterDirect: () -> Unit
) {
  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(20.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp)
  ) {
    item {
      Image(
        painter = painterResource(id = com.orbitcontrol.shared.ui.R.drawable.img_node_shield),
        contentDescription = "ORBIT NODE Shield",
        contentScale = ContentScale.Crop,
        modifier = Modifier
          .fillMaxWidth()
          .height(210.dp)
          .clip(RoundedCornerShape(22.dp))
      )
    }
    item {
      OrbitStatusPill("ORBIT NODE AGENT", OrbitColors.RoyalViolet)
      Spacer(Modifier.height(10.dp))
      Text("Managed Companion Node", style = MaterialTheme.typography.displaySmall, color = OrbitColors.TextPrimary)
      Spacer(Modifier.height(6.dp))
      Text(
        "Pair this device with ORBIT MASTER under full transparency. You control every permission, privacy boundary, and an instant Kill Switch.",
        style = MaterialTheme.typography.bodyLarge,
        color = OrbitColors.TextSecondary
      )
    }
    item {
      OrbitGradientButton(
        text = "Pair via QR Code",
        icon = Icons.Default.QrCodeScanner,
        onClick = onScanQr,
        testTag = "node_scan_qr_button",
        modifier = Modifier.fillMaxWidth()
      )
    }
    item {
      OutlinedButton(
        onClick = onRegisterDirect,
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 50.dp)
          .testTag("node_register_button"),
        shape = RoundedCornerShape(14.dp)
      ) {
        Icon(Icons.Default.AppRegistration, contentDescription = null, tint = OrbitColors.CyanPulse)
        Spacer(Modifier.width(8.dp))
        Text("Register with Account & Server URL", color = OrbitColors.TextPrimary)
      }
    }
  }
}

@Composable
private fun NodeRegistrationScreen(
  ui: OrbitNodeUiState,
  onBack: () -> Unit,
  onRegister: (String, String, String, String) -> Unit
) {
  var serverUrl by remember(ui.serverUrl) { mutableStateOf(ui.serverUrl) }
  var deviceName by remember(ui.deviceName) { mutableStateOf(ui.deviceName) }
  var email by remember(ui.accountEmail) { mutableStateOf(ui.accountEmail) }
  var password by remember { mutableStateOf("") }

  Column(modifier = Modifier.fillMaxSize()) {
    NodeTopBar("Device Registration", onBack)
    LazyColumn(
      contentPadding = PaddingValues(20.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      item {
        OrbitGlassCard {
          Text("Hardware Identity", style = MaterialTheme.typography.labelLarge, color = OrbitColors.CyanPulse)
          Spacer(Modifier.height(6.dp))
          Text("UUID: ${ui.deviceId}", style = MaterialTheme.typography.labelSmall, color = OrbitColors.TextSecondary)
          Text("Keystore FP: ${ui.fingerprint}", style = MaterialTheme.typography.labelSmall, color = OrbitColors.TextSecondary)
        }
      }
      item {
        OutlinedTextField(value = serverUrl, onValueChange = { serverUrl = it }, label = { Text("ORBIT Server URL") }, modifier = Modifier.fillMaxWidth())
      }
      item {
        OutlinedTextField(value = deviceName, onValueChange = { deviceName = it }, label = { Text("Device Display Name") }, modifier = Modifier.fillMaxWidth())
      }
      item {
        OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Owner Email") }, modifier = Modifier.fillMaxWidth())
      }
      item {
        OutlinedTextField(
          value = password,
          onValueChange = { password = it },
          label = { Text("Password (8+ chars)") },
          visualTransformation = PasswordVisualTransformation(),
          modifier = Modifier.fillMaxWidth()
        )
      }
      if (!ui.statusMessage.isNullOrBlank()) {
        item { Text(ui.statusMessage, color = OrbitColors.AmberWarning, style = MaterialTheme.typography.bodyMedium) }
      }
      item {
        OrbitGradientButton(
          text = if (ui.isBusy) "Registering..." else "Register & Link Device",
          enabled = !ui.isBusy && email.contains("@") && password.length >= 8,
          onClick = { onRegister(serverUrl, deviceName, email, password) },
          modifier = Modifier.fillMaxWidth()
        )
      }
    }
  }
}

@Composable
private fun NodeQrPairingScreen(
  ui: OrbitNodeUiState,
  onBack: () -> Unit,
  onSubmitQrOrCode: (String) -> Unit
) {
  val context = LocalContext.current
  var hasCamPerm by remember {
    mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
  }
  val camLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    hasCamPerm = granted
  }
  var manualCode by remember { mutableStateOf("") }
  var decodedOnce by remember { mutableStateOf(false) }

  Column(modifier = Modifier.fillMaxSize()) {
    NodeTopBar("QR Pairing", onBack)
    LazyColumn(
      contentPadding = PaddingValues(20.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
      item {
        if (hasCamPerm) {
          OrbitCameraQrScanner(
            modifier = Modifier
              .fillMaxWidth()
              .height(280.dp)
          ) { raw ->
            if (!decodedOnce) {
              decodedOnce = true
              onSubmitQrOrCode(raw)
            }
          }
        } else {
          OrbitEmptyState(
            icon = Icons.Default.CameraAlt,
            title = "Camera Permission Needed for QR",
            subtitle = "Grant Camera permission to scan the QR code displayed on ORBIT MASTER, or enter the pairing code below.",
            actionLabel = "Grant Camera Permission",
            onAction = { camLauncher.launch(Manifest.permission.CAMERA) }
          )
        }
      }
      item {
        OutlinedTextField(
          value = manualCode,
          onValueChange = { manualCode = it },
          label = { Text("Manual Pairing Code or orbitcontrol:// URI") },
          modifier = Modifier.fillMaxWidth()
        )
      }
      if (!ui.statusMessage.isNullOrBlank()) {
        item { Text(ui.statusMessage, color = OrbitColors.AmberWarning) }
      }
      item {
        OrbitGradientButton(
          text = if (ui.isBusy) "Verifying..." else "Verify Pairing Token",
          enabled = manualCode.isNotBlank() && !ui.isBusy,
          onClick = { onSubmitQrOrCode(manualCode) },
          modifier = Modifier.fillMaxWidth()
        )
      }
    }
  }
}

@Composable
private fun NodePairingApprovalScreen(
  ui: OrbitNodeUiState,
  onApprove: () -> Unit,
  onReject: () -> Unit
) {
  val tok = ui.pendingPairingToken
  Column(modifier = Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
    OrbitStatusPill("EXPLICIT OWNER APPROVAL", OrbitColors.AmberWarning)
    Text("Approve Device Link?", style = MaterialTheme.typography.headlineMedium, color = OrbitColors.TextPrimary)
    OrbitGlassCard {
      Text("Master Controller: ${tok?.masterDeviceName ?: "ORBIT MASTER"}", style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
      Spacer(Modifier.height(6.dp))
      Text("Pairing Code: ${tok?.code ?: "-"}", style = MaterialTheme.typography.labelSmall, color = OrbitColors.CyanPulse)
      Text("Mode: ${tok?.mode?.name ?: "ONE_TIME"}", style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextSecondary)
      Text("Server: ${tok?.serverBaseUrl ?: ui.serverUrl}", style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextSecondary)
      Spacer(Modifier.height(8.dp))
      Text(
        "Approving binds this device's Keystore identity to your ORBIT account. You can revoke permissions or unpair anytime.",
        style = MaterialTheme.typography.bodyMedium,
        color = OrbitColors.TextSecondary
      )
    }
    OrbitGradientButton("Approve & Generate Device Keys", onClick = onApprove, icon = Icons.Default.CheckCircle, modifier = Modifier.fillMaxWidth())
    OutlinedButton(onClick = onReject, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
      Text("Reject Request", color = OrbitColors.CrimsonAlert)
    }
  }
}

@Composable
private fun NodePermissionSetupScreen(
  vm: OrbitNodeViewModel,
  ui: OrbitNodeUiState,
  onBack: () -> Unit,
  onContinue: () -> Unit
) {
  val context = LocalContext.current
  val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.refreshDiagnostics() }
  val camLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.refreshDiagnostics() }
  val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.refreshDiagnostics() }
  val locLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.refreshDiagnostics() }
  val btLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.refreshDiagnostics() }

  val oemAdvice = remember { OemCompatibilityProfile.adviceFor(OemCompatibilityProfile.detectVendor()) }

  Column(modifier = Modifier.fillMaxSize()) {
    NodeTopBar("Permission Management Engine", onBack)
    LazyColumn(
      modifier = Modifier.weight(1f),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      item {
        OrbitGlassCard(borderColor = OrbitColors.VioletBorder) {
          Text("OEM Profile: ${oemAdvice.osSkinName}", style = MaterialTheme.typography.titleMedium, color = OrbitColors.CyanPulse)
          Spacer(Modifier.height(4.dp))
          Text(oemAdvice.backgroundExecutionNotes, style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextSecondary)
        }
      }
      PermissionCategory.entries.forEach { category ->
        val itemsForCat = ui.permissions.filter { it.category == category }
        item {
          Text(
            "${category.name} PERMISSIONS (${itemsForCat.count { it.isGranted }}/${itemsForCat.size})",
            style = MaterialTheme.typography.labelLarge,
            color = OrbitColors.ElectricBlueGlow
          )
        }
        items(itemsForCat, key = { it.key.name }) { perm ->
          OrbitGlassCard {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(perm.title, style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary, modifier = Modifier.weight(1f))
              OrbitStatusPill(
                label = if (perm.isGranted) "GRANTED" else "MISSING",
                color = if (perm.isGranted) OrbitColors.EmeraldOnline else OrbitColors.AmberWarning
              )
            }
            Spacer(Modifier.height(6.dp))
            Text(perm.reason, style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextSecondary)
            Spacer(Modifier.height(4.dp))
            Text("Grant: ${perm.grantMethod}", style = MaterialTheme.typography.labelSmall, color = OrbitColors.TextSecondary)
            Text("Revoke: ${perm.revokeMethod}", style = MaterialTheme.typography.labelSmall, color = OrbitColors.TextSecondary)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedButton(
                onClick = {
                  when (perm.key) {
                    com.orbitcontrol.shared.models.PermissionKey.POST_NOTIFICATIONS ->
                      if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    com.orbitcontrol.shared.models.PermissionKey.CAMERA ->
                      camLauncher.launch(Manifest.permission.CAMERA)
                    com.orbitcontrol.shared.models.PermissionKey.RECORD_AUDIO ->
                      micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    com.orbitcontrol.shared.models.PermissionKey.ACCESS_COARSE_LOCATION ->
                      locLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                    com.orbitcontrol.shared.models.PermissionKey.BLUETOOTH_CONNECT ->
                      if (Build.VERSION.SDK_INT >= 31) btLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    else -> vm.permissionEngine.buildGrantIntent(perm.key)?.let { runCatching { context.startActivity(it) } }
                  }
                },
                modifier = Modifier.heightIn(min = 48.dp)
              ) {
                Text(if (perm.isGranted) "Manage" else "Grant Now")
              }
            }
          }
        }
      }
    }
    Box(modifier = Modifier.padding(16.dp)) {
      OrbitGradientButton("Continue to Node Console", onClick = {
        vm.refreshDiagnostics()
        onContinue()
      }, modifier = Modifier.fillMaxWidth())
    }
  }
}

@Composable
private fun NodeConnectionStatusScreen(
  ui: OrbitNodeUiState,
  connectionQuality: ConnectionQuality,
  latencyMs: Int,
  hasActiveSession: Boolean,
  onReconnect: () -> Unit,
  onRefresh: () -> Unit,
  onOpenActiveSession: () -> Unit,
  onOpenPermissions: () -> Unit,
  onOpenPrivacy: () -> Unit,
  onOpenHistory: () -> Unit,
  onOpenSettings: () -> Unit,
  onOpenUnpair: () -> Unit,
  onOpenPairing: () -> Unit
) {
  val statusColor = when (connectionQuality) {
    ConnectionQuality.EXCELLENT, ConnectionQuality.GOOD -> OrbitColors.EmeraldOnline
    ConnectionQuality.FAIR -> OrbitColors.AmberWarning
    else -> OrbitColors.CrimsonAlert
  }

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
        Column {
          Text("ORBIT NODE", style = MaterialTheme.typography.headlineMedium, color = OrbitColors.TextPrimary)
          Text(ui.deviceName, style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextSecondary)
        }
        OrbitStatusPill("${connectionQuality.name} ${if (latencyMs > 0) "${latencyMs}ms" else ""}", statusColor)
      }
    }

    if (hasActiveSession) {
      item {
        OrbitGlassCard(borderColor = OrbitColors.CrimsonAlert, onClick = onOpenActiveSession) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Default.Visibility, contentDescription = "Active Session", tint = OrbitColors.CrimsonAlert)
            Column(modifier = Modifier.weight(1f)) {
              Text("REMOTE SESSION ACTIVE", style = MaterialTheme.typography.titleMedium, color = OrbitColors.CrimsonAlert)
              Text("Tap to inspect or trigger Emergency Kill Switch", style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextPrimary)
            }
          }
        }
      }
    }

    item {
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        OrbitMetricTile("Battery", "${ui.telemetry?.batteryPercent ?: 0}%", Icons.Default.BatteryChargingFull, OrbitColors.EmeraldOnline, Modifier.weight(1f))
        OrbitMetricTile("Network", ui.telemetry?.networkType ?: "Offline", Icons.Default.Wifi, OrbitColors.CyanPulse, Modifier.weight(1f))
      }
    }

    item {
      OrbitGlassCard {
        Text("Node Control Panel", style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OrbitGradientButton("Active Session", onClick = onOpenActiveSession, modifier = Modifier.weight(1f), icon = Icons.Default.Cast)
          OutlinedButton(onClick = { onRefresh(); onReconnect() }, modifier = Modifier.weight(1f).heightIn(min = 50.dp)) {
            Text("Reconnect")
          }
        }
      }
    }

    val navItems = listOf(
      Triple("Permission Engine", Icons.Default.Security, onOpenPermissions),
      Triple("Privacy Controls", Icons.Default.PrivacyTip, onOpenPrivacy),
      Triple("Activity History", Icons.Default.History, onOpenHistory),
      Triple("QR Pairing", Icons.Default.QrCodeScanner, onOpenPairing),
      Triple("Node Settings & SAF", Icons.Default.Settings, onOpenSettings),
      Triple("Unpair This Device", Icons.Default.LinkOff, onOpenUnpair)
    )
    items(navItems) { (title, icon, action) ->
      OrbitGlassCard(onClick = action) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          Icon(icon, contentDescription = title, tint = OrbitColors.ElectricBlueGlow)
          Text(title, style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary, modifier = Modifier.weight(1f))
          Icon(Icons.Default.ChevronRight, contentDescription = null, tint = OrbitColors.TextSecondary)
        }
      }
    }
  }
}

@Composable
private fun NodeActiveSessionScreen(vm: OrbitNodeViewModel, onBack: () -> Unit) {
  val context = LocalContext.current
  val sess by vm.activeSession.collectAsState()
  val camOn by vm.cameraActive.collectAsState()
  val micOn by vm.micActive.collectAsState()

  val projLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
    if (res.resultCode == android.app.Activity.RESULT_OK && res.data != null) {
      vm.startMediaProjection(res.resultCode, res.data!!)
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    NodeTopBar("Active Session & Screen Share", onBack)
    LazyColumn(
      contentPadding = PaddingValues(20.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
      item {
        OrbitGlassCard(borderColor = if (sess != null || OrbitScreenShareService.isProjectionActive()) OrbitColors.EmeraldOnline else OrbitColors.GlassBorder) {
          Text("Session: ${sess?.type?.name ?: "Standby Ready"}", style = MaterialTheme.typography.titleLarge, color = OrbitColors.TextPrimary)
          Spacer(Modifier.height(6.dp))
          Text("Screen Projection: ${if (OrbitScreenShareService.isProjectionActive()) "STREAMING" else "INACTIVE"}", color = OrbitColors.CyanPulse)
          Text("Camera Indicator: ${if (camOn) "ACTIVE" else "OFF"} | Mic: ${if (micOn) "ACTIVE" else "OFF"}", color = OrbitColors.TextSecondary)
          Spacer(Modifier.height(10.dp))
          OrbitGradientButton(
            text = "Authorize Screen Share (MediaProjection)",
            icon = Icons.Default.ScreenShare,
            onClick = {
              val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
              projLauncher.launch(mpm.createScreenCaptureIntent())
            },
            modifier = Modifier.fillMaxWidth()
          )
        }
      }
      item {
        Button(
          onClick = { vm.emergencyKillSession() },
          colors = ButtonDefaults.buttonColors(containerColor = OrbitColors.CrimsonAlert),
          modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("node_kill_switch_button"),
          shape = RoundedCornerShape(14.dp)
        ) {
          Icon(Icons.Default.StopCircle, contentDescription = "Emergency Stop", tint = Color.White)
          Spacer(Modifier.width(8.dp))
          Text("EMERGENCY KILL SWITCH — STOP ALL SESSIONS", color = Color.White)
        }
      }
    }
  }
}

@Composable
private fun NodePrivacyControlsScreen(vm: OrbitNodeViewModel, onBack: () -> Unit) {
  val s by vm.allowScreenShare.collectAsState()
  val t by vm.allowRemoteTouch.collectAsState()
  val c by vm.allowCamera.collectAsState()
  val m by vm.allowMic.collectAsState()
  val f by vm.allowFiles.collectAsState()
  val n by vm.allowNotifications.collectAsState()

  Column(modifier = Modifier.fillMaxSize()) {
    NodeTopBar("Privacy Boundaries", onBack)
    LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      val toggles = listOf(
        Triple("Allow Screen Sharing", s) { v: Boolean -> OrbitNodeRuntime.setPrivacy(screenShare = v) },
        Triple("Allow Remote Touch & Text", t) { v: Boolean -> OrbitNodeRuntime.setPrivacy(remoteTouch = v) },
        Triple("Allow Announced Camera Share", c) { v: Boolean -> OrbitNodeRuntime.setPrivacy(camera = v) },
        Triple("Allow Announced Microphone Share", m) { v: Boolean -> OrbitNodeRuntime.setPrivacy(mic = v) },
        Triple("Allow Authorized File Access", f) { v: Boolean -> OrbitNodeRuntime.setPrivacy(files = v) },
        Triple("Allow Notification Mirroring", n) { v: Boolean -> OrbitNodeRuntime.setPrivacy(notifications = v) }
      )
      items(toggles) { (label, checked, onChange) ->
        OrbitGlassCard {
          Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
            Switch(checked = checked, onCheckedChange = onChange)
          }
        }
      }
    }
  }
}

@Composable
private fun NodeActivityHistoryScreen(logs: List<String>, onBack: () -> Unit) {
  Column(modifier = Modifier.fillMaxSize()) {
    NodeTopBar("Node Activity History", onBack)
    if (logs.isEmpty()) {
      Box(modifier = Modifier.padding(20.dp)) {
        OrbitEmptyState(Icons.Default.History, "No Remote Actions Yet", "Every command, session start, and permission change appears here transparently.")
      }
    } else {
      LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(logs) { line ->
          OrbitGlassCard(contentPadding = PaddingValues(12.dp)) {
            Text(line, style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextPrimary)
          }
        }
      }
    }
  }
}

@Composable
private fun NodeUnpairScreen(ui: OrbitNodeUiState, onBack: () -> Unit, onConfirmUnpair: () -> Unit) {
  Column(modifier = Modifier.fillMaxSize()) {
    NodeTopBar("Unpair Device", onBack)
    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
      OrbitGlassCard(borderColor = OrbitColors.CrimsonAlert) {
        Text("Revoke Access & Unpair", style = MaterialTheme.typography.titleLarge, color = OrbitColors.CrimsonAlert)
        Spacer(Modifier.height(6.dp))
        Text(
          "This terminates any active session, clears Keystore device secrets, and removes ${ui.deviceName} from ORBIT MASTER.",
          style = MaterialTheme.typography.bodyMedium,
          color = OrbitColors.TextSecondary
        )
      }
      Button(
        onClick = onConfirmUnpair,
        colors = ButtonDefaults.buttonColors(containerColor = OrbitColors.CrimsonAlert),
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
      ) {
        Text("Confirm Unpair & Wipe Keys", color = Color.White)
      }
    }
  }
}

@Composable
private fun NodeSettingsScreen(vm: OrbitNodeViewModel, ui: OrbitNodeUiState, onBack: () -> Unit) {
  val safLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
    if (uri != null) vm.onSafFolderGranted(uri)
  }
  var serverInput by remember(ui.serverUrl) { mutableStateOf(ui.serverUrl) }
  var nameInput by remember(ui.deviceName) { mutableStateOf(ui.deviceName) }

  Column(modifier = Modifier.fillMaxSize()) {
    NodeTopBar("Node Settings & Enterprise DPC", onBack)
    LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      item {
        OutlinedTextField(value = serverInput, onValueChange = { serverInput = it }, label = { Text("Server Base URL") }, modifier = Modifier.fillMaxWidth())
      }
      item {
        OutlinedTextField(value = nameInput, onValueChange = { nameInput = it }, label = { Text("Device Name") }, modifier = Modifier.fillMaxWidth())
      }
      item {
        OrbitGradientButton("Save Node Endpoint", onClick = { vm.updateServerAndName(serverInput, nameInput) }, modifier = Modifier.fillMaxWidth())
      }
      item {
        OrbitGlassCard {
          Text("Storage Access Framework (SAF)", style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
          Text(ui.safFolderUri ?: "No external SAF tree selected (using scoped ORBIT workspace).", style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextSecondary)
          Spacer(Modifier.height(8.dp))
          OutlinedButton(onClick = { safLauncher.launch(null) }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Authorize Shared Folder")
          }
        }
      }
      item {
        OrbitGlassCard(borderColor = OrbitColors.VioletBorder) {
          Text("Android Enterprise Device Owner Setup", style = MaterialTheme.typography.titleMedium, color = OrbitColors.CyanPulse)
          Spacer(Modifier.height(6.dp))
          Text(vm.policyEngine.provisioningGuide(), style = MaterialTheme.typography.labelSmall, color = OrbitColors.TextSecondary)
        }
      }
      item {
        ui.telemetry?.let { t ->
          OrbitGlassCard {
            Text("Storage: ${OrbitFormatUtils.formatBytes(t.storageUsedBytes)} / ${OrbitFormatUtils.formatBytes(t.storageTotalBytes)}", style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextSecondary)
            Text("RAM: ${t.ramUsedMb}MB / ${t.ramTotalMb}MB | Screen: ${t.screenWidthPx}x${t.screenHeightPx}", style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextSecondary)
          }
        }
      }
    }
  }
}
