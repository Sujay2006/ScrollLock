package com.scrolllock.app.data

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

object TargetApps {
  val DEFAULT_PACKAGES = setOf(
    "com.instagram.android",
    "com.google.android.youtube",
    "com.snapchat.android",
    "com.facebook.katana",
    "com.zhiliaoapp.musically",
    "com.ss.android.ugc.trill"
  )

  val KNOWN_LABELS = mapOf(
    "com.instagram.android" to "Instagram",
    "com.google.android.youtube" to "YouTube",
    "com.snapchat.android" to "Snapchat",
    "com.facebook.katana" to "Facebook",
    "com.zhiliaoapp.musically" to "TikTok",
    "com.ss.android.ugc.trill" to "TikTok"
  )
}

@Serializable
data class ScheduleWindow(
  val id: String = UUID.randomUUID().toString(),
  val label: String = "Evening Focus",
  val startHour: Int = 20,
  val startMinute: Int = 0,
  val endHour: Int = 0,
  val endMinute: Int = 0,
  val maxBreakMins: Int = 30,
  val usedBreakMins: Int = 0,
  val lastResetDate: String = LocalDate.now().toString(),
  val enabled: Boolean = true
) {
  fun startTotalMinutes(): Int = startHour * 60 + startMinute
  fun endTotalMinutes(): Int = endHour * 60 + endMinute

  fun isActiveAt(time: LocalTime = LocalTime.now()): Boolean {
    if (!enabled) return false
    val now = time.hour * 60 + time.minute
    val start = startTotalMinutes()
    val end = endTotalMinutes()
    return when {
      start == end -> true // 24h window
      start < end -> now in start until end
      else -> now >= start || now < end // Overnight wrap e.g. 20:00..00:00
    }
  }

  fun effectiveUsedBreakMins(today: String = LocalDate.now().toString()): Int =
    if (lastResetDate == today) usedBreakMins else 0

  fun remainingBreakMins(today: String = LocalDate.now().toString()): Int =
    (maxBreakMins - effectiveUsedBreakMins(today)).coerceAtLeast(0)

  fun formattedWindow(): String =
    "%02d:%02d – %02d:%02d".format(startHour, startMinute, endHour, endMinute)
}

@Serializable
data class ScrollLockState(
  val focusEnabled: Boolean = true,
  val schedules: List<ScheduleWindow> = listOf(ScheduleWindow()),
  val guardedPackages: Set<String> = TargetApps.DEFAULT_PACKAGES,
  val breakEndEpochMs: Long = 0L,
  val activeBreakScheduleId: String? = null
) {
  fun isBreakActive(nowMs: Long = System.currentTimeMillis()): Boolean =
    breakEndEpochMs > nowMs

  fun activeSchedule(time: LocalTime = LocalTime.now()): ScheduleWindow? =
    schedules.firstOrNull { it.isActiveAt(time) }

  fun isBlockingActive(
    nowMs: Long = System.currentTimeMillis(),
    time: LocalTime = LocalTime.now()
  ): Boolean = focusEnabled && activeSchedule(time) != null && !isBreakActive(nowMs)

  fun remainingBreakMinsForCurrent(today: String = LocalDate.now().toString()): Int {
    val sched = activeSchedule() ?: schedules.firstOrNull { it.enabled } ?: return 0
    return sched.remainingBreakMins(today)
  }
}
