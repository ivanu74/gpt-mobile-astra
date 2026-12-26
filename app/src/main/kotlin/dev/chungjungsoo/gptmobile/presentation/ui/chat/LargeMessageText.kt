package dev.chungjungsoo.gptmobile.presentation.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chungjungsoo.gptmobile.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val INLINE_MARKDOWN_CHARS = 16_000
private const val INLINE_MARKDOWN_LINES = 200

@Composable
internal fun LargeMessageText(
    text: String,
    isStreaming: Boolean,
    modifier: Modifier = Modifier,
    contentIdentity: Any = text
) {
    val inline = remember(text) {
        text.length <= INLINE_MARKDOWN_CHARS && text.count { it == '\n' } < INLINE_MARKDOWN_LINES
    }
    var expanded by rememberSaveable(contentIdentity) { mutableStateOf(false) }
    Column(modifier = modifier) {
        if (inline) {
            val slices = remember(text) { markdownSlices(text) }
            slices.forEachIndexed { index, slice ->
                key(index) {
                    ChatMarkdown(content = slice, contentIdentity = contentIdentity to index)
                }
            }
        } else if (!expanded) {
            val preview = remember(text) { markdownSlices(text.take(MESSAGE_PREVIEW_CHARS)) }
            preview.forEachIndexed { index, slice ->
                ChatMarkdown(content = slice, contentIdentity = contentIdentity to index)
            }
            TextButton(onClick = { expanded = true }) {
                Text(stringResource(R.string.show_more))
            }
        } else {
            val slices by produceState(emptyList<String>(), text, isStreaming) {
                value = withContext(Dispatchers.Default) { markdownSlices(text) }
            }
            LazyColumn(Modifier.fillMaxWidth().height(480.dp)) {
                items(count = slices.size, key = { it }) { index ->
                    ChatMarkdown(content = slices[index], contentIdentity = contentIdentity to index)
                }
            }
            TextButton(onClick = { expanded = false }) {
                Text(stringResource(R.string.show_less))
            }
        }
    }
}

/**
 * Select-text sheet. A single Text inside verticalScroll is unbounded and crashes past the constraint limit.
 */
@Composable
internal fun SelectableMessageText(
    text: String,
    modifier: Modifier = Modifier
) {
    if (fitsDirectTextField(text)) {
        SelectionContainer(
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = 200.dp, max = 480.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(text)
        }
    } else {
        ChunkedPlainText(
            text = text,
            modifier = modifier
                .fillMaxWidth()
                .height(480.dp),
            selectable = true
        )
    }
}

@Composable
private fun ChunkedPlainText(
    text: String,
    modifier: Modifier,
    selectable: Boolean = false
) {
    val ends by produceState(initialValue = IntArray(0), text) {
        value = withContext(Dispatchers.Default) { chunkEndOffsets(text) }
    }
    if (ends.isEmpty()) {
        Text(
            text = text.take(MESSAGE_PREVIEW_CHARS),
            maxLines = 8,
            overflow = TextOverflow.Ellipsis
        )
        return
    }
    LazyColumn(modifier = modifier) {
        items(count = ends.size, key = { it }) { index ->
            val start = if (index == 0) 0 else ends[index - 1]
            val chunk = text.substring(start, ends[index])
            if (selectable) {
                SelectionContainer {
                    Text(chunk)
                }
            } else {
                Text(chunk)
            }
        }
    }
}
