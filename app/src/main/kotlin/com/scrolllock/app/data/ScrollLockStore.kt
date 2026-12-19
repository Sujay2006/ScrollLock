package com.scrolllock.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "scrolllock_prefs")

object ScrollLockStore {
  private val STATE_KEY = stringPreferencesKey("scrolllock_state_json")
  private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
  }

  fun stateFlow(context: Context): Flow<ScrollLockState> =
    context.applicationContext.dataStore.data.map { prefs ->
      val raw = prefs[STATE_KEY]
      if (raw.isNullOrBlank()) {
        ScrollLockState()
      } else {
        runCatching { json.decodeFromString<ScrollLockState>(raw) }
          .getOrElse { ScrollLockState() }
      }
    }

  suspend fun getState(context: Context): ScrollLockState = stateFlow(context).first()

  private suspend fun update(context: Context, transform: (ScrollLockState) -> ScrollLockState) {
    context.applicationContext.dataStore.edit { prefs ->
      val current = prefs[STATE_KEY]?.let {
        runCatching { json.decodeFromString<ScrollLockState>(it) }.getOrNull()
      } ?: ScrollLockState()
      val updated = transform(current)
      prefs[STATE_KEY] = json.encodeToString(updated)
    }
  }

  suspend fun setFocusEnabled(context: Context, enabled: Boolean) {
    update(context) { state ->
      if (!enabled) state.copy(focusEnabled = false, breakEndEpochMs = 0L, activeBreakScheduleId = null)
      else state.copy(focusEnabled = true)
    }
  }

  suspend fun toggleFocus(context: Context): ScrollLockState {
    var result = ScrollLockState()
    update(context) { state ->
      val next = !state.focusEnabled
      result = if (!next) state.copy(focusEnabled = false, breakEndEpochMs = 0L, activeBreakScheduleId = null)
      else state.copy(focusEnabled = true)
      result
    }
    return result
  }

  suspend fun upsertSchedule(context: Context, schedule: ScheduleWindow) {
    update(context) { state ->
      val exists = state.schedules.any { it.id == schedule.id }
      val next = if (exists) {
        state.schedules.map { if (it.id == schedule.id) schedule else it }
      } else {
        state.schedules + schedule
      }
      state.copy(schedules = next)
    }
  }

  suspend fun deleteSchedule(context: Context, id: String) {
    update(context) { state ->
      state.copy(schedules = state.schedules.filterNot { it.id == id })
    }
  }

  suspend fun toggleScheduleEnabled(context: Context, id: String) {
    update(context) { state ->
      state.copy(
        schedules = state.schedules.map {
          if (it.id == id) it.copy(enabled = !it.enabled) else it
        }
      )
    }
  }

  suspend fun toggleGuardedPackage(context: Context, packageName: String) {
    update(context) { state ->
      val next = if (packageName in state.guardedPackages) {
        state.guardedPackages - packageName
      } else {
        state.guardedPackages + packageName
      }
      state.copy(guardedPackages = next)
    }
  }

  suspend fun startBreak(context: Context, minutes: Int): Boolean {
    val today = LocalDate.now().toString()
    var started = false
    update(context) { state ->
      val target = state.activeSchedule() ?: state.schedules.firstOrNull { it.enabled }
      if (target == null) return@update state
      val used = target.effectiveUsedBreakMins(today)
      if (used + minutes > target.maxBreakMins) return@update state

      started = true
      val updatedSchedules = state.schedules.map {
        if (it.id == target.id) {
          it.copy(usedBreakMins = used + minutes, lastResetDate = today)
        } else it
      }
      state.copy(
        schedules = updatedSchedules,
        breakEndEpochMs = System.currentTimeMillis() + minutes * 60_000L,
        activeBreakScheduleId = target.id
      )
    }
    return started
  }

  suspend fun endBreak(context: Context) {
    update(context) { state ->
      state.copy(breakEndEpochMs = 0L, activeBreakScheduleId = null)
    }
  }
}
