package org.fundaciontaboada.app

import android.content.Context
import android.net.Uri
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object NotificationSyncManager {

    enum class SyncResult {
        SUCCESS,
        NOT_AUTHENTICATED,
        RETRY
    }

    private const val WORK_NAME = "fundacion_taboada_notification_sync"
    private const val BIRTHDAY_MIN_HOUR = 8
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000

    private val syncLock = Any()

    fun schedulePeriodicSync(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = PeriodicWorkRequestBuilder<NotificationSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun cancelSync(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
    }

    fun refreshAuthTokenFromWebView(context: Context, cookieHeader: String): Boolean {
        val appContext = context.applicationContext
        if (cookieHeader.isBlank()) {
            return NotificationPrefs.hasAuthToken(appContext)
        }

        val url = "${BuildConfig.APP_NOTIFICATIONS_URL}?action=issue_token"
        val response = executeGet(url, cookieHeader = cookieHeader, appToken = null)
            ?: return NotificationPrefs.hasAuthToken(appContext)

        if (response.code == HttpURLConnection.HTTP_UNAUTHORIZED) {
            val loggedOut = try {
                JSONObject(response.body).optBoolean("logged_out", false)
            } catch (_: Exception) {
                false
            }
            if (loggedOut) {
                NotificationPrefs.clearSession(appContext)
                cancelSync(appContext)
                return false
            }
            return NotificationPrefs.hasAuthToken(appContext)
        }

        if (response.code != HttpURLConnection.HTTP_OK) {
            return NotificationPrefs.hasAuthToken(appContext)
        }

        return try {
            val json = JSONObject(response.body)
            val authenticated = json.optBoolean("authenticated", false)
            val token = json.optString("token", "")
            if (authenticated && token.isNotBlank()) {
                NotificationPrefs.setAuthToken(appContext, token)
                schedulePeriodicSync(appContext)
                syncNow(appContext, isForeground = true)
                true
            } else {
                false
            }
        } catch (_: Exception) {
            NotificationPrefs.hasAuthToken(appContext)
        }
    }

    fun syncNow(context: Context, isForeground: Boolean): SyncResult = synchronized(syncLock) {
        val appContext = context.applicationContext
        val token = NotificationPrefs.getAuthToken(appContext)
            ?: return SyncResult.NOT_AUTHENTICATED

        val sinceId = NotificationPrefs.getLastSeenStudentId(appContext)
        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val query = buildString {
            append(BuildConfig.APP_NOTIFICATIONS_URL)
            append("?action=sync&today=")
            append(Uri.encode(todayIso))
            if (sinceId > 0) {
                append("&since_id=")
                append(sinceId)
            }
        }

        val response = executeGet(query, cookieHeader = null, appToken = token)
            ?: return SyncResult.RETRY

        if (response.code == HttpURLConnection.HTTP_UNAUTHORIZED) {
            NotificationPrefs.clearSession(appContext)
            cancelSync(appContext)
            return SyncResult.NOT_AUTHENTICATED
        }

        if (response.code != HttpURLConnection.HTTP_OK) {
            return SyncResult.RETRY
        }

        return try {
            val json = JSONObject(response.body)
            if (!json.optBoolean("ok", false)) {
                return SyncResult.RETRY
            }

            val latestId = json.optInt("latest_id", -1)
            val serverDate = json.optString("server_date", todayIso).ifBlank { todayIso }

            processNewStudents(appContext, sinceId, latestId, json)
            processUpcomingBirthdays(appContext, isForeground, serverDate, json)

            SyncResult.SUCCESS
        } catch (_: Exception) {
            SyncResult.RETRY
        }
    }

    private fun processNewStudents(
        context: Context,
        sinceId: Int,
        latestId: Int,
        json: JSONObject
    ) {
        if (sinceId <= 0) {
            if (latestId >= 0) {
                NotificationPrefs.setLastSeenStudentId(context, latestId)
            }
            return
        }

        var maxSeenId = sinceId
        val newStudents = json.optJSONArray("new_students")
        if (newStudents != null) {
            for (i in 0 until newStudents.length()) {
                val item = newStudents.optJSONObject(i) ?: continue
                val id = item.optInt("id", 0)
                val nombre = item.optString("nombre", "").trim()
                val carrera = item.optString("carrera", "").trim()
                val universidad = item.optString("universidad", "").trim()

                if (id > sinceId && nombre.isNotBlank()) {
                    NotificationHelper.showNewRegistrationNotification(
                        context = context,
                        studentId = id,
                        nombre = nombre,
                        carrera = carrera,
                        universidad = universidad
                    )
                    if (id > maxSeenId) {
                        maxSeenId = id
                    }
                }
            }
        }

        if (latestId > maxSeenId) {
            maxSeenId = latestId
        }
        if (maxSeenId > sinceId) {
            NotificationPrefs.setLastSeenStudentId(context, maxSeenId)
        }
    }

    private fun processUpcomingBirthdays(
        context: Context,
        isForeground: Boolean,
        serverDate: String,
        json: JSONObject
    ) {
        val currentHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (!isForeground && currentHour < BIRTHDAY_MIN_HOUR) {
            return
        }

        val birthdays = json.optJSONArray("upcoming_birthdays") ?: return
        for (i in 0 until birthdays.length()) {
            val item = birthdays.optJSONObject(i) ?: continue
            val id = item.optInt("id", 0)
            val nombre = item.optString("nombre", "").trim()
            val fechaLegible = item.optString("fecha_legible", "").trim()

            if (id <= 0 || nombre.isBlank() || fechaLegible.isBlank()) {
                continue
            }

            if (NotificationPrefs.wasBirthdayNotifiedToday(context, id, serverDate)) {
                continue
            }

            val posted = NotificationHelper.showBirthdayNotification(
                context = context,
                studentId = id,
                nombre = nombre,
                fechaLegible = fechaLegible
            )
            if (posted) {
                NotificationPrefs.markBirthdayNotifiedToday(context, id, serverDate)
            }
        }
    }

    private data class HttpResult(val code: Int, val body: String)

    private fun executeGet(
        urlString: String,
        cookieHeader: String?,
        appToken: String?
    ): HttpResult? {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(urlString)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                useCaches = false
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "FundacionTaboadaApp/${BuildConfig.VERSION_NAME}")
                if (!cookieHeader.isNullOrBlank()) {
                    setRequestProperty("Cookie", cookieHeader)
                }
                if (!appToken.isNullOrBlank()) {
                    setRequestProperty("X-App-Token", appToken)
                    setRequestProperty("Authorization", "Bearer $appToken")
                }
            }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            HttpResult(code, body)
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } finally {
            connection?.disconnect()
        }
    }
}
