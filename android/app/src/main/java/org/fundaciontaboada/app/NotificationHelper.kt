package org.fundaciontaboada.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object NotificationHelper {

    const val CHANNEL_BIRTHDAYS = "cumpleanos_alumnos"
    const val CHANNEL_NEW_REGISTRATIONS = "nuevos_registros"
    const val EXTRA_TARGET_URL = "extra_target_url"

    private const val GROUP_BIRTHDAYS = "org.fundaciontaboada.app.BIRTHDAYS"
    private const val GROUP_NEW_REGISTRATIONS = "org.fundaciontaboada.app.NEW_REGISTRATIONS"
    private const val BIRTHDAY_ID_BASE = 10_000
    private const val REGISTRATION_ID_BASE = 20_000

    fun createNotificationChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return
        }

        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val birthdayChannel = NotificationChannel(
            CHANNEL_BIRTHDAYS,
            context.getString(R.string.notif_channel_birthdays_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.notif_channel_birthdays_desc)
        }

        val registrationsChannel = NotificationChannel(
            CHANNEL_NEW_REGISTRATIONS,
            context.getString(R.string.notif_channel_registrations_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notif_channel_registrations_desc)
        }

        manager.createNotificationChannel(birthdayChannel)
        manager.createNotificationChannel(registrationsChannel)
    }

    fun showBirthdayNotification(
        context: Context,
        studentId: Int,
        nombre: String,
        fechaLegible: String
    ): Boolean {
        createNotificationChannels(context)

        val title = context.getString(R.string.notif_birthday_title)
        val body = context.getString(R.string.notif_birthday_body, fechaLegible, nombre)
        val notificationId = BIRTHDAY_ID_BASE + studentId

        val notification = NotificationCompat.Builder(context, CHANNEL_BIRTHDAYS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.brand_primary))
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setGroup(GROUP_BIRTHDAYS)
            .setContentIntent(buildOpenStudentIntent(context, notificationId, nombre))
            .build()

        return notifySafely(context, notificationId, notification)
    }

    fun showNewRegistrationNotification(
        context: Context,
        studentId: Int,
        nombre: String,
        carrera: String,
        universidad: String
    ): Boolean {
        createNotificationChannels(context)

        val title = context.getString(R.string.notif_new_registration_title)
        val detail = listOf(carrera, universidad)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        val body = if (detail.isNotBlank()) {
            context.getString(R.string.notif_new_registration_body, nombre, detail)
        } else {
            nombre
        }
        val notificationId = REGISTRATION_ID_BASE + studentId

        val notification = NotificationCompat.Builder(context, CHANNEL_NEW_REGISTRATIONS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.brand_primary))
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setGroup(GROUP_NEW_REGISTRATIONS)
            .setContentIntent(buildOpenStudentIntent(context, notificationId, nombre))
            .build()

        return notifySafely(context, notificationId, notification)
    }

    private fun notifySafely(
        context: Context,
        notificationId: Int,
        notification: Notification
    ): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return false
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }

        return try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    private fun buildOpenStudentIntent(
        context: Context,
        requestCode: Int,
        studentName: String
    ): PendingIntent {
        val targetUrl = if (studentName.isNotBlank()) {
            "${BuildConfig.APP_START_URL}?q=${Uri.encode(studentName)}"
        } else {
            BuildConfig.APP_START_URL
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_TARGET_URL, targetUrl)
        }

        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
