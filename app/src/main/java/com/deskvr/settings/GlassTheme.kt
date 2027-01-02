package com.deskvr.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskvr.R
import com.deskvr.core.ui.GlassTokens

/** Compose theme generated from the same tokens as the VR glass UI (design/tokens.json). */
object GlassCompose {
    private val C = GlassTokens.Color
    val glass = Color(C.glassFlat)
    val stroke = Color(C.glassStroke)
    val raised = Color(C.surfaceRaised)
    val textPrimary = Color(C.textPrimary)
    val textSecondary = Color(C.textSecondary)
    val textAccent = Color(C.textAccent)
    val accent = Color(C.accent)
    val accentStrong = Color(C.accentStrong)
    val danger = Color(C.danger)
    val voidTop = Color(0xFF000000L or (C.voidTop and 0xFFFFFFL))
    val voidHorizon = Color(0xFF000000L or (C.voidHorizon and 0xFFFFFFL))
    val voidFloor = Color(0xFF000000L or (C.voidFloor and 0xFFFFFFL))

    val inter = FontFamily(
        Font(R.font.inter_regular, FontWeight.Normal),
        Font(R.font.inter_semibold, FontWeight.SemiBold),
        Font(R.font.inter_semibold, FontWeight.Bold),
    )

    private fun style(t: Float, lh: Float, w: FontWeight) = TextStyle(fontFamily = inter, fontSize = t.sp, lineHeight = lh.sp, fontWeight = w)

    val typography = Typography(
        headlineMedium = style(GlassTokens.Type.Display.size, GlassTokens.Type.Display.line, FontWeight.SemiBold),
        titleLarge = style(GlassTokens.Type.Title.size, GlassTokens.Type.Title.line, FontWeight.SemiBold),
        titleMedium = style(GlassTokens.Type.Headline.size, GlassTokens.Type.Headline.line, FontWeight.SemiBold),
        labelLarge = style(GlassTokens.Type.Label.size - 2f, GlassTokens.Type.Label.line - 2f, FontWeight.SemiBold),
        bodyLarge = style(GlassTokens.Type.Body.size - 1f, GlassTokens.Type.Body.line, FontWeight.Normal),
        bodyMedium = style(GlassTokens.Type.Caption.size, GlassTokens.Type.Caption.line, FontWeight.Normal),
        bodySmall = style(GlassTokens.Type.Micro.size, GlassTokens.Type.Micro.line + 2f, FontWeight.Normal),
    )

    val colors = darkColorScheme(
        primary = accentStrong, onPrimary = Color.White,
        secondary = Color.White, onSecondary = Color(C.onSelected),
        secondaryContainer = Color.White, onSecondaryContainer = Color(C.onSelected),
        background = voidTop, onBackground = textPrimary,
        surface = glass, onSurface = textPrimary, onSurfaceVariant = textSecondary,
        surfaceVariant = raised, outline = stroke, outlineVariant = stroke,
        error = danger,
    )

    val shapes = Shapes(
        small = RoundedCornerShape(GlassTokens.Radius.control.dp),
        medium = RoundedCornerShape(GlassTokens.Radius.card.dp),
        large = RoundedCornerShape(GlassTokens.Radius.panel.dp),
    )
}

@Composable
/** Text with no colour of its own was drawn in Compose's default BLACK on the dark background (the
 *  "DeskVR" title, "Phone: ..." and every setting label were nearly invisible on a Galaxy S23).
 *  Default text is now the token's primary white. */
fun GlassTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = GlassCompose.colors, typography = GlassCompose.typography, shapes = GlassCompose.shapes) {
        CompositionLocalProvider(LocalContentColor provides GlassCompose.textPrimary, content = content)
    }

/** The "void" background: the same gradient VR shows when passthrough is off. */
@Composable
fun VoidBackground(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(GlassCompose.voidTop, GlassCompose.voidHorizon, GlassCompose.voidFloor)))) { content() }
}

/** A glass card with a title, like the VR panels. */
@Composable
fun GlassSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(GlassTokens.Radius.panel.dp)
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp).clip(shape).background(GlassCompose.glass).border(1.dp, GlassCompose.stroke, shape)
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = GlassCompose.textPrimary, modifier = Modifier.padding(bottom = 8.dp))
        content()
    }
}
