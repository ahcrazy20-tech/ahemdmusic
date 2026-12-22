package com.ahmedsoliman.asmusic.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.ahmedsoliman.asmusic.core.Tr
import com.ahmedsoliman.asmusic.core.tr

/*
 * Every screen in this package draws words through these instead of the Material
 * versions (they win because they share the package; do NOT import material3.Text or
 * material3.Icon here). `Text` turns our own English into the interface language;
 * `RawText` is for names that belong to the music (song, singer, album, playlist typed
 * by the user), so a song called "Home" keeps its name.
 */

/** Changes when the language does, which redraws everything under it. */
val LocalArabic = staticCompositionLocalOf { false }

private fun hasArabic(s: String) = s.any { it in '\u0600'..'\u06FF' }

@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = LocalTextStyle.current
) {
    val ar = LocalArabic.current
    RawText(
        remember(text, ar) { tr(text) }, modifier, color, fontSize, fontStyle, fontWeight, fontFamily, letterSpacing,
        textDecoration, textAlign, lineHeight, overflow, softWrap, maxLines, minLines, onTextLayout, style
    )
}

/** Text that is never translated: song titles, singers, albums, lyrics. */
@Composable
fun RawText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = LocalTextStyle.current
) {
    // Arabic letters join: any extra spacing pulls a word apart
    val spacing = if (remember(text) { hasArabic(text) }) 0.sp else letterSpacing
    androidx.compose.material3.Text(
        text, modifier, color, fontSize, fontStyle, fontWeight, fontFamily, spacing, textDecoration, textAlign,
        lineHeight, overflow, softWrap, maxLines, minLines, onTextLayout, style
    )
}

/** Styled text (highlighted words) comes ready-made. */
@Composable
fun Text(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Clip,
    maxLines: Int = Int.MAX_VALUE,
    style: TextStyle = LocalTextStyle.current
) = androidx.compose.material3.Text(
    text, modifier, color = color, fontWeight = fontWeight, textAlign = textAlign, overflow = overflow, maxLines = maxLines, style = style
)

/** Arrows that mean "back" / "forward" point the other way in Arabic. */
private fun flips(v: ImageVector) = v === AsIcons.Back || v === AsIcons.Chevron || v === AsIcons.Arrow

@Composable
fun Icon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current
) {
    val ar = LocalArabic.current
    androidx.compose.material3.Icon(
        imageVector,
        contentDescription?.let { d -> remember(d, ar) { tr(d) } },
        if (ar && flips(imageVector)) modifier.graphicsLayer { scaleX = -1f } else modifier,
        tint
    )
}

@Composable
fun Icon(
    painter: Painter,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current
) = androidx.compose.material3.Icon(painter, contentDescription?.let { tr(it) }, modifier, tint)

/** The interface language for everything inside: words, and right-to-left layout. */
@Composable
fun LanguageScope(lang: String, content: @Composable () -> Unit) {
    val arabic = lang != "en"
    // set before anything below is composed, so the first frame is already right
    if (Tr.arabic != arabic) Tr.arabic = arabic
    androidx.compose.runtime.CompositionLocalProvider(
        LocalArabic provides arabic,
        androidx.compose.ui.platform.LocalLayoutDirection provides
            if (arabic) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr,
        content = content
    )
}

/** Players everywhere run left to right, Arabic apps included (previous, play, next, time). */
@Composable
fun Ltr(content: @Composable () -> Unit) = androidx.compose.runtime.CompositionLocalProvider(
    androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr, content = content
)
