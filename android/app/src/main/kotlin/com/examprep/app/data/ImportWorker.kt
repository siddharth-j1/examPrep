package com.examprep.app.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.examprep.app.MainActivity
import com.examprep.app.R
import com.examprep.app.container
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * Reads queued PDFs in the background, with a progress notification so Android keeps it running
 * when the screen is off. WorkManager remembers the job: if the phone kills the app midway, the
 * job runs again later and the queue (kept in the database) carries on where it stopped.
 */
class ImportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = coroutineScope {
        val repo = applicationContext.container.repository
        // Not allowed when started from the background on newer Android: then it runs as normal
        // background work (and resumes later if it's stopped).
        try { setForeground(info(null)) } catch (e: Exception) { Log.w(TAG, "Running without a notification", e) }
        val updates = launch {
            repo.queueStatus.filterNotNull().conflate().collect { status ->
                try { setForeground(info(status)) } catch (_: Exception) { }
                delay(1_000) // at most one notification update a second
            }
        }
        repo.processQueue()
        updates.cancel()
        Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = info(null)

    private fun info(status: ExamRepository.QueueStatus?): ForegroundInfo {
        val context = applicationContext
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Reading PDFs", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify_reading)
            .setContentTitle(if (status == null || status.total <= 1) "Reading your PDF" else "Reading PDFs · ${status.index} of ${status.total}")
            .setContentText(status?.let { s -> s.name + if (s.pages > 0) " · page ${s.page} of ${s.pages}" else "" } ?: "Getting ready…")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setProgress(status?.pages ?: 0, status?.page ?: 0, status == null || status.pages == 0)
        val n = builder.build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(ID, n)
    }

    companion object {
        private const val TAG = "ExamPrepImport"
        private const val CHANNEL = "imports"
        private const val ID = 41

        /** Makes sure the queue is being worked on (a new job is chained after a running one). */
        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<ImportWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("pdf-imports", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
