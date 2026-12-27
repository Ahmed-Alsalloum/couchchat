package com.diriktv.sidekick.ui

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.diriktv.sidekick.R
import com.diriktv.sidekick.data.KickApi
import com.diriktv.sidekick.data.LiveStream
import com.diriktv.sidekick.data.Page
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/** One category's live streams, most watched first: a row in the viewer's language, then one for the whole world. */
class CategoryActivity : FragmentActivity() {
    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_NAME = "name"
        private const val CARD_DP = 250
    }

    private lateinit var status: TextView
    private lateinit var progress: View
    private lateinit var column: LinearLayout
    private val errorRetry by lazy { ErrorRetry(status) }
    private var categoryId = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppFonts.install(this)
        setContentView(R.layout.page_grid)
        categoryId = intent.getIntExtra(EXTRA_ID, 0)
        status = findViewById(R.id.status)
        progress = findViewById<View>(R.id.progress).replaceWithSkeleton(4)
        val list = findViewById<View>(R.id.list)
        list.visibility = View.GONE
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            setPadding(0, dp(24), 0, dp(32))
        }
        val scroll = ScrollView(this).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            clipChildren = false
            addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        (list.parent as FrameLayout).addView(scroll, 0,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        load()
    }

    private fun load() {
        progress.setVisible(!errorRetry.showing)
        val lang = Languages.mine(this)
        lifecycleScope.launch {
            val mine = lang?.let { async { runCatching { KickApi.livestreams(categoryId = categoryId, language = it) } } }
            val world = async { runCatching { KickApi.livestreams(categoryId = categoryId) } }
            val mineResult = mine?.await()
            val worldResult = world.await()
            progress.setVisible(false)
            val here = mineResult?.getOrNull()
            val all = worldResult.getOrNull()
            if (here?.items.isNullOrEmpty() && all == null) {
                errorRetry.show(getString(R.string.category_error), worldResult.exceptionOrNull()) { load() }
                errorRetry.focusable?.requestFocus()
                return@launch
            }
            errorRetry.hide()
            column.removeAllViews()
            column.addView(TextView(this@CategoryActivity).apply {
                text = intent.getStringExtra(EXTRA_NAME).orEmpty()
                textSize = 26f
                setTextColor(getColor(R.color.text_primary))
                font(AppFonts.Weight.BLACK)
                setPadding(dp(28), 0, dp(28), dp(14))
            })
            if (lang != null && here != null && here.items.isNotEmpty()) {
                addRow(getString(R.string.home_top_live_in, Languages.label(this@CategoryActivity, lang)), here, lang)
            }
            if (all != null && all.items.isNotEmpty()) addRow(getString(R.string.category_worldwide), all, null)
            status.text = if (column.childCount == 1) getString(R.string.category_empty) else ""
            column.post { column.getChildAt(1)?.findViewById<View>(R.id.rowList)?.requestFocus() }
        }
    }

    /** A row of streams that starts with [first] and loads more as it's scrolled. */
    private fun addRow(title: String, first: Page<LiveStream>, language: String?) {
        var cursor = first.next
        var busy = false
        lateinit var adapter: GridAdapter
        adapter = GridAdapter(
            cardWidthPx = dp(CARD_DP),
            onClick = { Nav.onCardClick(this, it) },
            onLongClick = { Nav.onCardLongClick(this, it) },
            onNearEnd = {
                val from = cursor
                if (!busy && from != null) {
                    busy = true
                    lifecycleScope.launch {
                        // A page that fails is asked for again the next time the end comes near.
                        runCatching { KickApi.livestreams(cursor = from, categoryId = categoryId, language = language) }.getOrNull()?.let { page ->
                            val seen = adapter.items.map { it.key }.toSet()
                            adapter.append(page.items.map { GridItem.Stream(it) }.filter { it.key !in seen })
                            cursor = page.next
                        }
                        busy = false
                    }
                }
            },
        )
        val row = column.inflate(R.layout.item_row)
        row.findViewById<TextView>(R.id.rowTitle).text = title
        row.findViewById<RecyclerView>(R.id.rowList).apply {
            layoutParams.height = streamRowHeight(dp(CARD_DP))
            layoutManager = LinearLayoutManager(this@CategoryActivity, LinearLayoutManager.HORIZONTAL, false)
            itemAnimator = null
            this.adapter = adapter
        }
        column.addView(row)
        adapter.append(first.items.map { GridItem.Stream(it) })
    }
}
