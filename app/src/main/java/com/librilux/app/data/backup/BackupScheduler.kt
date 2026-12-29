package com.librilux.app.data.backup

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import com.librilux.app.data.local.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Native Android [JobService] that executes periodic automatic reading-data backups
 * to the user's configured SAF backup directory with zero network usage.
 */
class ScheduledBackupJobService : JobService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        val appContext = applicationContext
        val prefs = AppPreferences(appContext)
        val dirUriStr = prefs.backupDirectoryUri.value
        val freq = prefs.backupFrequency.value

        if (freq == BackupFrequency.OFF || dirUriStr.isNullOrBlank()) {
            return false
        }

        activeJob = serviceScope.launch {
            val result = runCatching {
                BackupManager(appContext).exportBackupToDirectory(
                    directoryTreeUri = Uri.parse(dirUriStr),
                    isScheduledAutoBackup = true,
                    maxRetainedFiles = prefs.backupMaxRetainedFiles.value
                )
            }.getOrElse { err ->
                prefs.recordBackupFailure("Auto-backup failed: ${err.message ?: "Unknown error"}")
                Result.failure(err)
            }
            jobFinished(params, result.isFailure)
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        activeJob?.cancel()
        return true
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}

/**
 * Coordinates scheduling and overdue-checking for automatic `.librilux.json` backups.
 */
object BackupScheduler {

    private const val BACKUP_JOB_ID = 4301
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Synchronizes Android's [JobScheduler] with the current [AppPreferences.backupFrequency]
     * and [AppPreferences.backupDirectoryUri].
     */
    fun syncSchedule(context: Context) {
        val appContext = context.applicationContext
        val prefs = AppPreferences(appContext)
        val frequency = prefs.backupFrequency.value
        val dirUri = prefs.backupDirectoryUri.value

        val scheduler = appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return

        if (frequency == BackupFrequency.OFF || dirUri.isNullOrBlank()) {
            scheduler.cancel(BACKUP_JOB_ID)
            return
        }

        val intervalMs = frequency.intervalHours.toLong() * 3_600_000L
        val existingJob = scheduler.allPendingJobs.firstOrNull { it.id == BACKUP_JOB_ID }
        if (existingJob != null && existingJob.intervalMillis == intervalMs && existingJob.isPersisted) {
            return
        }

        val component = ComponentName(appContext, ScheduledBackupJobService::class.java)
        val jobInfo = JobInfo.Builder(BACKUP_JOB_ID, component)
            .setPeriodic(intervalMs)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
            .setPersisted(true)
            .build()

        scheduler.schedule(jobInfo)
    }

    /**
     * Checks on app startup whether an automatic scheduled backup is due and runs it
     * in the background if the configured interval has elapsed since [AppPreferences.lastAutoBackupTimestamp].
     */
    fun checkAndRunOverdueBackupIfNeeded(context: Context) {
        val appContext = context.applicationContext
        val prefs = AppPreferences(appContext)
        val frequency = prefs.backupFrequency.value
        val dirUriStr = prefs.backupDirectoryUri.value

        if (frequency == BackupFrequency.OFF || dirUriStr.isNullOrBlank()) return

        syncSchedule(appContext)

        val intervalMs = frequency.intervalHours.toLong() * 3_600_000L
        val lastAutoBackup = prefs.lastAutoBackupTimestamp.value ?: 0L
        val now = System.currentTimeMillis()

        if (now - lastAutoBackup >= intervalMs) {
            backgroundScope.launch {
                runCatching {
                    BackupManager(appContext).exportBackupToDirectory(
                        directoryTreeUri = Uri.parse(dirUriStr),
                        isScheduledAutoBackup = true,
                        maxRetainedFiles = prefs.backupMaxRetainedFiles.value
                    )
                }.onFailure { err ->
                    prefs.recordBackupFailure("Auto-backup failed: ${err.message ?: "Unknown error"}")
                }
            }
        }
    }
}
