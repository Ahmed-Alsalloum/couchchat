package com.diriktv.sidekick.ui

import com.diriktv.sidekick.data.Category

/** Which categories Home suggests. */
object CategoryPicks {
    /**
     * [popular] (most watched first) with the viewer's own ahead: the categories of what they
     * [watched] count most, then those the channels they follow are [followed] live in right now.
     */
    fun suggest(popular: List<Category>, watched: List<String>, followed: List<String>, limit: Int = 20): List<Category> {
        val score = HashMap<String, Int>()
        watched.forEach { score.merge(it.lowercase(), 2) }
        followed.forEach { score.merge(it.lowercase(), 1) }
        return popular.sortedByDescending { score[it.name.lowercase()] ?: 0 }.take(limit)
    }

    private fun HashMap<String, Int>.merge(key: String, by: Int) { this[key] = (this[key] ?: 0) + by }
}
