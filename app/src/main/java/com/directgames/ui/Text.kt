package com.directgames.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import com.directgames.core.Words

/** Every text of the app goes through here and is shown in the user's language. */
@Composable
fun Text(
    text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontSize: TextUnit = TextUnit.Unspecified, fontWeight: FontWeight? = null, letterSpacing: TextUnit = TextUnit.Unspecified, textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified, overflow: TextOverflow = TextOverflow.Clip, softWrap: Boolean = true, maxLines: Int = Int.MAX_VALUE, minLines: Int = 1, style: TextStyle = androidx.compose.material3.LocalTextStyle.current,
) = Name(Words.of(text), modifier, color, fontSize, fontWeight, letterSpacing, textAlign, lineHeight, overflow, softWrap, maxLines, minLines, style)

/** What is never translated: the name of a game, what somebody has written. */
@Composable
fun Name(
    text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontSize: TextUnit = TextUnit.Unspecified, fontWeight: FontWeight? = null, letterSpacing: TextUnit = TextUnit.Unspecified, textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified, overflow: TextOverflow = TextOverflow.Clip, softWrap: Boolean = true, maxLines: Int = Int.MAX_VALUE, minLines: Int = 1, style: TextStyle = androidx.compose.material3.LocalTextStyle.current,
) = androidx.compose.material3.Text(text, modifier, color, fontSize = fontSize, fontWeight = fontWeight, letterSpacing = letterSpacing, textAlign = textAlign, lineHeight = lineHeight, overflow = overflow, softWrap = softWrap, maxLines = maxLines, minLines = minLines, style = style)

/** Android's short messages, in the user's language too. */
internal object Toast {
    const val LENGTH_LONG = android.widget.Toast.LENGTH_LONG
    const val LENGTH_SHORT = android.widget.Toast.LENGTH_SHORT
    fun makeText(c: android.content.Context, text: CharSequence, long: Int): android.widget.Toast = android.widget.Toast.makeText(c, Words.of(text.toString()), long)
}
