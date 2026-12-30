package dev.chungjungsoo.gptmobile.presentation.ui.chat

import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.compose.LocalMarkdownDimens
import com.mikepenz.markdown.compose.elements.LocalTableRowIndex
import com.mikepenz.markdown.compose.elements.MarkdownTable
import com.mikepenz.markdown.compose.elements.MarkdownTableHeader
import com.mikepenz.markdown.compose.elements.MarkdownTableRow
import com.mikepenz.markdown.model.markdownDimens
import org.intellij.markdown.ast.ASTNode

private val cellPadding = 8.dp

// Keep the original 128 dp text area at default scale. Wider tables scroll as a unit.
internal fun chatTableCellWidth(fontScale: Float): Dp = 128.dp * fontScale.coerceIn(1f, 2f) + cellPadding * 2

@Composable
internal fun ChatMarkdownTable(content: String, node: ASTNode, style: TextStyle) {
    val dimensions = markdownDimens(
        tableCellWidth = chatTableCellWidth(LocalDensity.current.fontScale),
        tableCellPadding = cellPadding
    )
    CompositionLocalProvider(LocalMarkdownDimens provides dimensions) {
        MarkdownTable(
            content = content,
            node = node,
            style = style,
            headerBlock = { source, header, width, textStyle ->
                MarkdownTableHeader(
                    content = source,
                    header = header,
                    tableWidth = width,
                    style = textStyle,
                    verticalAlignment = Alignment.Top,
                    maxLines = Int.MAX_VALUE,
                    overflow = TextOverflow.Clip
                )
            },
            rowBlock = { source, row, width, textStyle ->
                // The renderer already separates the header from the first body row.
                if (LocalTableRowIndex.current > 1) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
                MarkdownTableRow(
                    content = source,
                    header = row,
                    tableWidth = width,
                    style = textStyle,
                    verticalAlignment = Alignment.Top,
                    maxLines = Int.MAX_VALUE,
                    overflow = TextOverflow.Clip
                )
            }
        )
    }
}
