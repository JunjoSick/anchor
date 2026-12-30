package dev.junjo.anchor.ui

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import dev.junjo.anchor.Links

/**
 * Renders [text] with any embedded URLs underlined and directly tappable to open in the browser/app,
 * while non-link text stays plain and lets parent row click handlers run untouched.
 */
@Composable
internal fun LinkableText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = LocalTextStyle.current,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    enabled: Boolean = true,
    onOpenUrl: ((String) -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val matches = remember(text, enabled) { if (enabled) Links.findAll(text) else emptyList() }
    if (matches.isEmpty()) {
        Text(
            text = text,
            modifier = modifier,
            color = color,
            style = style,
            maxLines = maxLines,
            overflow = overflow,
        )
        return
    }
    val linkColor = MaterialTheme.colorScheme.primary
    val annotated = remember(text, matches, linkColor, onOpenUrl) {
        buildAnnotatedString {
            append(text)
            val styles = TextLinkStyles(
                style = SpanStyle(
                    color = linkColor,
                    textDecoration = TextDecoration.Underline,
                ),
            )
            matches.forEach { m ->
                addLink(
                    LinkAnnotation.Clickable(
                        tag = m.url,
                        styles = styles,
                        linkInteractionListener = {
                            if (onOpenUrl != null) onOpenUrl(m.url) else Links.open(ctx, m.url)
                        },
                    ),
                    start = m.start,
                    end = m.end,
                )
            }
        }
    }
    Text(
        text = annotated,
        modifier = modifier,
        color = color,
        style = style,
        maxLines = maxLines,
        overflow = overflow,
    )
}
