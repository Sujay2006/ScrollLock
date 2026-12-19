package com.scrolllock.app.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.scrolllock.app.data.ScheduleWindow
import com.scrolllock.app.data.ScrollLockState
import com.scrolllock.app.data.ScrollLockStore
import com.scrolllock.app.data.TargetApps
import com.scrolllock.app.service.FocusForegroundService
import com.scrolllock.app.service.ReelGuardService
import com.scrolllock.app.widget.ScrollLockWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InstalledAppItem(
  val packageName: String,
  val label: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScrollLockScreen() {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val scope = rememberCoroutineScope()

  val state by ScrollLockStore.stateFlow(context).collectAsState(initial = ScrollLockState())

  var accessibilityEnabled by remember { mutableStateOf(isAccessibilityEnabled(context)) }
  var notificationsEnabled by remember { mutableStateOf(isNotificationsEnabled(context)) }
  var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }

  var installedApps by remember { mutableStateOf<List<InstalledAppItem>>(emptyList()) }
  var appSearchQuery by remember { mutableStateOf("") }
  var editingSchedule by remember { mutableStateOf<ScheduleWindow?>(null) }
  var showScheduleDialog by remember { mutableStateOf(false) }

  val notificationLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestPermission()
  ) { granted ->
    notificationsEnabled = granted || isNotificationsEnabled(context)
  }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        accessibilityEnabled = isAccessibilityEnabled(context)
        notificationsEnabled = isNotificationsEnabled(context)
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  LaunchedEffect(state.focusEnabled) {
    FocusForegroundService.sync(context, state.focusEnabled)
    ScrollLockWidgetProvider.requestUpdate(context)
  }

  LaunchedEffect(state.breakEndEpochMs) {
    while (state.isBreakActive(System.currentTimeMillis())) {
      nowMs = System.currentTimeMillis()
      delay(1000L)
    }
    nowMs = System.currentTimeMillis()
  }

  LaunchedEffect(Unit) {
    installedApps = withContext(Dispatchers.IO) { loadInstalledApps(context) }
  }

  val filteredApps = remember(installedApps, appSearchQuery, state.guardedPackages) {
    installedApps
      .filter {
        appSearchQuery.isBlank() ||
          it.label.contains(appSearchQuery, ignoreCase = true) ||
          it.packageName.contains(appSearchQuery, ignoreCase = true)
      }
      .sortedWith(
        compareByDescending<InstalledAppItem> { it.packageName in state.guardedPackages }
          .thenBy { it.label.lowercase() }
      )
  }

  Scaffold(
    containerColor = Color(0xFF090D16),
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text("ScrollLock", fontWeight = FontWeight.Bold, color = Color.White)
            Text(
              "Watch the reel sent. Never scroll the next.",
              style = MaterialTheme.typography.labelSmall,
              color = Color(0xFF9CA3AF)
            )
          }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF090D16))
      )
    }
  ) { innerPadding ->
    LazyColumn(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
      if (!accessibilityEnabled || !notificationsEnabled) {
        item {
          OnboardingCard(
            accessibilityEnabled = accessibilityEnabled,
            notificationsEnabled = notificationsEnabled,
            onEnableAccessibility = {
              context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            onEnableNotifications = {
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
              }
            }
          )
        }
      }

      item {
        FocusControlCard(
          state = state,
          nowMs = nowMs,
          onToggleFocus = {
            scope.launch {
              val next = ScrollLockStore.toggleFocus(context)
              FocusForegroundService.sync(context, next.focusEnabled)
              ScrollLockWidgetProvider.requestUpdate(context)
            }
          },
          onTakeBreak = {
            context.startActivity(Intent(context, BreakDialogActivity::class.java))
          },
          onEndBreak = {
            scope.launch { ScrollLockStore.endBreak(context) }
          }
        )
      }

      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            "Schedules & Break Budget",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = Color.White
          )
          TextButton(onClick = {
            editingSchedule = ScheduleWindow(label = "Focus Window")
            showScheduleDialog = true
          }) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(Modifier.width(4.dp))
            Text("Add")
          }
        }
      }

      items(state.schedules, key = { it.id }) { schedule ->
        ScheduleCard(
          schedule = schedule,
          onToggleEnabled = {
            scope.launch { ScrollLockStore.toggleScheduleEnabled(context, schedule.id) }
          },
          onEdit = {
            editingSchedule = schedule
            showScheduleDialog = true
          },
          onDelete = {
            scope.launch { ScrollLockStore.deleteSchedule(context, schedule.id) }
          }
        )
      }

      item {
        Spacer(Modifier.height(4.dp))
        Text(
          "Guarded Apps (${state.guardedPackages.size} selected)",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          color = Color.White
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
          value = appSearchQuery,
          onValueChange = { appSearchQuery = it },
          placeholder = { Text("Search installed apps...") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(12.dp)
        )
      }

      items(filteredApps, key = { it.packageName }) { app ->
        val checked = app.packageName in state.guardedPackages
        Card(
          colors = CardDefaults.cardColors(containerColor = Color(0xFF111827)),
          shape = RoundedCornerShape(12.dp)
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(app.label, color = Color.White, fontWeight = FontWeight.Medium)
              Text(
                app.packageName,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF6B7280)
              )
            }
            Checkbox(
              checked = checked,
              onCheckedChange = {
                scope.launch {
                  ScrollLockStore.toggleGuardedPackage(context, app.packageName)
                }
              }
            )
          }
        }
      }
    }
  }

  if (showScheduleDialog && editingSchedule != null) {
    ScheduleEditorDialog(
      initial = editingSchedule!!,
      onDismiss = { showScheduleDialog = false },
      onSave = { updated ->
        showScheduleDialog = false
        scope.launch { ScrollLockStore.upsertSchedule(context, updated) }
      }
    )
  }
}

@Composable
private fun OnboardingCard(
  accessibilityEnabled: Boolean,
  notificationsEnabled: Boolean,
  onEnableAccessibility: () -> Unit,
  onEnableNotifications: () -> Unit
) {
  Card(
    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1B4B)),
    shape = RoundedCornerShape(16.dp)
  ) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Text(
        "Setup Required",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = Color.White
      )
      Text(
        "ScrollLock runs 100% locally on your device. Grant these permissions to detect vertical reel swipes and show break controls.",
        style = MaterialTheme.typography.bodySmall,
        color = Color(0xFFC7D2FE)
      )
      if (!accessibilityEnabled) {
        Button(
          onClick = onEnableAccessibility,
          modifier = Modifier.fillMaxWidth(),
          colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4F46E5))
        ) {
          Text("1. Enable Accessibility Service (ScrollLock)")
        }
      }
      if (!notificationsEnabled) {
        OutlinedButton(
          onClick = onEnableNotifications,
          modifier = Modifier.fillMaxWidth()
        ) {
          Text("2. Allow Notifications", color = Color.White)
        }
      }
    }
  }
}

@Composable
private fun FocusControlCard(
  state: ScrollLockState,
  nowMs: Long,
  onToggleFocus: () -> Unit,
  onTakeBreak: () -> Unit,
  onEndBreak: () -> Unit
) {
  val activeSchedule = state.activeSchedule()
  val isBreak = state.isBreakActive(nowMs)
  val remainingBreak = state.remainingBreakMinsForCurrent()
  val statusLabel = when {
    !state.focusEnabled -> "Paused"
    isBreak -> {
      val sec = ((state.breakEndEpochMs - nowMs) / 1000L).coerceAtLeast(0L)
      "On Break • %02d:%02d left".format(sec / 60L, sec % 60L)
    }
    activeSchedule != null -> "Active (${activeSchedule.formattedWindow()})"
    else -> "Armed (Outside schedule)"
  }

  Card(
    colors = CardDefaults.cardColors(containerColor = Color(0xFF111827)),
    shape = RoundedCornerShape(18.dp)
  ) {
    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Focus Mode", style = MaterialTheme.typography.labelMedium, color = Color(0xFF9CA3AF))
          Text(
            statusLabel,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = if (state.focusEnabled) Color(0xFFA5B4FC) else Color(0xFF9CA3AF)
          )
          Text(
            "Break budget: ${remainingBreak}m left today",
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF9CA3AF)
          )
        }
        Button(
          onClick = onToggleFocus,
          colors = ButtonDefaults.buttonColors(
            containerColor = if (state.focusEnabled) Color(0xFF374151) else Color(0xFF4F46E5)
          ),
          shape = RoundedCornerShape(12.dp)
        ) {
          Text(if (state.focusEnabled) "Pause" else "Activate")
        }
      }

      if (state.focusEnabled) {
        if (isBreak) {
          OutlinedButton(onClick = onEndBreak, modifier = Modifier.fillMaxWidth()) {
            Text("Resume Blocking Now")
          }
        } else {
          OutlinedButton(onClick = onTakeBreak, modifier = Modifier.fillMaxWidth()) {
            Text("Take a Break (5 / 15 / 30 min)")
          }
        }
      }
    }
  }
}

@Composable
private fun ScheduleCard(
  schedule: ScheduleWindow,
  onToggleEnabled: () -> Unit,
  onEdit: () -> Unit,
  onDelete: () -> Unit
) {
  val remaining = schedule.remainingBreakMins()
  Card(
    colors = CardDefaults.cardColors(containerColor = Color(0xFF111827)),
    shape = RoundedCornerShape(14.dp)
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(14.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(schedule.label, fontWeight = FontWeight.SemiBold, color = Color.White)
        Text(
          schedule.formattedWindow(),
          style = MaterialTheme.typography.bodyMedium,
          color = Color(0xFFA5B4FC)
        )
        Text(
          "Break budget: ${schedule.maxBreakMins}m (${remaining}m left)",
          style = MaterialTheme.typography.labelSmall,
          color = Color(0xFF9CA3AF)
        )
      }
      IconButton(onClick = onEdit) {
        Icon(Icons.Default.Edit, contentDescription = "Edit", tint = Color(0xFF9CA3AF))
      }
      IconButton(onClick = onDelete) {
        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color(0xFFF87171))
      }
      Switch(checked = schedule.enabled, onCheckedChange = { onToggleEnabled() })
    }
  }
}

@Composable
private fun ScheduleEditorDialog(
  initial: ScheduleWindow,
  onDismiss: () -> Unit,
  onSave: (ScheduleWindow) -> Unit
) {
  var label by remember { mutableStateOf(initial.label) }
  var startH by remember { mutableIntStateOf(initial.startHour) }
  var startM by remember { mutableIntStateOf(initial.startMinute) }
  var endH by remember { mutableIntStateOf(initial.endHour) }
  var endM by remember { mutableIntStateOf(initial.endMinute) }
  var breakHours by remember { mutableIntStateOf(initial.maxBreakMins / 60) }
  var breakMins by remember { mutableIntStateOf(initial.maxBreakMins % 60) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Schedule Window") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
          value = label,
          onValueChange = { label = it },
          label = { Text("Label") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth()
        )
        TimeStepperRow("Start", startH, startM) { h, m -> startH = h; startM = m }
        TimeStepperRow("End", endH, endM) { h, m -> endH = h; endM = m }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Break Budget:", style = MaterialTheme.typography.bodyMedium)
          Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { breakHours = (breakHours - 1).coerceAtLeast(0) }) { Text("-") }
            Text("${breakHours}h")
            TextButton(onClick = { breakHours = (breakHours + 1).coerceAtMost(8) }) { Text("+") }
            TextButton(onClick = { breakMins = (breakMins - 5).coerceAtLeast(0) }) { Text("-") }
            Text("${breakMins}m")
            TextButton(onClick = { breakMins = (breakMins + 5).coerceAtMost(55) }) { Text("+") }
          }
        }
      }
    },
    confirmButton = {
      Button(onClick = {
        onSave(
          initial.copy(
            label = label.ifBlank { "Focus Window" },
            startHour = startH,
            startMinute = startM,
            endHour = endH,
            endMinute = endM,
            maxBreakMins = breakHours * 60 + breakMins
          )
        )
      }) { Text("Save") }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    }
  )
}

@Composable
private fun TimeStepperRow(
  title: String,
  hour: Int,
  minute: Int,
  onChange: (Int, Int) -> Unit
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text("$title: %02d:%02d".format(hour, minute), fontWeight = FontWeight.Medium)
    Row {
      TextButton(onClick = { onChange((hour + 23) % 24, minute) }) { Text("-1h") }
      TextButton(onClick = { onChange((hour + 1) % 24, minute) }) { Text("+1h") }
      TextButton(onClick = { onChange(hour, (minute + 15) % 60) }) { Text("+15m") }
    }
  }
}

private fun isAccessibilityEnabled(context: Context): Boolean {
  val expected = ComponentName(context, ReelGuardService::class.java).flattenToString()
  val enabledServices = Settings.Secure.getString(
    context.contentResolver,
    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
  ) ?: return false
  val splitter = TextUtils.SimpleStringSplitter(':')
  splitter.setString(enabledServices)
  while (splitter.hasNext()) {
    if (splitter.next().equals(expected, ignoreCase = true)) return true
  }
  return false
}

private fun isNotificationsEnabled(context: Context): Boolean {
  if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
  return ContextCompat.checkSelfPermission(
    context,
    Manifest.permission.POST_NOTIFICATIONS
  ) == PackageManager.PERMISSION_GRANTED
}

private fun loadInstalledApps(context: Context): List<InstalledAppItem> {
  val pm = context.packageManager
  val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
  val resolved = pm.queryIntentActivities(intent, 0)
  val found = resolved
    .mapNotNull { info ->
      val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
      if (pkg == context.packageName) return@mapNotNull null
      val label = info.loadLabel(pm)?.toString().orEmpty().ifBlank { pkg }
      InstalledAppItem(pkg, label)
    }
    .distinctBy { it.packageName }
    .toMutableList()

  val existingPkgs = found.map { it.packageName }.toSet()
  TargetApps.KNOWN_LABELS.forEach { (pkg, label) ->
    if (pkg !in existingPkgs) {
      found.add(InstalledAppItem(pkg, "$label (Target)"))
    }
  }
  return found
}
