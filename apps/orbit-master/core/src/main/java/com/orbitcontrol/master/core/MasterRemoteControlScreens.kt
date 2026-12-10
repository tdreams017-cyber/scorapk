package com.orbitcontrol.master.core

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.orbitcontrol.shared.models.RemoteCommandType
import com.orbitcontrol.shared.models.SessionType
import com.orbitcontrol.shared.models.StreamQualityPreset
import com.orbitcontrol.shared.ui.*
import java.util.Locale

@Composable
fun MasterRemoteControlScreen(
  ui: OrbitMasterUiState,
  vm: OrbitMasterViewModel,
  onBack: () -> Unit,
  onOpenScreenViewer: () -> Unit
) {
  val dev = ui.selectedDevice
  var remoteText by remember { mutableStateOf("") }
  var volume by remember(dev?.telemetry?.volumeLevelPercent) {
    mutableFloatStateOf((dev?.telemetry?.volumeLevelPercent ?: 50).toFloat())
  }
  var brightness by remember(dev?.telemetry?.brightnessPercent) {
    mutableFloatStateOf((dev?.telemetry?.brightnessPercent ?: 60).toFloat())
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(14.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
          Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = OrbitColors.TextPrimary)
        }
        Column {
          Text("Remote Control", style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
          Text(dev?.deviceName ?: "No device", style = MaterialTheme.typography.labelSmall, color = OrbitColors.CyanPulse)
        }
      }
      if (ui.activeSession != null) {
        FilledTonalButton(onClick = { vm.stopActiveSession() }) {
          Icon(Icons.Default.Stop, contentDescription = "Stop Session", tint = OrbitColors.CrimsonAlert)
          Spacer(Modifier.width(4.dp))
          Text("Stop")
        }
      } else {
        FilledTonalButton(onClick = { vm.startRemoteSession(SessionType.REMOTE_CONTROL) }) {
          Text("Start Session")
        }
      }
    }

    LazyColumn(
      contentPadding = PaddingValues(18.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      ui.commandFeedback?.let { msg ->
        item {
          OrbitStatusPill(msg, OrbitColors.CyanPulse)
        }
      }

      item {
        OrbitGradientButton(
          text = "Open Live Screen Viewer",
          icon = Icons.Default.ScreenShare,
          onClick = onOpenScreenViewer,
          modifier = Modifier.fillMaxWidth()
        )
      }

      item {
        OrbitGlassCard(borderColor = OrbitColors.VioletBorder) {
          Text("Interactive Touch & Swipe Trackpad", style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
          Spacer(Modifier.height(8.dp))
          var padSize by remember { mutableStateOf(IntSize(1, 1)) }
          var dragStart by remember { mutableStateOf<Pair<Float, Float>?>(null) }
          var dragEnd by remember { mutableStateOf<Pair<Float, Float>?>(null) }
          Surface(
            modifier = Modifier
              .fillMaxWidth()
              .height(170.dp)
              .onSizeChanged { padSize = it }
              .pointerInput(Unit) {
                detectTapGestures(
                  onTap = { pos ->
                    val nx = (pos.x / padSize.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val ny = (pos.y / padSize.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                    vm.sendCommand(RemoteCommandType.TAP, mapOf("x" to "%.3f".format(Locale.US, nx), "y" to "%.3f".format(Locale.US, ny)))
                  },
                  onLongPress = { pos ->
                    val nx = (pos.x / padSize.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val ny = (pos.y / padSize.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                    vm.sendCommand(RemoteCommandType.LONG_PRESS, mapOf("x" to "%.3f".format(Locale.US, nx), "y" to "%.3f".format(Locale.US, ny)))
                  }
                )
              }
              .pointerInput(Unit) {
                detectDragGestures(
                  onDragStart = { start ->
                    dragStart = (start.x / padSize.width.coerceAtLeast(1)) to (start.y / padSize.height.coerceAtLeast(1))
                    dragEnd = dragStart
                  },
                  onDrag = { change, _ ->
                    dragEnd = (change.position.x / padSize.width.coerceAtLeast(1)) to (change.position.y / padSize.height.coerceAtLeast(1))
                  },
                  onDragEnd = {
                    val s = dragStart
                    val e = dragEnd
                    if (s != null && e != null) {
                      vm.sendCommand(
                        RemoteCommandType.SWIPE,
                        mapOf(
                          "x1" to "%.3f".format(Locale.US, s.first),
                          "y1" to "%.3f".format(Locale.US, s.second),
                          "x2" to "%.3f".format(Locale.US, e.first),
                          "y2" to "%.3f".format(Locale.US, e.second)
                        )
                      )
                    }
                  }
                )
              },
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF0A0F1D),
            border = BorderStroke(1.dp, OrbitColors.ElectricBlue.copy(alpha = 0.5f))
          ) {
            Box(contentAlignment = Alignment.Center) {
              Text("Tap, Long-Press, or Drag to Swipe on Node", style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextSecondary)
            }
          }
          Spacer(Modifier.height(10.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { vm.sendCommand(RemoteCommandType.SCROLL, mapOf("direction" to "UP")) }, modifier = Modifier.weight(1f)) { Text("Scroll Up") }
            OutlinedButton(onClick = { vm.sendCommand(RemoteCommandType.SCROLL, mapOf("direction" to "DOWN")) }, modifier = Modifier.weight(1f)) { Text("Scroll Dn") }
          }
        }
      }

      item {
        OrbitGlassCard {
          Text("System Navigation", style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { vm.sendCommand(RemoteCommandType.BACK) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Back") }
            OutlinedButton(onClick = { vm.sendCommand(RemoteCommandType.HOME) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Home") }
            OutlinedButton(onClick = { vm.sendCommand(RemoteCommandType.RECENTS) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Recents") }
          }
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { vm.sendCommand(RemoteCommandType.OPEN_NOTIFICATIONS) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Notifications") }
            OutlinedButton(onClick = { vm.sendCommand(RemoteCommandType.OPEN_SYSTEM_SETTINGS) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Settings") }
          }
        }
      }

      item {
        OrbitGlassCard {
          Text("Remote Text Injection", style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
              value = remoteText,
              onValueChange = { remoteText = it },
              label = { Text("Text for focused field") },
              modifier = Modifier.weight(1f)
            )
            OrbitGradientButton(
              text = "Send",
              enabled = remoteText.isNotBlank(),
              onClick = { vm.sendCommand(RemoteCommandType.INPUT_TEXT, mapOf("text" to remoteText)) },
              modifier = Modifier.width(96.dp)
            )
          }
        }
      }

      item {
        OrbitGlassCard {
          Text("Volume (${volume.toInt()}%) & Brightness (${brightness.toInt()}%)", style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
          Slider(
            value = volume,
            onValueChange = { volume = it },
            valueRange = 0f..100f,
            onValueChangeFinished = { vm.sendCommand(RemoteCommandType.SET_VOLUME, mapOf("percent" to volume.toInt().toString())) }
          )
          Slider(
            value = brightness,
            onValueChange = { brightness = it },
            valueRange = 5f..100f,
            onValueChangeFinished = { vm.sendCommand(RemoteCommandType.SET_BRIGHTNESS, mapOf("percent" to brightness.toInt().toString())) }
          )
        }
      }

      item {
        OrbitGlassCard {
          Text("Announced Camera & Audio Sharing", style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
          Text("Triggers visible foreground notification & indicator on ORBIT NODE.", style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextSecondary)
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.toggleCamera("FRONT") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
              Text(if (ui.cameraActive && ui.cameraLens == "FRONT") "Stop Front" else "Front Cam")
            }
            OutlinedButton(onClick = { vm.toggleCamera("BACK") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
              Text(if (ui.cameraActive && ui.cameraLens == "BACK") "Stop Rear" else "Rear Cam")
            }
            OutlinedButton(onClick = { vm.toggleMic() }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
              Text(if (ui.micActive) "Mute Mic" else "Mic Share")
            }
          }
        }
      }
    }
  }
}

@Composable
fun MasterScreenViewerScreen(
  ui: OrbitMasterUiState,
  vm: OrbitMasterViewModel,
  onBack: () -> Unit
) {
  var viewerSize by remember { mutableStateOf(IntSize(1, 1)) }

  Column(modifier = Modifier.fillMaxSize().background(OrbitColors.ObsidianBlack)) {
    if (!ui.isFullscreenViewer) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = OrbitColors.TextPrimary)
          }
          Column {
            Text("Screen Viewer", style = MaterialTheme.typography.titleLarge, color = OrbitColors.TextPrimary)
            Text("Frame #${ui.frameSequence} • ${ui.streamQuality.label}", style = MaterialTheme.typography.labelSmall, color = OrbitColors.CyanPulse)
          }
        }
        Row {
          IconButton(onClick = { vm.rotateViewer() }) {
            Icon(Icons.Default.RotateRight, contentDescription = "Rotate", tint = OrbitColors.TextPrimary)
          }
          IconButton(onClick = { vm.toggleFullscreen() }) {
            Icon(Icons.Default.Fullscreen, contentDescription = "Fullscreen", tint = OrbitColors.TextPrimary)
          }
        }
      }
    }

    Box(
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth()
        .padding(if (ui.isFullscreenViewer) 0.dp else 12.dp)
        .clip(RoundedCornerShape(if (ui.isFullscreenViewer) 0.dp else 18.dp))
        .background(Color(0xFF05070C))
        .onSizeChanged { viewerSize = it }
        .pointerInput(Unit) {
          detectTapGestures(
            onTap = { pos ->
              val nx = (pos.x / viewerSize.width.coerceAtLeast(1)).coerceIn(0f, 1f)
              val ny = (pos.y / viewerSize.height.coerceAtLeast(1)).coerceIn(0f, 1f)
              vm.sendCommand(RemoteCommandType.TAP, mapOf("x" to "%.3f".format(Locale.US, nx), "y" to "%.3f".format(Locale.US, ny)))
            },
            onLongPress = { pos ->
              val nx = (pos.x / viewerSize.width.coerceAtLeast(1)).coerceIn(0f, 1f)
              val ny = (pos.y / viewerSize.height.coerceAtLeast(1)).coerceIn(0f, 1f)
              vm.sendCommand(RemoteCommandType.LONG_PRESS, mapOf("x" to "%.3f".format(Locale.US, nx), "y" to "%.3f".format(Locale.US, ny)))
            }
          )
        },
      contentAlignment = Alignment.Center
    ) {
      val frame = ui.latestScreenFrame
      if (frame != null) {
        Image(
          bitmap = frame,
          contentDescription = "Live Remote Node Screen",
          contentScale = ContentScale.Fit,
          modifier = Modifier
            .fillMaxSize()
            .rotate(ui.screenRotationDeg.toFloat())
        )
      } else {
        OrbitEmptyState(
          icon = Icons.Default.CastConnected,
          title = "Waiting for Live Node Stream",
          subtitle = "Start a Screen Share session and accept MediaProjection on ORBIT NODE to receive live WebSocket/WebRTC frames here.",
          actionLabel = "Request Screen Share Session",
          onAction = { vm.startRemoteSession(SessionType.SCREEN_SHARE) },
          modifier = Modifier.padding(20.dp)
        )
      }

      if (ui.isFullscreenViewer) {
        IconButton(
          onClick = { vm.toggleFullscreen() },
          modifier = Modifier.align(Alignment.TopEnd).padding(16.dp)
        ) {
          Icon(Icons.Default.FullscreenExit, contentDescription = "Exit Fullscreen", tint = Color.White)
        }
      }
    }

    if (!ui.isFullscreenViewer) {
      Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
          StreamQualityPreset.entries.forEach { preset ->
            FilterChip(
              selected = ui.streamQuality == preset,
              onClick = { vm.setStreamQuality(preset) },
              label = { Text(preset.label.substringBefore(" ")) },
              modifier = Modifier.weight(1f)
            )
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          OutlinedButton(onClick = { vm.toggleStreamPause() }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
            Text(if (ui.isStreamPaused) "Resume" else "Pause")
          }
          OutlinedButton(onClick = { vm.sendCommand(RemoteCommandType.BACK) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
            Text("Back")
          }
          Button(
            onClick = { vm.stopActiveSession() },
            colors = ButtonDefaults.buttonColors(containerColor = OrbitColors.CrimsonAlert),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
          ) {
            Text("Stop")
          }
        }
      }
    }
  }
}
