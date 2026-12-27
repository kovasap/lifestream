package com.lifestream.app.widget

import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.lifestream.app.R
import com.lifestream.app.data.Idea
import com.lifestream.app.data.IdeaSize
import com.lifestream.app.data.LifestreamRepository

class AspirationalWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        return AspirationalWidgetFactory(applicationContext)
    }
}

private class AspirationalWidgetFactory(
    private val context: Context
) : RemoteViewsService.RemoteViewsFactory {

    private var ideas: List<Idea> = emptyList()

    override fun onCreate() {
        loadIdeas()
    }

    override fun onDataSetChanged() {
        loadIdeas()
    }

    private fun loadIdeas() {
        val repo = LifestreamRepository(context)
        ideas = Idea.sortIdeas(repo.loadCachedIdeas().filter { !it.completed && !it.iceboxed })
    }

    override fun onDestroy() {
        ideas = emptyList()
    }

    override fun getCount(): Int = ideas.size

    override fun getViewAt(position: Int): RemoteViews {
        val idea = ideas.getOrNull(position)
            ?: return RemoteViews(context.packageName, R.layout.widget_aspirational_item_medium)

        val layoutId = when (idea.size) {
            IdeaSize.SMALL -> R.layout.widget_aspirational_item_small
            IdeaSize.MEDIUM -> R.layout.widget_aspirational_item_medium
            IdeaSize.LARGE -> R.layout.widget_aspirational_item_large
            IdeaSize.XL -> R.layout.widget_aspirational_item_xl
        }

        val rv = RemoteViews(context.packageName, layoutId)
        rv.setTextViewText(R.id.idea_widget_size_badge, idea.size.shortLabel)
        rv.setTextViewText(R.id.idea_widget_text, idea.text.ifBlank { "(Empty idea)" })

        val fillIn = Intent().apply {
            putExtra(AspirationalWidgetProvider.EXTRA_IDEA_ID, idea.id)
        }
        rv.setOnClickFillInIntent(R.id.idea_widget_row, fillIn)
        return rv
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 4

    override fun getItemId(position: Int): Long =
        ideas.getOrNull(position)?.id?.hashCode()?.toLong() ?: position.toLong()

    override fun hasStableIds(): Boolean = true
}
