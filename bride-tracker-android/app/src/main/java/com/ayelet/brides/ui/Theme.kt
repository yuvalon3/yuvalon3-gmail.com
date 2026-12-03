package com.ayelet.brides.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Brand palette from ayelethasharv.com: blush pinks, gold, charcoal.
object Brand {
    val Gold = Color(0xFFBA9521)
    val GoldDark = Color(0xFF8A6D14)
    val GoldLight = Color(0xFFF3E7C4)
    val Pink = Color(0xFFF78DA7)
    val PinkDeep = Color(0xFFD9607F)
    val Blush = Color(0xFFFDE7EE)
    val BlushLight = Color(0xFFFFF7F9)
    val Ink = Color(0xFF222222)
    val InkSoft = Color(0xFF6B5E62)
    val WhatsApp = Color(0xFF25D366)
}

private val colors = lightColorScheme(
    primary = Brand.Gold,
    onPrimary = Color.White,
    primaryContainer = Brand.GoldLight,
    onPrimaryContainer = Brand.GoldDark,
    secondary = Brand.Pink,
    onSecondary = Color.White,
    secondaryContainer = Brand.Blush,
    onSecondaryContainer = Brand.Ink,
    tertiary = Brand.PinkDeep,
    background = Brand.BlushLight,
    onBackground = Brand.Ink,
    surface = Color.White,
    onSurface = Brand.Ink,
    surfaceVariant = Brand.Blush,
    onSurfaceVariant = Brand.InkSoft,
    surfaceContainer = Brand.BlushLight,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Brand.Blush,
    surfaceContainerLow = Color.White,
    outline = Color(0xFFE8C9D2),
    outlineVariant = Color(0xFFF3DCE3),
)

private val serif = FontFamily.Serif
private val type = Typography().let { t ->
    t.copy(
        headlineMedium = t.headlineMedium.copy(fontFamily = serif, fontWeight = FontWeight.Bold, color = Brand.Ink),
        headlineSmall = t.headlineSmall.copy(fontFamily = serif, fontWeight = FontWeight.Bold),
        titleLarge = t.titleLarge.copy(fontFamily = serif, fontWeight = FontWeight.Bold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun BrandTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = type) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { content() }
    }
}

@Composable
fun SectionCard(
    title: String,
    emoji: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Brand.Blush),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(32.dp).clip(CircleShape).background(Brand.Blush),
                    contentAlignment = Alignment.Center,
                ) { Text(emoji, fontSize = 16.sp) }
                Spacer(Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, color = Brand.GoldDark, modifier = Modifier.weight(1f))
                trailing?.invoke()
            }
            Spacer(Modifier.padding(top = 8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
        }
    }
}

@Composable
fun Pill(text: String, bg: Color = Brand.Blush, fg: Color = Brand.Ink) {
    Text(
        text,
        style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = fg),
        modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 10.dp, vertical = 3.dp),
    )
}

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = Brand.InkSoft, modifier = modifier)
}
