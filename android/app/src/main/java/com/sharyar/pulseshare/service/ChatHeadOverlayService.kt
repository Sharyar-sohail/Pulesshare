package com.sharyar.pulseshare.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.sharyar.pulseshare.MainActivity
import kotlin.math.abs

/**
 * Facebook Messenger-style floating Chat Head overlay.
 * Stays completely off/stopped when idle and appears on the top-side edge ONLY when a message arrives.
 * Tapping opens the live chat with that peer and dismisses the bubble.
 */
class ChatHeadOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var rootView: View? = null
    private var badgeView: TextView? = null
    private var previewView: TextView? = null
    private var currentPeerId: String = ""
    private var unreadCount: Int = 1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISMISS) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        val peerId = intent?.getStringExtra(EXTRA_PEER_ID).orEmpty()
        val senderName = intent?.getStringExtra(EXTRA_SENDER_NAME).orEmpty().ifBlank { "New Message" }
        val preview = intent?.getStringExtra(EXTRA_PREVIEW).orEmpty().ifBlank { "Tap to open live chat" }
        if (peerId.isBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (peerId == currentPeerId && rootView != null) {
            unreadCount += 1
        } else {
            currentPeerId = peerId
            unreadCount = 1
        }

        showOrUpdateBubble(peerId, senderName, preview)
        return START_NOT_STICKY
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v.toFloat(),
        resources.displayMetrics
    ).toInt()

    private fun showOrUpdateBubble(peerId: String, senderName: String, preview: String) {
        val wm = windowManager ?: (getSystemService(Context.WINDOW_SERVICE) as WindowManager).also {
            windowManager = it
        }

        rootView?.let { existing ->
            runCatching { wm.removeView(existing) }
            rootView = null
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // Preview pill on the left of the floating chat head
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE161E2E"))
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.parseColor("#5538BDF8"))
            }
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val titleTv = TextView(this).apply {
            text = senderName
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val msgTv = TextView(this).apply {
            text = preview
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(170)
        }
        previewView = msgTv
        textCol.addView(titleTv)
        textCol.addView(msgTv)
        pill.addView(textCol)

        val closeBtn = TextView(this).apply {
            text = "  ×"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(6), dp(2), dp(4), dp(2))
            setOnClickListener { stopSelf() }
        }
        pill.addView(closeBtn)

        // Circular Chat Head Avatar
        val avatarSize = dp(56)
        val avatarFrame = FrameLayout(this)
        val circle = TextView(this).apply {
            text = senderName.firstOrNull()?.uppercaseChar()?.toString() ?: "P"
            setTextColor(Color.WHITE)
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#0EA5E9"))
                setStroke(dp(2), Color.WHITE)
            }
        }
        avatarFrame.addView(circle, FrameLayout.LayoutParams(avatarSize, avatarSize))

        val badge = TextView(this).apply {
            text = unreadCount.toString()
            setTextColor(Color.WHITE)
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#EF4444"))
            }
        }
        badgeView = badge
        val badgeLp = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.TOP or Gravity.END)
        avatarFrame.addView(badge, badgeLp)

        val pillLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = dp(8)
        }
        container.addView(pill, pillLp)
        container.addView(avatarFrame)

        val typeFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            typeFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(10)
            y = dp(110)
        }

        val openChatAction = {
            val openIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra("navigate_to", "chat/$peerId")
            }
            startActivity(openIntent)
            stopSelf()
        }

        pill.setOnClickListener { openChatAction() }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false

        avatarFrame.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (initialTouchX - event.rawX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    params.x = initialX + dx
                    params.y = initialY + dy
                    runCatching { wm.updateViewLayout(container, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) openChatAction()
                    true
                }
                else -> false
            }
        }

        rootView = container
        runCatching { wm.addView(container, params) }
    }

    override fun onDestroy() {
        rootView?.let { v ->
            runCatching { windowManager?.removeView(v) }
        }
        rootView = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PEER_ID = "peer_id"
        const val EXTRA_SENDER_NAME = "sender_name"
        const val EXTRA_PREVIEW = "preview"
        const val ACTION_DISMISS = "com.sharyar.pulseshare.DISMISS_CHAT_HEAD"

        fun show(context: Context, peerId: String, senderName: String, preview: String) {
            if (!Settings.canDrawOverlays(context)) return
            val i = Intent(context, ChatHeadOverlayService::class.java).apply {
                putExtra(EXTRA_PEER_ID, peerId)
                putExtra(EXTRA_SENDER_NAME, senderName)
                putExtra(EXTRA_PREVIEW, preview)
            }
            runCatching { context.startService(i) }
        }

        fun dismiss(context: Context) {
            runCatching {
                context.stopService(Intent(context, ChatHeadOverlayService::class.java))
            }
        }
    }
}
