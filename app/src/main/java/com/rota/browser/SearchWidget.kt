package com.rota.browser

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** A search bar for the phone's home screen: type, speak, or open a private tab. It reads and shows nothing about you. */
class SearchWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) {
        val v = RemoteViews(c.packageName, R.layout.search_widget)
        fun tap(view: Int, code: Int, action: String) = v.setOnClickPendingIntent(view, PendingIntent.getActivity(c, code,
            Intent(c, BrowserActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        tap(R.id.search, 61, BrowserActivity.NEW_TAB)
        tap(R.id.speak, 62, BrowserActivity.SPEAK)
        tap(R.id.hidden, 63, BrowserActivity.OPEN_PRIVATE)
        m.updateAppWidget(ids, v)
    }

    companion object {
        fun possible(c: Context) = c.getSystemService(AppWidgetManager::class.java)?.isRequestPinAppWidgetSupported == true
        fun add(c: Context) = c.getSystemService(AppWidgetManager::class.java).requestPinAppWidget(ComponentName(c, SearchWidget::class.java), null, null)
    }
}
