package com.scrolllock.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.scrolllock.app.MainActivity
import com.scrolllock.app.R
import com.scrolllock.app.data.ScrollLockState
import com.scrolllock.app.data.ScrollLockStore
import com.scrolllock.app.ui.BreakDialogActivity
import com.scrolllock.app.widget.ScrollLockWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class FocusForegroundService : Service() {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var tickerJob: Job? = null

  override fun onCreate() {
    super.onCreate()
    createChannel()
    startForegroundWithNotification(buildNotification(ScrollLockState()))
    scope.launch {
      ScrollLockStore.stateFlow(applicationContext).collectLatest { state ->
        if (!state.focusEnabled) {
          stopTicker()
          ScrollLockWidgetProvider.requestUpdate(applicationContext)
          stopSelf()
          return@collectLatest
        }
        updateNotification(state)
        ScrollLockWidgetProvider.requestUpdate(applicationContext)
        if (state.isBreakActive()) {
          startTicker(state)
        } else {
          stopTicker()
        }
      }
    }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_END_BREAK -> {
        scope.launch {
          ScrollLockStore.endBreak(applicationContext)
        }
      }
      ACTION_PAUSE_FOCUS -> {
        scope.launch {
          ScrollLockStore.setFocusEnabled(applicationContext, false)
        }
      }
    }
    return START_STICKY
  }

  private fun startTicker(initialState: ScrollLockState) {
    tickerJob?.cancel()
    tickerJob = scope.launch {
      var current = initialState
      while (current.isBreakActive()) {
        updateNotification(current)
        delay(1000L)
        current = ScrollLockStore.getState(applicationContext)
      }
      ScrollLockStore.endBreak(applicationContext)
    }
  }

  private fun stopTicker() {
    tickerJob?.cancel()
    tickerJob = null
  }

  private fun startForegroundWithNotification(notification: Notification) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      startForeground(
        NOTIFICATION_ID,
        notification,
        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
      )
    } else {
      startForeground(NOTIFICATION_ID, notification)
    }
  }

  private fun updateNotification(state: ScrollLockState) {
    val nm = getSystemService(NotificationManager::class.java)
    nm.notify(NOTIFICATION_ID, buildNotification(state))
  }

  private fun buildNotification(state: ScrollLockState): Notification {
    val openAppIntent = PendingIntent.getActivity(
      this,
      0,
      Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      },
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val builder = NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setContentIntent(openAppIntent)

    val now = System.currentTimeMillis()
    if (state.isBreakActive(now)) {
      val remainingSec = ((state.breakEndEpochMs - now) / 1000L).coerceAtLeast(0L)
      val mins = remainingSec / 60L
      val secs = remainingSec % 60L
      val endBreakPi = PendingIntent.getService(
        this,
        1,
        Intent(this, FocusForegroundService::class.java).setAction(ACTION_END_BREAK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
      )
      builder
        .setContentTitle("ScrollLock • On Break")
        .setContentText("Blocking paused — %02d:%02d remaining".format(mins, secs))
        .addAction(0, "Resume Now", endBreakPi)
    } else {
      val activeSched = state.activeSchedule()
      val remainingMins = state.remainingBreakMinsForCurrent()
      val title = if (activeSched != null) {
        "ScrollLock Active (${activeSched.formattedWindow()})"
      } else {
        "ScrollLock Armed (Outside schedule)"
      }
      val text = "Break budget: ${remainingMins}m left • Anti-scroll guarding enabled"

      val breakIntent = PendingIntent.getActivity(
        this,
        2,
        Intent(this, BreakDialogActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
      )
      val pauseIntent = PendingIntent.getService(
        this,
        3,
        Intent(this, FocusForegroundService::class.java).setAction(ACTION_PAUSE_FOCUS),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
      )

      builder
        .setContentTitle(title)
        .setContentText(text)
        .addAction(0, "Take a break", breakIntent)
        .addAction(0, "Pause", pauseIntent)
    }

    return builder.build()
  }

  private fun createChannel() {
    val nm = getSystemService(NotificationManager::class.java)
    val channel = NotificationChannel(
      CHANNEL_ID,
      "ScrollLock Focus Status",
      NotificationManager.IMPORTANCE_LOW
    ).apply {
      description = "Shows active focus status, break countdown, and quick break controls."
    }
    nm.createNotificationChannel(channel)
  }

  override fun onDestroy() {
    scope.cancel()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  companion object {
    const val CHANNEL_ID = "scrolllock_focus"
    const val NOTIFICATION_ID = 1001
    const val ACTION_END_BREAK = "com.scrolllock.app.ACTION_END_BREAK"
    const val ACTION_PAUSE_FOCUS = "com.scrolllock.app.ACTION_PAUSE_FOCUS"

    fun sync(context: Context, focusEnabled: Boolean) {
      val appCtx = context.applicationContext
      val intent = Intent(appCtx, FocusForegroundService::class.java)
      if (focusEnabled) {
        ContextCompat.startForegroundService(appCtx, intent)
      } else {
        appCtx.stopService(intent)
      }
    }
  }
}
