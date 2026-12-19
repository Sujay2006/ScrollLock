package com.scrolllock.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.scrolllock.app.MainActivity
import com.scrolllock.app.R
import com.scrolllock.app.data.ScrollLockStore
import com.scrolllock.app.service.FocusForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ScrollLockWidgetProvider : AppWidgetProvider() {

  override fun onUpdate(
    context: Context,
    appWidgetManager: AppWidgetManager,
    appWidgetIds: IntArray
  ) {
    val pendingResult = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        val state = ScrollLockStore.getState(context)
        val remaining = state.remainingBreakMinsForCurrent()
        val isBreak = state.isBreakActive()
        val statusText = when {
          !state.focusEnabled -> "Paused"
          isBreak -> "On Break"
          else -> "Active"
        }
        val breakText = if (isBreak) {
          val mins = ((state.breakEndEpochMs - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1L)
          "Break: ${mins}m left"
        } else {
          "Break: ${remaining}m left"
        }
        val buttonLabel = if (state.focusEnabled) "Pause" else "Activate"

        val togglePi = PendingIntent.getBroadcast(
          context,
          10,
          Intent(context, ScrollLockWidgetProvider::class.java).setAction(ACTION_TOGGLE_FOCUS),
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openPi = PendingIntent.getActivity(
          context,
          11,
          Intent(context, MainActivity::class.java),
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        for (id in appWidgetIds) {
          val views = RemoteViews(context.packageName, R.layout.widget_scroll_lock).apply {
            setTextViewText(R.id.widget_status, statusText)
            setTextViewText(R.id.widget_break_remaining, breakText)
            setTextViewText(R.id.widget_toggle_btn, buttonLabel)
            setOnClickPendingIntent(R.id.widget_toggle_btn, togglePi)
            setOnClickPendingIntent(R.id.widget_root, openPi)
          }
          appWidgetManager.updateAppWidget(id, views)
        }
      } finally {
        pendingResult.finish()
      }
    }
  }

  override fun onReceive(context: Context, intent: Intent) {
    super.onReceive(context, intent)
    if (intent.action == ACTION_TOGGLE_FOCUS) {
      val pendingResult = goAsync()
      CoroutineScope(Dispatchers.IO).launch {
        try {
          val next = ScrollLockStore.toggleFocus(context)
          FocusForegroundService.sync(context, next.focusEnabled)
          requestUpdate(context)
        } finally {
          pendingResult.finish()
        }
      }
    }
  }

  companion object {
    const val ACTION_TOGGLE_FOCUS = "com.scrolllock.app.ACTION_WIDGET_TOGGLE_FOCUS"

    fun requestUpdate(context: Context) {
      val appCtx = context.applicationContext
      val mgr = AppWidgetManager.getInstance(appCtx)
      val ids = mgr.getAppWidgetIds(ComponentName(appCtx, ScrollLockWidgetProvider::class.java))
      if (ids.isNotEmpty()) {
        val intent = Intent(appCtx, ScrollLockWidgetProvider::class.java).apply {
          action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
          putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
        }
        appCtx.sendBroadcast(intent)
      }
    }
  }
}
