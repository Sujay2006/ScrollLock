package com.scrolllock.app.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.scrolllock.app.data.ScrollLockState
import com.scrolllock.app.data.ScrollLockStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

class ReelGuardService : AccessibilityService() {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val mainHandler = Handler(Looper.getMainLooper())

  @Volatile
  private var latestState: ScrollLockState = ScrollLockState()

  private var activeAppPackage: String? = null
  private var inVideoPlayer: Boolean = false
  private var firstItemEntered: Boolean = false
  private var reelSessionCount: Int = 0
  private var playerEnteredAtMs: Long = 0L
  private var lastBlockAtMs: Long = 0L
  private var lastPagerIndex: Int = -1
  private var isOverlayShowing: Boolean = false
  private var overlayView: View? = null

  override fun onServiceConnected() {
    super.onServiceConnected()
    scope.launch {
      ScrollLockStore.stateFlow(applicationContext).collectLatest { state ->
        latestState = state
      }
    }
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    if (event == null || isOverlayShowing) return
    val pkg = event.packageName?.toString() ?: return
    val state = latestState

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
      resetSession()
      activeAppPackage = pkg
    }

    val root = rootInActiveWindow
    val playerActive = try {
      isVideoPlayerActive(pkg, root)
    } finally {
      @Suppress("DEPRECATION")
      root?.recycle()
    }

    if (!playerActive) {
      // User is in Home feed, DMs, Profile, or Search — reset session and never block.
      if (inVideoPlayer) {
        inVideoPlayer = false
        firstItemEntered = false
        reelSessionCount = 0
        lastPagerIndex = -1
      }
      return
    }

    // Entered a genuine full-screen vertical video player (Reels / Shorts / Spotlight / TikTok)
    if (!inVideoPlayer) {
      inVideoPlayer = true
      firstItemEntered = true
      reelSessionCount = 0
      playerEnteredAtMs = now
      lastPagerIndex = -1
    }

    if (event.eventType != AccessibilityEvent.TYPE_VIEW_SCROLLED) return
    if (!firstItemEntered) return

    // Ignore initial layout settle when opening the 1st reel/short/spotlight.
    if (now - playerEnteredAtMs < SETTLE_WINDOW_MS) {
      if (event.toIndex >= 0) lastPagerIndex = event.toIndex
      return
    }

    // Ignore horizontal swipes (e.g., Stories or tabs).
    val deltaY = abs(event.scrollDeltaY)
    val deltaX = abs(event.scrollDeltaX)
    if (deltaX > deltaY && deltaX > 0) return

    // Only count scrolls originating from the vertical pager / player itself.
    if (!isPagerScrollEvent(pkg, event)) return

    val indexChanged = event.fromIndex >= 0 && event.toIndex >= 0 &&
      (event.fromIndex != event.toIndex || (lastPagerIndex >= 0 && event.toIndex != lastPagerIndex))
    val verticalScrolled = deltaY > 20 || event.scrollY > 0
    if (!indexChanged && !verticalScrolled) return

    if (event.toIndex >= 0) lastPagerIndex = event.toIndex
    reelSessionCount++

    if (reelSessionCount < 1) return
    if (now - lastBlockAtMs < COOLDOWN_MS) return

    lastBlockAtMs = now
    showBlockOverlayAndExit(pkg)
  }

  private fun showBlockOverlayAndExit(targetPkg: String) {
    isOverlayShowing = true
    mainHandler.post {
      attachOverlay()
      mainHandler.postDelayed({
        detachOverlay()
        val root = rootInActiveWindow
        val stillInPlayer = try {
          latestState.isBlockingActive() && isVideoPlayerActive(targetPkg, root)
        } finally {
          @Suppress("DEPRECATION")
          root?.recycle()
        }
        inVideoPlayer = false
        firstItemEntered = false
        reelSessionCount = 0
        lastPagerIndex = -1
        isOverlayShowing = false
        if (stillInPlayer) {
          performGlobalAction(GLOBAL_ACTION_BACK)
        }
      }, OVERLAY_DURATION_MS)
    }
  }

  private fun attachOverlay() {
    if (overlayView != null) return
    val wm = getSystemService(WINDOW_SERVICE) as WindowManager

    val backdrop = FrameLayout(this).apply {
      setBackgroundColor(Color.parseColor("#99000000"))
      isClickable = true
      isFocusable = true
    }

    val cardBg = GradientDrawable().apply {
      setColor(Color.parseColor("#111827"))
      cornerRadius = 40f
      setStroke(2, Color.parseColor("#4F46E5"))
    }

    val card = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      background = cardBg
      setPadding(52, 40, 52, 40)
    }

    val spinner = ProgressBar(this).apply {
      isIndeterminate = true
    }
    val label = TextView(this).apply {
      text = "ScrollLock Active • No more reels"
      setTextColor(Color.WHITE)
      textSize = 15f
      setPadding(32, 0, 0, 0)
    }

    card.addView(spinner)
    card.addView(label)

    val cardParams = FrameLayout.LayoutParams(
      FrameLayout.LayoutParams.WRAP_CONTENT,
      FrameLayout.LayoutParams.WRAP_CONTENT,
      Gravity.CENTER
    )
    backdrop.addView(card, cardParams)

    val params = WindowManager.LayoutParams(
      WindowManager.LayoutParams.MATCH_PARENT,
      WindowManager.LayoutParams.MATCH_PARENT,
      WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
      WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
      PixelFormat.TRANSLUCENT
    ).apply {
      gravity = Gravity.CENTER
    }

    runCatching {
      wm.addView(backdrop, params)
      overlayView = backdrop
    }
  }

  private fun detachOverlay() {
    val view = overlayView ?: return
    overlayView = null
    val wm = getSystemService(WINDOW_SERVICE) as WindowManager
    runCatching { wm.removeViewImmediate(view) }
  }

  private fun isPagerScrollEvent(pkg: String, event: AccessibilityEvent): Boolean {
    val cls = event.className?.toString().orEmpty().lowercase()
    val srcId = event.source?.viewIdResourceName.orEmpty().lowercase()
    val desc = event.contentDescription?.toString().orEmpty().lowercase()

    // Exclude bottom sheets / comments / DMs if identifiable
    if (srcId.contains("comment") || srcId.contains("direct") || srcId.contains("inbox")) {
      return false
    }

    return when (pkg) {
      "com.instagram.android" ->
        srcId.contains("clips_viewer") || srcId.contains("reel_viewer") ||
          cls.contains("viewpager2") || desc.contains("reel")
      "com.google.android.youtube" ->
        srcId.contains("reel_player") || srcId.contains("reel_watch") ||
          srcId.contains("shorts") || cls.contains("recyclerview") || cls.contains("viewpager")
      "com.snapchat.android" ->
        srcId.contains("spotlight") || srcId.contains("opera_page_view") ||
          cls.contains("viewpager") || desc.contains("spotlight")
      "com.facebook.katana" ->
        srcId.contains("reels") || srcId.contains("fb_shorts") || cls.contains("viewpager")
      "com.zhiliaoapp.musically", "com.ss.android.ugc.trill" ->
        cls.contains("viewpager") || cls.contains("verticalviewpager")
      else -> cls.contains("viewpager2")
    }
  }

  private fun isVideoPlayerActive(pkg: String, root: AccessibilityNodeInfo?): Boolean {
    if (root == null) return false
    return findMatchingNode(root, depth = 0) { node ->
      val id = node.viewIdResourceName.orEmpty().lowercase()
      val desc = node.contentDescription?.toString().orEmpty().lowercase()
      val cls = node.className?.toString().orEmpty().lowercase()

      when (pkg) {
        "com.instagram.android" ->
          id.contains("clips_viewer_view_pager") ||
            id.contains("clips_viewer") ||
            id.contains("reel_viewer")
        "com.google.android.youtube" ->
          id.contains("reel_player") ||
            id.contains("reel_watch") ||
            id.contains("shorts") ||
            desc.contains("shorts player")
        "com.snapchat.android" ->
          id.contains("spotlight") ||
            (id.contains("opera_page_view") && node.isVisibleToUser) ||
            desc.contains("spotlight")
        "com.facebook.katana" ->
          id.contains("reels") || id.contains("fb_shorts")
        "com.zhiliaoapp.musically", "com.ss.android.ugc.trill" ->
          (cls.contains("viewpager") || cls.contains("verticalviewpager")) && node.isVisibleToUser
        else -> false
      }
    }
  }

  private fun findMatchingNode(
    node: AccessibilityNodeInfo,
    depth: Int,
    predicate: (AccessibilityNodeInfo) -> Boolean
  ): Boolean {
    if (predicate(node)) return true
    if (depth >= 6) return false

    val count = node.childCount.coerceAtMost(12)
    for (i in 0 until count) {
      val child = node.getChild(i) ?: continue
      val matched = try {
        findMatchingNode(child, depth + 1, predicate)
      } finally {
        @Suppress("DEPRECATION")
        child.recycle()
      }
      if (matched) return true
    }
    return false
  }

  private fun resetSession() {
    activeAppPackage = null
    inVideoPlayer = false
    firstItemEntered = false
    reelSessionCount = 0
    playerEnteredAtMs = 0L
    lastPagerIndex = -1
  }

  override fun onInterrupt() {
    mainHandler.post { detachOverlay() }
    isOverlayShowing = false
    resetSession()
  }

  override fun onDestroy() {
    mainHandler.post { detachOverlay() }
    scope.cancel()
    super.onDestroy()
  }

  companion object {
    private const val SETTLE_WINDOW_MS = 650L
    private const val COOLDOWN_MS = 1500L
    private const val OVERLAY_DURATION_MS = 1200L
  }
}
