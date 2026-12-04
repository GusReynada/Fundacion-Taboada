package org.fundaciontaboada.app

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

object NotificationPrefs {

    private const val PREFS_NAME = "fundacion_taboada_notifications"
    private const val KEY_AUTH_TOKEN = "auth_token"
    private const val KEY_LAST_SEEN_ID = "last_seen_student_id"
    private const val KEY_BIRTHDAY_NOTIFIED = "notified_birthdays"
    private const val KEY_PERMISSION_PROMPTED = "notification_permission_prompted"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getAuthToken(context: Context): String? =
        prefs(context).getString(KEY_AUTH_TOKEN, null)?.takeIf { it.isNotBlank() }

    fun hasAuthToken(context: Context): Boolean = getAuthToken(context) != null

    fun setAuthToken(context: Context, token: String) {
        prefs(context).edit {
            putString(KEY_AUTH_TOKEN, token)
        }
    }

    fun getLastSeenStudentId(context: Context): Int =
        prefs(context).getInt(KEY_LAST_SEEN_ID, -1)

    fun setLastSeenStudentId(context: Context, id: Int) {
        prefs(context).edit {
            putInt(KEY_LAST_SEEN_ID, id)
        }
    }

    fun wasBirthdayNotifiedToday(context: Context, studentId: Int, dateIso: String): Boolean {
        val entries = prefs(context).getStringSet(KEY_BIRTHDAY_NOTIFIED, emptySet()).orEmpty()
        return entries.contains(birthdayKey(studentId, dateIso))
    }

    fun markBirthdayNotifiedToday(context: Context, studentId: Int, dateIso: String) {
        val p = prefs(context)
        val prefix = "$dateIso:"
        val updated = p.getStringSet(KEY_BIRTHDAY_NOTIFIED, emptySet())
            .orEmpty()
            .filter { it.startsWith(prefix) }
            .toMutableSet()
        updated.add(birthdayKey(studentId, dateIso))

        p.edit {
            putStringSet(KEY_BIRTHDAY_NOTIFIED, updated)
        }
    }

    fun wasPermissionPrompted(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PERMISSION_PROMPTED, false)

    fun markPermissionPrompted(context: Context) {
        prefs(context).edit {
            putBoolean(KEY_PERMISSION_PROMPTED, true)
        }
    }

    fun clearSession(context: Context) {
        prefs(context).edit {
            remove(KEY_AUTH_TOKEN)
            remove(KEY_LAST_SEEN_ID)
        }
    }

    private fun birthdayKey(studentId: Int, dateIso: String): String = "$dateIso:$studentId"
}
