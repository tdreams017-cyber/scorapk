package com.orbitcontrol.shared.ui

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

@Composable
fun OrbitBackdrop(
  modifier: Modifier = Modifier,
  content: @Composable BoxScope.() -> Unit
) {
  Box(
    modifier = modifier
      .fillMaxSize()
      .background(OrbitColors.ObsidianBlack)
  ) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      drawCircle(
        brush = Brush.radialGradient(
          colors = listOf(OrbitColors.ElectricBlue.copy(alpha = 0.16f), Color.Transparent),
          center = Offset(size.width * 0.15f, size.height * 0.08f),
          radius = size.maxDimension * 0.55f
        ),
        radius = size.maxDimension * 0.55f,
        center = Offset(size.width * 0.15f, size.height * 0.08f)
      )
      drawCircle(
        brush = Brush.radialGradient(
          colors = listOf(OrbitColors.RoyalViolet.copy(alpha = 0.14f), Color.Transparent),
          center = Offset(size.width * 0.88f, size.height * 0.82f),
          radius = size.maxDimension * 0.50f
        ),
        radius = size.maxDimension * 0.50f,
        center = Offset(size.width * 0.88f, size.height * 0.82f)
      )
    }
    content()
  }
}

@Composable
fun OrbitGlassCard(
  modifier: Modifier = Modifier,
  borderColor: Color = OrbitColors.GlassBorder,
  onClick: (() -> Unit)? = null,
  contentPadding: PaddingValues = PaddingValues(16.dp),
  content: @Composable ColumnScope.() -> Unit
) {
  val cardModifier = if (onClick != null) {
    modifier
      .clip(MaterialTheme.shapes.medium)
      .clickable(onClick = onClick)
  } else {
    modifier
  }
  Surface(
    modifier = cardModifier,
    shape = MaterialTheme.shapes.medium,
    color = OrbitColors.GlassSurface,
    tonalElevation = 4.dp,
    border = BorderStroke(1.dp, borderColor)
  ) {
    Column(modifier = Modifier.padding(contentPadding), content = content)
  }
}

@Composable
fun OrbitGradientButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
  enabled: Boolean = true,
  testTag: String? = null
) {
  val taggedModifier = if (testTag != null) modifier.testTag(testTag) else modifier
  Button(
    onClick = onClick,
    enabled = enabled,
    modifier = taggedModifier.heightIn(min = 50.dp),
    shape = RoundedCornerShape(14.dp),
    colors = ButtonDefaults.buttonColors(
      containerColor = Color.Transparent,
      disabledContainerColor = Color(0xFF1F2937)
    ),
    contentPadding = PaddingValues(0.dp)
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 50.dp)
        .background(
          brush = if (enabled) {
            Brush.horizontalGradient(listOf(OrbitColors.ElectricBlue, OrbitColors.RoyalViolet))
          } else {
            Brush.horizontalGradient(listOf(Color(0xFF283044), Color(0xFF283044)))
          },
          shape = RoundedCornerShape(14.dp)
        )
        .padding(horizontal = 20.dp, vertical = 12.dp),
      contentAlignment = Alignment.Center
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        if (icon != null) {
          Icon(imageVector = icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
        Text(
          text = text,
          style = MaterialTheme.typography.labelLarge,
          color = Color.White,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
      }
    }
  }
}

@Composable
fun OrbitStatusPill(
  label: String,
  color: Color,
  modifier: Modifier = Modifier
) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(999.dp),
    color = color.copy(alpha = 0.14f),
    border = BorderStroke(1.dp, color.copy(alpha = 0.45f))
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
      Box(
        modifier = Modifier
          .size(7.dp)
          .clip(CircleShape)
          .background(color)
      )
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        maxLines = 1
      )
    }
  }
}

@Composable
fun OrbitMetricTile(
  label: String,
  value: String,
  icon: ImageVector,
  accent: Color = OrbitColors.ElectricBlue,
  modifier: Modifier = Modifier
) {
  OrbitGlassCard(modifier = modifier, contentPadding = PaddingValues(14.dp)) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      Box(
        modifier = Modifier
          .size(36.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(accent.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center
      ) {
        Icon(imageVector = icon, contentDescription = label, tint = accent, modifier = Modifier.size(20.dp))
      }
      Column {
        Text(
          text = value,
          style = MaterialTheme.typography.titleLarge,
          color = OrbitColors.TextPrimary,
          maxLines = 1
        )
        Text(
          text = label,
          style = MaterialTheme.typography.bodyMedium,
          color = OrbitColors.TextSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
      }
    }
  }
}

@Composable
fun OrbitEmptyState(
  icon: ImageVector,
  title: String,
  subtitle: String,
  modifier: Modifier = Modifier,
  actionLabel: String? = null,
  onAction: (() -> Unit)? = null
) {
  OrbitGlassCard(
    modifier = modifier.fillMaxWidth(),
    contentPadding = PaddingValues(24.dp)
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      Box(
        modifier = Modifier
          .size(56.dp)
          .clip(CircleShape)
          .background(OrbitColors.ElectricBlue.copy(alpha = 0.15f)),
        contentAlignment = Alignment.Center
      ) {
        Icon(
          imageVector = icon,
          contentDescription = title,
          tint = OrbitColors.CyanPulse,
          modifier = Modifier.size(28.dp)
        )
      }
      Text(
        text = title,
        style = MaterialTheme.typography.titleLarge,
        color = OrbitColors.TextPrimary
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = OrbitColors.TextSecondary
      )
      if (actionLabel != null && onAction != null) {
        Spacer(modifier = Modifier.height(4.dp))
        OrbitGradientButton(text = actionLabel, onClick = onAction)
      }
    }
  }
}

fun generateQrImageBitmap(content: String, sizePx: Int = 512): ImageBitmap {
  val hints = mapOf(
    EncodeHintType.MARGIN to 1,
    EncodeHintType.CHARACTER_SET to "UTF-8"
  )
  val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
  val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
  for (y in 0 until sizePx) {
    for (x in 0 until sizePx) {
      bmp.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    }
  }
  return bmp.asImageBitmap()
}

@Composable
fun OrbitQrCard(
  qrContent: String,
  caption: String,
  modifier: Modifier = Modifier,
  qrSize: Dp = 210.dp
) {
  val bitmap = remember(qrContent) {
    generateQrImageBitmap(qrContent.ifBlank { "orbitcontrol://pair" })
  }
  OrbitGlassCard(
    modifier = modifier,
    borderColor = OrbitColors.VioletBorder,
    contentPadding = PaddingValues(18.dp)
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color.White,
        modifier = Modifier.size(qrSize)
      ) {
        Image(
          bitmap = bitmap,
          contentDescription = "ORBIT Device Pairing QR Code",
          modifier = Modifier
            .fillMaxSize()
            .padding(10.dp)
        )
      }
      Text(
        text = caption,
        style = MaterialTheme.typography.labelSmall,
        color = OrbitColors.CyanPulse,
        fontWeight = FontWeight.Medium
      )
    }
  }
}
