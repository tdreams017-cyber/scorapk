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
        contentDescription = "مزامنة أجهزة ORBIT",
        contentScale = ContentScale.Crop,
        modifier = Modifier
          .fillMaxWidth()
          .height(230.dp)
          .clip(RoundedCornerShape(22.dp))
      )
    }
    item {
      OrbitStatusPill("منصة التحكم الشخصية متعددة الأجهزة", OrbitColors.ElectricBlueGlow)
      Spacer(Modifier.height(10.dp))
      Text("تحكّم بكل هواتفك الشخصية من لوحة قيادة واحدة.", style = MaterialTheme.typography.headlineMedium, color = OrbitColors.TextPrimary)
      Spacer(Modifier.height(8.dp))
      Text(
        "مشاهدة الشاشة مباشرة، التحكم بالإيماءات عبر إمكانية الوصول، نقل الملفات بالتحقق SHA-256، إدارة التطبيقات، وسياسات المالك عبر اتصال WebSocket و WebRTC المشفّر.",
        style = MaterialTheme.typography.bodyLarge,
        color = OrbitColors.TextSecondary
      )
    }
    item {
      OrbitGlassCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = OrbitColors.EmeraldOnline)
          Column {
            Text("موافقة صريحة وشفافية كاملة", style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
            Text("اقتران QR صريح، مفاتيح Keystore، حماية من إعادة الإرسال، ومفتاح إيقاف فوري على كل جهاز.", style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextSecondary)
          }
        }
      }
    }
    item {
      OrbitGradientButton(
        text = "إنشاء حساب المالك",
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
        Text("تسجيل الدخول لحساب حالي", color = OrbitColors.TextPrimary)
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
  var useEmbedded by remember(ui.isEmbeddedServerMode) { mutableStateOf(ui.isEmbeddedServerMode) }
  var serverUrl by remember(ui.serverUrl) {
    mutableStateOf(if (ui.isEmbeddedServerMode) "" else ui.serverUrl)
  }
  var email by remember { mutableStateOf("") }
  var password by remember { mutableStateOf("") }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع", tint = OrbitColors.TextPrimary)
      }
      Text("تسجيل الدخول", style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
    }
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
      item {
        ServerModeSelector(
          useEmbedded = useEmbedded,
          lanRelayUrl = ui.lanRelayUrl,
          onModeChange = { useEmbedded = it }
        )
      }
      if (!useEmbedded) {
        item {
          OutlinedTextField(
            value = serverUrl,
            onValueChange = { serverUrl = it },
            label = { Text("رابط الخادم الخارجي (مثل https://... أو http://192.168.x.x:8443)") },
            modifier = Modifier.fillMaxWidth().testTag("login_server_input")
          )
        }
      }
      item {
        OutlinedTextField(
          value = email,
          onValueChange = { email = it },
          label = { Text("بريد المالك الإلكتروني") },
          modifier = Modifier.fillMaxWidth().testTag("login_email_input")
        )
      }
      item {
        OutlinedTextField(
          value = password,
          onValueChange = { password = it },
          label = { Text("كلمة المرور") },
          visualTransformation = PasswordVisualTransformation(),
          modifier = Modifier.fillMaxWidth().testTag("login_password_input")
        )
      }
      if (!ui.bannerMessage.isNullOrBlank()) {
        item { Text(ui.bannerMessage, color = OrbitColors.AmberWarning, style = MaterialTheme.typography.bodyMedium) }
      }
      item {
        val targetServer = if (useEmbedded) com.orbitcontrol.shared.network.OrbitNetworkUtils.EMBEDDED_LOOPBACK_URL else serverUrl
        OrbitGradientButton(
          text = if (ui.isLoading) "جاري التحقق..." else "دخول إلى ORBIT MASTER",
          enabled = !ui.isLoading && email.contains("@") && password.length >= 8 && (useEmbedded || serverUrl.isNotBlank()),
          onClick = { onLogin(targetServer, email, password) },
          testTag = "login_submit_button",
          modifier = Modifier.fillMaxWidth()
        )
      }
      item {
        TextButton(onClick = onGoRegister, modifier = Modifier.align(Alignment.CenterHorizontally)) {
          Text("ليس لديك حساب؟ أنشئ حساباً جديداً", color = OrbitColors.CyanPulse)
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
  var useEmbedded by remember(ui.isEmbeddedServerMode) { mutableStateOf(ui.isEmbeddedServerMode) }
  var serverUrl by remember(ui.serverUrl) {
    mutableStateOf(if (ui.isEmbeddedServerMode) "" else ui.serverUrl)
  }
  var displayName by remember { mutableStateOf("") }
  var email by remember { mutableStateOf("") }
  var password by remember { mutableStateOf("") }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع", tint = OrbitColors.TextPrimary)
      }
      Text("إنشاء حساب ORBIT", style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
    }
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
      item {
        ServerModeSelector(
          useEmbedded = useEmbedded,
          lanRelayUrl = ui.lanRelayUrl,
          onModeChange = { useEmbedded = it }
        )
      }
      if (!useEmbedded) {
        item {
          OutlinedTextField(
            value = serverUrl,
            onValueChange = { serverUrl = it },
            label = { Text("رابط الخادم الخارجي (مثل https://... أو http://192.168.x.x:8443)") },
            modifier = Modifier.fillMaxWidth()
          )
        }
      }
      item {
        OutlinedTextField(
          value = displayName,
          onValueChange = { displayName = it },
          label = { Text("الاسم الظاهر") },
          modifier = Modifier.fillMaxWidth().testTag("register_name_input")
        )
      }
      item {
        OutlinedTextField(
          value = email,
          onValueChange = { email = it },
          label = { Text("البريد الإلكتروني") },
          modifier = Modifier.fillMaxWidth().testTag("register_email_input")
        )
      }
      item {
        OutlinedTextField(
          value = password,
          onValueChange = { password = it },
          label = { Text("كلمة المرور (8 أحرف على الأقل)") },
          visualTransformation = PasswordVisualTransformation(),
          modifier = Modifier.fillMaxWidth().testTag("register_password_input")
        )
      }
      if (!ui.bannerMessage.isNullOrBlank()) {
        item { Text(ui.bannerMessage, color = OrbitColors.AmberWarning) }
      }
      item {
        val targetServer = if (useEmbedded) com.orbitcontrol.shared.network.OrbitNetworkUtils.EMBEDDED_LOOPBACK_URL else serverUrl
        OrbitGradientButton(
          text = if (ui.isLoading) "جاري إنشاء الحساب..." else "إنشاء الحساب ودخول لوحة التحكم",
          enabled = !ui.isLoading && displayName.isNotBlank() && email.contains("@") && password.length >= 8 && (useEmbedded || serverUrl.isNotBlank()),
          onClick = { onRegister(targetServer, displayName, email, password) },
          testTag = "register_submit_button",
          modifier = Modifier.fillMaxWidth()
        )
      }
    }
  }
}

@Composable
private fun ServerModeSelector(
  useEmbedded: Boolean,
  lanRelayUrl: String?,
  onModeChange: (Boolean) -> Unit
) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      FilterChip(
        selected = useEmbedded,
        onClick = { onModeChange(true) },
        label = { Text("خادم مدمج (يعمل فوراً)") },
        leadingIcon = { Icon(Icons.Default.Hub, contentDescription = null, modifier = Modifier.size(16.dp)) }
      )
      FilterChip(
        selected = !useEmbedded,
        onClick = { onModeChange(false) },
        label = { Text("خادم خارجي مخصص") },
        leadingIcon = { Icon(Icons.Default.Cloud, contentDescription = null, modifier = Modifier.size(16.dp)) }
      )
    }
    if (useEmbedded) {
      OrbitGlassCard(contentPadding = PaddingValues(12.dp)) {
        Text(
          "يعمل الخادم محلياً داخل ORBIT MASTER بدون الحاجة لخادم خارجي.",
          style = MaterialTheme.typography.bodyMedium,
          color = OrbitColors.EmeraldOnline
        )
        if (!lanRelayUrl.isNullOrBlank()) {
          Spacer(Modifier.height(4.dp))
          Text(
            "عنوان ربط ORBIT NODE على نفس شبكة Wi-Fi:\n$lanRelayUrl",
            style = MaterialTheme.typography.labelSmall,
            color = OrbitColors.CyanPulse
          )
        }
      }
    }
  }
}
