package com.example.data.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

/**
 * Manages Android Notification Channels and dispatches System Tray notifications with Deep Linking.
 */
object LocalNotificationDispatcher {

    private const val TAG = "LocalNotifDispatcher"

    fun ensureNotificationChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val posOrdersChannel = NotificationChannel(
            NotificationChannels.CHANNEL_POS_ORDERS,
            "طلبات الكروت من الوكلاء",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "تنبيهات فورية لطلبات الكروت الجديدة واعتماد دفعات المحفظة"
            enableVibration(true)
        }

        val complaintsChannel = NotificationChannel(
            NotificationChannels.CHANNEL_COMPLAINTS_SUPPORT,
            "الشكاوى والدعم الفني",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "بلاغات وشكاوى نقاط البيع والوكلاء التي تتطلب استجابة سريعة"
            enableVibration(true)
        }

        val financialChannel = NotificationChannel(
            NotificationChannels.CHANNEL_FINANCIAL_ALERTS,
            "تنبيهات المخزون والمديونية والاشتراكات",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "تنبيهات انخفاض مخزون الكروت، الاشتراكات، والتقارير المالية"
        }

        val networkOutagesChannel = NotificationChannel(
            NotificationChannels.CHANNEL_NETWORK_OUTAGES,
            "انقطاع وتشويش أجهزة الشبكة",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "تنبيهات فورية عند انقطاع أو تشويش وتدهور جودة الروابط اللاسلكية لأجهزة الشبكة"
            enableVibration(true)
        }

        manager.createNotificationChannels(
            listOf(posOrdersChannel, complaintsChannel, financialChannel, networkOutagesChannel)
        )
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun buildDeepLinkIntent(context: Context, notification: AppNotification): Intent {
        return Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(NotificationChannels.EXTRA_DEEP_LINK_TARGET, notification.deepLinkTarget)
            putExtra(NotificationChannels.EXTRA_NOTIFICATION_ID, notification.id)
            if (notification.referenceId.isNotBlank()) {
                putExtra(NotificationChannels.EXTRA_REFERENCE_ID, notification.referenceId)
            }
        }
    }

    fun showNotification(context: Context, notification: AppNotification): Boolean {
        ensureNotificationChannels(context)
        if (!hasNotificationPermission(context)) {
            Log.d(TAG, "Skipping system tray notification (POST_NOTIFICATIONS not granted)")
            return false
        }

        val channelId = notification.resolvedChannelId()
        val priority = when (channelId) {
            NotificationChannels.CHANNEL_POS_ORDERS,
            NotificationChannels.CHANNEL_COMPLAINTS_SUPPORT,
            NotificationChannels.CHANNEL_NETWORK_OUTAGES -> NotificationCompat.PRIORITY_HIGH
            else -> NotificationCompat.PRIORITY_DEFAULT
        }

        val intent = buildDeepLinkIntent(context, notification)
        val requestCode = notification.id.hashCode()
        val pendingIntentFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            pendingIntentFlags
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(notification.title.ifBlank { notification.notificationType().labelAr })
            .setContentText(notification.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notification.body))
            .setPriority(priority)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        return try {
            NotificationManagerCompat.from(context).notify(requestCode, builder.build())
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException posting notification: ${e.message}")
            false
        } catch (e: Exception) {
            Log.w(TAG, "Failed posting notification: ${e.message}")
            false
        }
    }
}
