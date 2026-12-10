package com.orbitcontrol.master.core

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.Image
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.orbitcontrol.shared.ui.*
import kotlinx.coroutines.delay

@Composable
fun MasterSplashScreen(
  isAuthenticated: Boolean,
  onNavigateNext: (Boolean) -> Unit
) {
  var visible by remember { mutableStateOf(false) }
  LaunchedEffect(isAuthenticated) {
    visible = true
    delay(750L)
    onNavigateNext(isAuthenticated)
  }

  Box(modifier = Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
    AnimatedVisibility(visible = visible, enter = fadeIn()) {
      Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        OrbitStatusPill("ORBIT CONTROL v1.0", OrbitColors.CyanPulse)
        Text("ORBIT MASTER", style = MaterialTheme.typography.displaySmall, color = OrbitColors.TextPrimary)
        Text(
          "تحكّم بكل أجهزتك من مكان واحد",
          style = MaterialTheme.typography.titleMedium,
          color = OrbitColors.ElectricBlueGlow
        )
        Spacer(Modifier.height(12.dp))
        CircularProgressIndicator(color = OrbitColors.RoyalViolet, strokeWidth = 3.dp)
      }
    }
  }
}

@Composable
fun MasterOnboardingScreen(
  onGetStarted: () -> Unit,
  onSignIn: () -> Unit
) {
  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(20.dp),
    verticalArrangement = Arrangement.spacedBy(18.dp)
  ) {
    item {
      Image(
        painter = painterResource(id = com.orbitcontrol.shared.ui.R.drawable.img_onboarding_sync),
        contentDescription = "ORBIT Multi-Device Mesh Sync",
        contentScale = ContentScale.Crop,
        modifier = Modifier
          .fillMaxWidth()
          .height(230.dp)
          .clip(RoundedCornerShape(22.dp))
      )
    }
    item {
      OrbitStatusPill("PERSONAL MULTI-DEVICE COMMAND", OrbitColors.ElectricBlueGlow)
      Spacer(Modifier.height(10.dp))
      Text("Control every personal Android node from one command deck.", style = MaterialTheme.typography.headlineMedium, color = OrbitColors.TextPrimary)
      Spacer(Modifier.height(8.dp))
      Text(
        "Live screen viewing, Accessibility gesture control, SHA-256 verified file transfers, app management, and Device Owner policies over encrypted WebSocket & WebRTC.",
        style = MaterialTheme.typography.bodyLarge,
        color = OrbitColors.TextSecondary
      )
    }
    item {
      OrbitGlassCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = OrbitColors.EmeraldOnline)
          Column {
            Text("Transparent Owner Consent", style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
            Text("Explicit QR pairing, Keystore keys, replay protection, and instant Kill Switch on every node.", style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextSecondary)
          }
        }
      }
    }
    item {
      OrbitGradientButton(
        text = "Create Owner Account",
        icon = Icons.Default.RocketLaunch,
        onClick = onGetStarted,
        testTag = "onboarding_register_button",
        modifier = Modifier.fillMaxWidth()
      )
    }
    item {
      OutlinedButton(
        onClick = onSignIn,
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("onboarding_login_button"),
        shape = RoundedCornerShape(14.dp)
      ) {
        Text("Sign In to Existing Account", color = OrbitColors.TextPrimary)
      }
    }
  }
}

@Composable
fun MasterLoginScreen(
  ui: OrbitMasterUiState,
  onBack: () -> Unit,
  onLogin: (String, String, String) -> Unit,
  onGoRegister: () -> Unit
) {
  var serverUrl by remember(ui.serverUrl) { mutableStateOf(ui.serverUrl) }
  var email by remember { mutableStateOf("") }
  var password by remember { mutableStateOf("") }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = OrbitColors.TextPrimary)
      }
      Text("Sign In", style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
    }
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
      item {
        OutlinedTextField(
          value = serverUrl,
          onValueChange = { serverUrl = it },
          label = { Text("Unified Backend URL") },
          modifier = Modifier.fillMaxWidth().testTag("login_server_input")
        )
      }
      item {
        OutlinedTextField(
          value = email,
          onValueChange = { email = it },
          label = { Text("Owner Email") },
          modifier = Modifier.fillMaxWidth().testTag("login_email_input")
        )
      }
      item {
        OutlinedTextField(
          value = password,
          onValueChange = { password = it },
          label = { Text("Password") },
          visualTransformation = PasswordVisualTransformation(),
          modifier = Modifier.fillMaxWidth().testTag("login_password_input")
        )
      }
      if (!ui.bannerMessage.isNullOrBlank()) {
        item { Text(ui.bannerMessage, color = OrbitColors.AmberWarning, style = MaterialTheme.typography.bodyMedium) }
      }
      item {
        OrbitGradientButton(
          text = if (ui.isLoading) "Authenticating..." else "Sign In to ORBIT MASTER",
          enabled = !ui.isLoading && email.contains("@") && password.length >= 8,
          onClick = { onLogin(serverUrl, email, password) },
          testTag = "login_submit_button",
          modifier = Modifier.fillMaxWidth()
        )
      }
      item {
        TextButton(onClick = onGoRegister, modifier = Modifier.align(Alignment.CenterHorizontally)) {
          Text("Need an account? Register here", color = OrbitColors.CyanPulse)
        }
      }
    }
  }
}

@Composable
fun MasterRegisterScreen(
  ui: OrbitMasterUiState,
  onBack: () -> Unit,
  onRegister: (String, String, String, String) -> Unit
) {
  var serverUrl by remember(ui.serverUrl) { mutableStateOf(ui.serverUrl) }
  var displayName by remember { mutableStateOf("") }
  var email by remember { mutableStateOf("") }
  var password by remember { mutableStateOf("") }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = OrbitColors.TextPrimary)
      }
      Text("Create ORBIT Account", style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
    }
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
      item {
        OutlinedTextField(
          value = serverUrl,
          onValueChange = { serverUrl = it },
          label = { Text("Unified Backend URL") },
          modifier = Modifier.fillMaxWidth()
        )
      }
      item {
        OutlinedTextField(
          value = displayName,
          onValueChange = { displayName = it },
          label = { Text("Display Name") },
          modifier = Modifier.fillMaxWidth().testTag("register_name_input")
        )
      }
      item {
        OutlinedTextField(
          value = email,
          onValueChange = { email = it },
          label = { Text("Email Address") },
          modifier = Modifier.fillMaxWidth().testTag("register_email_input")
        )
      }
      item {
        OutlinedTextField(
          value = password,
          onValueChange = { password = it },
          label = { Text("Password (min 8 chars)") },
          visualTransformation = PasswordVisualTransformation(),
          modifier = Modifier.fillMaxWidth().testTag("register_password_input")
        )
      }
      if (!ui.bannerMessage.isNullOrBlank()) {
        item { Text(ui.bannerMessage, color = OrbitColors.AmberWarning) }
      }
      item {
        OrbitGradientButton(
          text = if (ui.isLoading) "Creating Account..." else "Create Account & Enter Deck",
          enabled = !ui.isLoading && displayName.isNotBlank() && email.contains("@") && password.length >= 8,
          onClick = { onRegister(serverUrl, displayName, email, password) },
          testTag = "register_submit_button",
          modifier = Modifier.fillMaxWidth()
        )
      }
    }
  }
}
