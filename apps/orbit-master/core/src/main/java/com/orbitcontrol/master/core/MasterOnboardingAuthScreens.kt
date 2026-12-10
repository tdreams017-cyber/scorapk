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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.orbitcontrol.shared.network.OrbitGoogleAuthHelper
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
    delay(650L)
    onNavigateNext(isAuthenticated)
  }

  Box(modifier = Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
    AnimatedVisibility(visible = visible, enter = fadeIn()) {
      Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        OrbitStatusPill("ORBIT CLOUD • متصل بالإنترنت", OrbitColors.CyanPulse)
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
  webClientId: String,
  onAuthSuccess: () -> Unit,
  onOpenDetailsLogin: () -> Unit
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val credentialManager = remember(context) { CredentialManager.create(context) }
  var isLoading by remember { mutableStateOf(false) }
  var errorText by remember { mutableStateOf<String?>(null) }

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
          .height(220.dp)
          .clip(RoundedCornerShape(22.dp))
      )
    }
    item {
      OrbitStatusPill("يعمل عبر الإنترنت مباشرة بدون خادم محلي", OrbitColors.EmeraldOnline)
      Spacer(Modifier.height(10.dp))
      Text("تحكّم بكل هواتفك عن بُعد من أي مكان.", style = MaterialTheme.typography.headlineMedium, color = OrbitColors.TextPrimary)
      Spacer(Modifier.height(8.dp))
      Text(
        "يعمل عبر قاعدة بيانات سحابية مؤمّنة: سجّل الدخول بحساب Google نفسه في ORBIT MASTER و ORBIT NODE ليتصلا فوراً عبر الواي فاي أو بيانات الهاتف بدون الحاجة لخادم أو VPS.",
        style = MaterialTheme.typography.bodyLarge,
        color = OrbitColors.TextSecondary
      )
    }
    item {
      OrbitGlassCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          Icon(Icons.Default.CloudDone, contentDescription = null, tint = OrbitColors.EmeraldOnline)
          Column {
            Text("أمان سحابي معزول لحسابك", style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
            Text("كل أوامر التحكم والشاشة والملفات معزولة بالكامل لحساب Google الخاص بك وموثقة في السحابة.", style = MaterialTheme.typography.bodyMedium, color = OrbitColors.TextSecondary)
          }
        }
      }
    }
    if (!errorText.isNullOrBlank()) {
      item {
        Text(errorText!!, color = OrbitColors.AmberWarning, style = MaterialTheme.typography.bodyMedium)
      }
    }
    item {
      OrbitGradientButton(
        text = if (isLoading) "جاري التحقق من Google..." else "تسجيل الدخول بحساب Google",
        icon = Icons.Default.Login,
        enabled = !isLoading,
        onClick = {
          isLoading = true
          errorText = null
          OrbitGoogleAuthHelper.onGoogleSignInClicked(
            context = context,
            credentialManager = credentialManager,
            webClientId = webClientId,
            scope = scope,
            onAuthSuccess = {
              isLoading = false
              onAuthSuccess()
            },
            onAuthError = { msg ->
              isLoading = false
              errorText = msg
            },
            onAuthCancelled = {
              isLoading = false
            }
          )
        },
        testTag = "onboarding_register_button",
        modifier = Modifier.fillMaxWidth()
      )
    }
    item {
      OutlinedButton(
        onClick = onOpenDetailsLogin,
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("onboarding_login_button"),
        shape = RoundedCornerShape(14.dp)
      ) {
        Text("خيارات الدخول والربط السحابي", color = OrbitColors.TextPrimary)
      }
    }
  }
}

@Composable
fun MasterLoginScreen(
  webClientId: String,
  onBack: () -> Unit,
  onAuthSuccess: () -> Unit
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val credentialManager = remember(context) { CredentialManager.create(context) }
  var isLoading by remember { mutableStateOf(false) }
  var errorMessage by remember { mutableStateOf<String?>(null) }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع", tint = OrbitColors.TextPrimary)
      }
      Text("الدخول السحابي إلى ORBIT", style = MaterialTheme.typography.headlineSmall, color = OrbitColors.TextPrimary)
    }
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
      item {
        OrbitGlassCard(borderColor = OrbitColors.VioletBorder) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Default.Public, contentDescription = null, tint = OrbitColors.CyanPulse)
            Text("تشغيل سحابي عالمي (عبر الإنترنت)", style = MaterialTheme.typography.titleMedium, color = OrbitColors.TextPrimary)
          }
          Spacer(Modifier.height(8.dp))
          Text(
            "• لا يحتاج أي خادم محلي أو عنوان IP.\n" +
              "• يعمل بين أي هاتفين متصلين بالإنترنت من أي مكان.\n" +
              "• استخدم حساب Google نفسه على ORBIT MASTER و ORBIT NODE.",
            style = MaterialTheme.typography.bodyMedium,
            color = OrbitColors.TextSecondary
          )
        }
      }
      if (!errorMessage.isNullOrBlank()) {
        item {
          Text(errorMessage!!, color = OrbitColors.AmberWarning, style = MaterialTheme.typography.bodyMedium)
        }
      }
      item {
        OrbitGradientButton(
          text = if (isLoading) "جاري تسجيل الدخول..." else "المتابعة بحساب Google",
          icon = Icons.Default.AccountCircle,
          enabled = !isLoading,
          onClick = {
            isLoading = true
            errorMessage = null
            OrbitGoogleAuthHelper.onGoogleSignInClicked(
              context = context,
              credentialManager = credentialManager,
              webClientId = webClientId,
              scope = scope,
              onAuthSuccess = {
                isLoading = false
                onAuthSuccess()
              },
              onAuthError = { msg ->
                isLoading = false
                errorMessage = msg
              },
              onAuthCancelled = {
                isLoading = false
              }
            )
          },
          testTag = "login_submit_button",
          modifier = Modifier.fillMaxWidth()
        )
      }
    }
  }
}
