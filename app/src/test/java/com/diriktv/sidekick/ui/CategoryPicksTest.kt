package com.diriktv.sidekick.ui

import com.diriktv.sidekick.data.Category
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryPicksTest {
    private val popular = listOf("Just Chatting", "IRL", "Fortnite", "Chess").mapIndexed { i, n -> Category(i, n, n, 100 - i, null) }
    private fun names(watched: List<String>, followed: List<String>, limit: Int = 20) =
        CategoryPicks.suggest(popular, watched, followed, limit).map { it.name }

    @Test fun `someone new sees the most watched first`() =
        assertEquals(listOf("Just Chatting", "IRL", "Fortnite", "Chess"), names(emptyList(), emptyList()))

    @Test fun `watched categories lead, then those of followed channels`() =
        assertEquals(listOf("Chess", "Fortnite", "Just Chatting", "IRL"), names(listOf("chess", "Chess"), listOf("Fortnite")))

    @Test fun `the list is cut to its limit`() = assertEquals(listOf("IRL"), names(listOf("IRL"), emptyList(), limit = 1))
}
