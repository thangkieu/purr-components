package uk.purrspective.drive

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Syncs while the app is closed, and saves the weekly backup if the app wants that. Each app makes its own small class from this one, because Android starts it by name:
 * once an app is out, don't rename or move that class.
 */
abstract class DriveSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    /** The app's one [PurrDrive]. */
    abstract fun drive(): PurrDrive

    override suspend fun doWork(): Result {
        val problem = drive().whileClosed(regular = ONCE !in tags)
        return if (problem != null && ONCE in tags && runAttemptCount < 4) Result.retry() else Result.success()
    }
}

private const val ONCE = "sync-soon"
private const val REGULAR = "sync-regular"

/** Shortly after a change, and about every half hour to pick up the other devices' changes, also while the app is closed. */
class WorkSchedule(context: Context, private val worker: Class<out DriveSyncWorker>) : SyncSchedule {
    private val context = context.applicationContext
    private val work get() = WorkManager.getInstance(context)
    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    override fun soon() {
        val once = OneTimeWorkRequest.Builder(worker).addTag(ONCE).setConstraints(online).setInitialDelay(5, TimeUnit.SECONDS).build()
        work.enqueueUniqueWork(ONCE, ExistingWorkPolicy.REPLACE, once)
    }

    override fun keepGoing() {
        val regular = PeriodicWorkRequest.Builder(worker, 30, TimeUnit.MINUTES).setConstraints(online).build()
        work.enqueueUniquePeriodicWork(REGULAR, ExistingPeriodicWorkPolicy.KEEP, regular)
    }

    override fun stop() {
        work.cancelUniqueWork(ONCE)
        work.cancelUniqueWork(REGULAR)
    }
}
