package com.streamflixreborn.streamflix.kids

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeGenrePreviewTest {
    @Test fun standardShelvesKeepDistinctFirstScreensAcrossDifferentKindsOfRows() {
        val layout = HomeGenrePreview<Int, Int> { it }
        val newest = (1..12).toList()
        layout.reserve(newest)

        val science = (1..8).toList()
        val pbs = (5..12).toList()
        assertEquals(listOf(5, 6, 7, 8), layout.preview(science)?.take(4))
        assertEquals(listOf(9, 10, 11, 12), layout.preview(pbs)?.take(4))
        assertEquals(newest, layout.fixed(newest))
        val comedy = (9..16).toList()
        val preview = layout.preview(comedy, optional = true).orEmpty()
        assertEquals(listOf(13, 14, 15, 16), preview.take(4))
        assertEquals(comedy, preview.sorted())
    }

    @Test fun redundantOptionalRowsAreOmittedWithoutRemovingNarrowCollections() {
        val layout = HomeGenrePreview<Int, Int> { it }
        val earlier = (1..10).toList()
        assertEquals(earlier, layout.preview(earlier))
        assertNull(layout.preview(earlier, optional = true))
        assertNull(layout.preview((1..11).toList(), optional = true))
        assertEquals(listOf(2, 1), layout.preview(listOf(1, 2), optional = true))
        assertNull(layout.preview(emptyList(), optional = true))
    }

    @Test fun sparseProtectedRowsStayVisibleAndKeepTheirMembers() {
        val layout = HomeGenrePreview<Int, Int> { it }
        layout.preview(listOf(1, 2, 3, 4))
        assertEquals(listOf(5, 1, 2), layout.preview(listOf(1, 2, 5)))
        assertEquals(listOf(2, 1), layout.preview(listOf(1, 2)))
    }
}
