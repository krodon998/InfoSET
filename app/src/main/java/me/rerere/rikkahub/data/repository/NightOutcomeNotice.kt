package me.rerere.rikkahub.data.repository

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.time.LocalDate
import me.rerere.rikkahub.MEMORY_DREAM_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.utils.NotificationUtil

/** A local outcome receipt, separate from the mandatory foreground service indicator.
 * Never puts window titles, source text, failure details or even the actor name on the lock screen.
 * Only the last work evening and receipt are kept per scope; no new dream-history database. */
internal object NightOutcomeNotice {
    private const val PREFS = "night-work-notice-v1"
    @Synchronized fun started(context: Context, scope: String, evening: LocalDate) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.getString("$scope/work", null) != evening.toString())
            p.edit().putString("$scope/work", evening.toString()).apply()
    }

    @Synchronized @SuppressLint("MissingPermission")
    fun finish(context: Context, scope: String, evening: LocalDate, result: NightOutcome) {
        // A disabled/revoked notification must never cause replay of already committed model work.
        try {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val day = evening.toString()
            if (!shouldNotifyNight(p.getString("$scope/work", null), day, p.getString("$scope/sent", null), result)) return
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled() || (Build.VERSION.SDK_INT >= 33 && !NotificationUtil.hasNotificationPermission(context))) return
            val open = PendingIntent.getActivity(context, 0, Intent(context, RouteActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val builder = NotificationUtil.appBuilder(context, MEMORY_DREAM_NOTIFICATION_CHANNEL_ID)
                .setContentTitle(if (result == NightOutcome.COMPLETED) "夜间记忆处理完成" else "夜间记忆处理未完成")
                .setContentText(if (result == NightOutcome.COMPLETED) "可在记忆工作台查看。" else "请到记忆工作台查看本次状态，再决定是否继续。")
                .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            manager.notify("infoset-night-outcome/" + scope, 1, builder.build())
            p.edit().putString("$scope/sent", "$day/${result.name}").apply()
        } catch (_: RuntimeException) {
            // Device permission/policy/app launch failures do not invalidate a worker receipt.
        }
    }
}
