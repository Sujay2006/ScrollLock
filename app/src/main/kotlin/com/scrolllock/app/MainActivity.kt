package com.scrolllock.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.scrolllock.app.ui.ScrollLockScreen

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      MaterialTheme(
        colorScheme = darkColorScheme(
          primary = Color(0xFF6366F1),
          background = Color(0xFF090D16),
          surface = Color(0xFF111827),
          onBackground = Color(0xFFF9FAFB),
          onSurface = Color(0xFFF9FAFB)
        )
      ) {
        Surface(
          modifier = Modifier.fillMaxSize(),
          color = MaterialTheme.colorScheme.background
        ) {
          ScrollLockScreen()
        }
      }
    }
  }
}
