package com.scrolllock.app.service

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import com.scrolllock.app.data.ScrollLockState
import com.scrolllock.app.data.ScrollLockStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class ReelGuardService : AccessibilityService() {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val mainHandler = Handler(Looper.getMainLooper())

  @Volatile
  private var latestState: ScrollLockState = ScrollLockState()

  private var activeAppPackage: String? = null
  private var inShortVideoSurface: Boolean = false
  private var surfaceEnteredAtMs: Long = 0L
  private var lastBlockAtMs: Long = 0L
  private var lastSeenIndex: Int = -1

  override fun onServiceConnected() {
    super.onServiceConnected()
    scope.launch {
      ScrollLockStore.stateFlow(applicationContext).collectLatest { state ->
        latestState = state
      }
    }
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    if (event == null) return
    val pkg = event.packageName?.toString() ?: return
    val state = latestState

    // Bypass if Focus Mode is off, outside scheduled times, or during an active break.
    if (!state.isBlockingActive()) {
      resetSession()
      return
    }

    if (pkg !in state.guardedPackages) {
      if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
        pkg != packageName &&
        pkg != "com.android.systemui"
      ) {
        resetSession()
      }
      return
    }

    val now = System.currentTimeMillis()
    if (pkg != activeAppPackage) {
      activeAppPackage = pkg
      inShortVideoSurface = false
      surfaceEnteredAtMs = 0L
      lastSeenIndex = -1
    }

    when (event.eventType) {
      AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
      AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
        val detected = isShortVideoSurface(pkg, event)
        if (detected && !inShortVideoSurface) {
          inShortVideoSurface = true
          surfaceEnteredAtMs = now
          lastSeenIndex = -1
        } else if (!detected && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
          val cls = event.className?.toString().orEmpty()
          if (cls.contains("Activity", ignoreCase = true) || cls.contains("Fragment", ignoreCase = true)) {
            inShortVideoSurface = false
            lastSeenIndex = -1
          }
        }
      }

      AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
        if (!inShortVideoSurface && isShortVideoSurface(pkg, event)) {
          inShortVideoSurface = true
          surfaceEnteredAtMs = now
          lastSeenIndex = event.toIndex
          return // Allow the first reel/short to settle
        }

        if (!inShortVideoSurface) return

        // Allow initial layout/entry of the first reel/short (900ms settle window).
        if (now - surfaceEnteredAtMs < 900L) {
          if (event.toIndex >= 0) lastSeenIndex = event.toIndex
          return
        }

        // Ignore horizontal swipes (e.g. Stories or tabs) when scrollX > scrollY.
        val deltaY = kotlin.math.abs(event.scrollDeltaY)
        val deltaX = kotlin.math.abs(event.scrollDeltaX)
        if (deltaX > deltaY && deltaX > 0) return

        val indexChanged = event.fromIndex >= 0 && event.toIndex >= 0 &&
          (event.fromIndex != event.toIndex || (lastSeenIndex >= 0 && event.toIndex != lastSeenIndex))
        val verticalScrolled = deltaY > 20 || event.scrollY > 0

        if (!indexChanged && !verticalScrolled) return
        if (now - lastBlockAtMs < 1200L) return

        lastBlockAtMs = now
        inShortVideoSurface = false
        lastSeenIndex = -1

        performGlobalAction(GLOBAL_ACTION_BACK)
        mainHandler.post {
          Toast.makeText(applicationContext, "Focus active: No scrolling", Toast.LENGTH_SHORT).show()
        }
      }
    }
  }

  private fun isShortVideoSurface(pkg: String, event: AccessibilityEvent): Boolean {
    val className = event.className?.toString().orEmpty().lowercase()
    val viewId = event.source?.viewIdResourceName.orEmpty().lowercase()

    if (SHORT_VIDEO_MARKERS.any { viewId.contains(it) || className.contains(it) }) {
      return true
    }

    // TikTok's primary vertical pager
    if ((pkg == "com.zhiliaoapp.musically" || pkg == "com.ss.android.ugc.trill") &&
      (className.contains("viewpager") || className.contains("verticalviewpager"))
    ) {
      return true
    }

    // Check root window for known short-video surface IDs on IG / YT / Snap / FB
    val root = rootInActiveWindow ?: return false
    return try {
      hasShortVideoNode(root, depth = 0)
    } finally {
      @Suppress("DEPRECATION")
      root.recycle()
    }
  }

  private fun hasShortVideoNode(node: AccessibilityNodeInfo, depth: Int): Boolean {
    if (depth > 4) return false
    val id = node.viewIdResourceName.orEmpty().lowercase()
    if (SHORT_VIDEO_MARKERS.any { id.contains(it) }) return true

    val cls = node.className?.toString().orEmpty().lowercase()
    if (cls.contains("viewpager2") && id.isNotEmpty() &&
      (id.contains("clips") || id.contains("reel") || id.contains("short") || id.contains("spotlight"))
    ) {
      return true
    }

    val count = node.childCount.coerceAtMost(10)
    for (i in 0 until count) {
      val child = node.getChild(i) ?: continue
      val found = try {
        hasShortVideoNode(child, depth + 1)
      } finally {
        @Suppress("DEPRECATION")
        child.recycle()
      }
      if (found) return true
    }
    return false
  }

  private fun resetSession() {
    activeAppPackage = null
    inShortVideoSurface = false
    surfaceEnteredAtMs = 0L
    lastSeenIndex = -1
  }

  override fun onInterrupt() {
    resetSession()
  }

  override fun onDestroy() {
    scope.cancel()
    super.onDestroy()
  }

  companion object {
    private val SHORT_VIDEO_MARKERS = listOf(
      "clips_viewer",
      "clips_swipe",
      "clips_video",
      "reel_watch_player",
      "reel_recycler",
      "reel_player",
      "shorts_",
      "spotlight",
      "fb_shorts"
    )
  }
}
