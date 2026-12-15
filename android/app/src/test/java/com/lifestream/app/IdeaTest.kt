package com.lifestream.app

import com.lifestream.app.data.Idea
import com.lifestream.app.data.IdeaSize
import org.junit.Assert.assertEquals
import org.junit.Test

class IdeaTest {

    @Test
    fun ideaSizeNormalizesAllVariants() {
        assertEquals(IdeaSize.SMALL, IdeaSize.fromString("small"))
        assertEquals(IdeaSize.SMALL, IdeaSize.fromString("S"))
        assertEquals(IdeaSize.MEDIUM, IdeaSize.fromString("Medium"))
        assertEquals(IdeaSize.LARGE, IdeaSize.fromString("large"))
        assertEquals(IdeaSize.XL, IdeaSize.fromString("XL"))
        assertEquals(IdeaSize.XL, IdeaSize.fromString("xl"))
        assertEquals(IdeaSize.MEDIUM, IdeaSize.fromString("unknown"))
    }

    @Test
    fun sheetRowAndJsonSerializationRoundtrips() {
        val ideas = listOf(
            Idea(
                id = "i-xl",
                text = "Build a kayak",
                size = IdeaSize.XL,
                tags = listOf("craft", "outdoors"),
                order = 0.0,
                createdAt = "2026-12-10T08:00:00Z",
                updatedAt = "2026-12-10T08:00:00Z"
            ),
            Idea(
                id = "i-sm",
                text = "Organize film scans",
                size = IdeaSize.SMALL,
                tags = listOf("creative"),
                order = 1.0,
                createdAt = "2026-12-10T09:00:00Z",
                updatedAt = "2026-12-10T09:00:00Z"
            )
        )

        val rows = Idea.ideasToRows(ideas)
        assertEquals(Idea.SHEET_HEADERS, rows.first())
        assertEquals("XL", rows[1][1])
        assertEquals(ideas, Idea.rowsToIdeas(rows))

        val json = Idea.listToJson(ideas)
        assertEquals(ideas, Idea.listFromJson(json))
    }
}
