package com.blvckson.flyawayindicator

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Auto-cash-out bridge for the optional autoCashout product flavor.
 *
 * It is armed by the user, reacts only to the indicator's one-shot RED transition,
 * and requires a visible accessibility node whose label matches CASH OUT.
 * There is deliberately no blind-coordinate fallback.
 */
class AutoCashoutAccessibilityService : AccessibilityService() {
    companion object {
        private const val CHANNEL_ID = "auto_cashout_events"
        private const val NOTIFICATION_ID = 8401
        private const val MAX_TREE_DEPTH = 12
        private const val MAX_CHILDREN_PER_NODE = 40
    }

    private var receiverRegistered = false
    private var lastTriggerElapsedMs = Long.MIN_VALUE
    private var lastHandledRoundGeneration = Long.MIN_VALUE

    private val triggerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != AutoCashoutContract.ACTION_TRIGGER) return
            val triggerAt = intent.getLongExtra(
                AutoCashoutContract.EXTRA_TRIGGER_ELAPSED_MS,
                SystemClock.elapsedRealtime()
            )
            if (triggerAt <= lastTriggerElapsedMs) return
            lastTriggerElapsedMs = triggerAt
            val roundGeneration = intent.getLongExtra(
                AutoCashoutContract.EXTRA_ROUND_GENERATION, -1L
            )
            // A duplicate warning broadcast must never submit a second cash-out
            // for the same flight, even if it carries a newer frame timestamp.
            if (roundGeneration >= 0L) {
                if (roundGeneration <= lastHandledRoundGeneration) return
                lastHandledRoundGeneration = roundGeneration
            }
            handleCashOutTrigger(roundGeneration)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        createNotificationChannel()
        if (!receiverRegistered) {
            val filter = IntentFilter(AutoCashoutContract.ACTION_TRIGGER)
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(triggerReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(triggerReceiver, filter)
            }
            receiverRegistered = true
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // The service does not predict warnings from accessibility events.
        // It acts only on the indicator's explicit, one-shot warning broadcast.
    }

    override fun onInterrupt() {
        publishStatus("Accessibility controller interrupted; no cash-out action was taken.")
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            try { unregisterReceiver(triggerReceiver) } catch (_: Throwable) {}
            receiverRegistered = false
        }
        super.onDestroy()
    }

    private fun handleCashOutTrigger(roundGeneration: Long) {
        val prefs = getSharedPreferences(AutoCashoutContract.PREFS_NAME, MODE_PRIVATE)
        if (!prefs.getBoolean(AutoCashoutContract.PREF_ARMED, false)) {
            publishStatus("Warning received, but auto cash-out is disarmed. No action taken.")
            return
        }

        val root = rootInActiveWindow
        if (root == null) {
            publishStatus("Warning received, but no active game window was available. No tap sent.")
            return
        }

        if (root.packageName?.toString() == packageName) {
            root.recycle()
            publishStatus("Warning received while the controller app was active. No tap sent.")
            return
        }

        val target = try {
            findCashOutNode(root, 0)
        } finally {
            root.recycle()
        }

        if (target == null) {
            publishStatus("No accessible CASH OUT control found. No tap sent.")
            return
        }

        val clickableTarget = try {
            findClickableAncestor(target)
        } finally {
            target.recycle()
        }

        if (clickableTarget == null) {
            publishStatus("CASH OUT text was found, but no enabled clickable control was available. No tap sent.")
            return
        }

        try {
            val clickableBounds = Rect()
            clickableTarget.getBoundsInScreen(clickableBounds)
            if (!clickableTarget.isEnabled ||
                clickableBounds.width() < 2 ||
                clickableBounds.height() < 2
            ) {
                publishStatus("CASH OUT control is disabled or has no usable bounds. No tap sent.")
                return
            }

            val clicked = clickableTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (clicked) {
                publishStatus("CASH OUT click action accepted for round $roundGeneration. Game settlement is not verified.")
                return
            }

            dispatchSingleTap(clickableBounds, roundGeneration)
        } finally {
            clickableTarget.recycle()
        }
    }

    private fun findCashOutNode(
        node: AccessibilityNodeInfo,
        depth: Int
    ): AccessibilityNodeInfo? {
        if (depth > MAX_TREE_DEPTH) return null

        val labels = listOf(
            node.text?.toString(),
            node.contentDescription?.toString()
        )
        if (node.isVisibleToUser && labels.any { CashOutTargetMatcher.matches(it) }) {
            return AccessibilityNodeInfo.obtain(node)
        }

        val childCount = node.childCount.coerceAtMost(MAX_CHILDREN_PER_NODE)
        for (index in 0 until childCount) {
            val child = node.getChild(index) ?: continue
            val found = try {
                findCashOutNode(child, depth + 1)
            } finally {
                child.recycle()
            }
            if (found != null) return found
        }
        return null
    }

    private fun findClickableAncestor(
        target: AccessibilityNodeInfo
    ): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(target)
        repeat(6) {
            val node = current ?: return null
            if (node.isVisibleToUser && node.isEnabled && node.isClickable) {
                return node
            }
            val parent = node.parent
            node.recycle()
            current = parent
        }
        current?.recycle()
        return null
    }

    private fun dispatchSingleTap(bounds: Rect, roundGeneration: Long) {
        val path = Path().apply {
            moveTo(bounds.exactCenterX(), bounds.exactCenterY())
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 50L))
            .build()

        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription) {
                    super.onCompleted(gestureDescription)
                    publishStatus("CASH OUT tap completed for round $roundGeneration. Game settlement is not verified.")
                }

                override fun onCancelled(gestureDescription: GestureDescription) {
                    super.onCancelled(gestureDescription)
                    publishStatus("CASH OUT tap gesture was cancelled for round $roundGeneration.")
                }
            },
            null
        )
        if (!accepted) {
            publishStatus("Android rejected the CASH OUT tap gesture for round $roundGeneration. No action confirmed.")
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Auto Cash-Out actions",
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    private fun publishStatus(message: String) {
        sendBroadcast(
            Intent(AutoCashoutContract.ACTION_STATUS)
                .setPackage(packageName)
                .putExtra(AutoCashoutContract.EXTRA_STATUS, message)
        )
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Auto Cash-Out")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.ic_menu_send)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }
}
