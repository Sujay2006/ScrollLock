package com.scrolllock.app.ui

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.scrolllock.app.data.ScrollLockStore
import kotlinx.coroutines.launch
import java.time.LocalDate

class BreakDialogActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContent {
      MaterialTheme(
        colorScheme = darkColorScheme(
          primary = Color(0xFF6366F1),
          surface = Color(0xFF111827),
          onSurface = Color(0xFFF9FAFB)
        )
      ) {
        val state by ScrollLockStore.stateFlow(this).collectAsState(initial = null)
        val scope = rememberCoroutineScope()
        val current = state ?: return@MaterialTheme
        val today = LocalDate.now().toString()
        val schedule = current.activeSchedule() ?: current.schedules.firstOrNull { it.enabled }
        val maxBreakMins = schedule?.maxBreakMins ?: 0
        val usedBreakMins = schedule?.effectiveUsedBreakMins(today) ?: 0
        val remaining = (maxBreakMins - usedBreakMins).coerceAtLeast(0)

        Dialog(onDismissRequest = { finish() }) {
          Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF111827),
            tonalElevation = 8.dp
          ) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp)
            ) {
              Text(
                text = "Take a break",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White
              )
              Spacer(modifier = Modifier.height(6.dp))
              Text(
                text = if (remaining <= 0) "0m left — Break budget exhausted"
                else "${remaining}m left (${usedBreakMins}/${maxBreakMins}m used)",
                style = MaterialTheme.typography.bodyMedium,
                color = if (remaining <= 0) Color(0xFFF87171) else Color(0xFFA5B4FC)
              )
              Spacer(modifier = Modifier.height(16.dp))

              val options = listOf(5, 15, 30)
              Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                options.forEach { mins ->
                  val allowed = remaining > 0 && (usedBreakMins + mins <= maxBreakMins)
                  Button(
                    onClick = {
                      scope.launch {
                        val ok = ScrollLockStore.startBreak(this@BreakDialogActivity, mins)
                        if (ok) {
                          Toast.makeText(
                            this@BreakDialogActivity,
                            "Break started: $mins min",
                            Toast.LENGTH_SHORT
                          ).show()
                        } else {
                          Toast.makeText(
                            this@BreakDialogActivity,
                            "Not enough break budget",
                            Toast.LENGTH_SHORT
                          ).show()
                        }
                        finish()
                      }
                    },
                    enabled = allowed,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                      containerColor = Color(0xFF4F46E5),
                      disabledContainerColor = Color(0xFF1F2937),
                      disabledContentColor = Color(0xFF6B7280)
                    )
                  ) {
                    Text(text = "$mins min", fontWeight = FontWeight.SemiBold)
                  }
                }
              }

              Spacer(modifier = Modifier.height(12.dp))
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
              ) {
                TextButton(onClick = { finish() }) {
                  Text("Cancel", color = Color(0xFF9CA3AF))
                }
              }
            }
          }
        }
      }
    }
  }
}
