package uk.purrspective.drive

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Syncs while the app is open. What didn't go up before it quit goes up the next time it opens. */
class TimerSchedule(private val sync: suspend () -> Unit) : SyncSchedule {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var next: Job? = null
    private var regular: Job? = null

    @Synchronized
    override fun soon() {
        next?.cancel()
        next = scope.launch {
            delay(5_000)
            sync()
        }
    }

    @Synchronized
    override fun keepGoing() {
        if (regular?.isActive == true) return
        regular = scope.launch {
            while (true) {
                delay(30 * 60_000)
                sync()
            }
        }
    }

    @Synchronized
    override fun stop() {
        next?.cancel()
        regular?.cancel()
    }
}
