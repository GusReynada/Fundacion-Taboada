package org.fundaciontaboada.app

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

class NotificationSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : Worker(appContext, workerParams) {

    override fun doWork(): Result {
        return when (NotificationSyncManager.syncNow(applicationContext, isForeground = false)) {
            NotificationSyncManager.SyncResult.SUCCESS,
            NotificationSyncManager.SyncResult.NOT_AUTHENTICATED -> Result.success()
            NotificationSyncManager.SyncResult.RETRY -> Result.retry()
        }
    }
}
