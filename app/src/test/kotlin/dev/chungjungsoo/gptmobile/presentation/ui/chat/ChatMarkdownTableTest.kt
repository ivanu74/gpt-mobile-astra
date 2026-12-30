package dev.chungjungsoo.gptmobile.presentation.ui.chat

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatMarkdownTableTest {
    @Test
    fun defaultScaleFitsTwoColumnsIn288Dp() {
        assertEquals(288.dp, chatTableCellWidth(1f) * 2)
    }

    @Test
    fun smallFontsDoNotNarrowTheMinimumColumn() {
        assertEquals(chatTableCellWidth(1f), chatTableCellWidth(0.85f))
    }

    @Test
    fun largeFontsExpandTextSpaceButNotPadding() {
        assertEquals(208.dp, chatTableCellWidth(1.5f))
        assertEquals(272.dp, chatTableCellWidth(2f))
        assertEquals(chatTableCellWidth(2f), chatTableCellWidth(3f))
    }
}
