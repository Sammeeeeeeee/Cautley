package app.cautley

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** A [Hunch] that goes on learning from this phone. What it came with stays, to be compared with and to fall back on. */
class Wits(private val context: Context, private val born: Int, name: String) {
    private val file = File(context.filesDir, "$name.own")
    private val first by lazy { Hunch(ByteBuffer.wrap(context.resources.openRawResource(born).use { it.readBytes() })) }
    @Volatile private var own: Hunch? = null
    val now get() = own ?: (read() ?: first).also { own = it }

    /** What it has learnt only goes with what it came with, and an update can bring another. */
    private fun read() = runCatching {
        ByteBuffer.wrap(file.readBytes()).run { if (int == first.numbers().contentHashCode()) Hunch(this) else null }
    }.getOrNull()

    /** Goes over the [past] once more. The last part of it only serves to tell whether that was any use: if not, it all stays as it was. */
    suspend fun learn(past: List<Moment>, asked: (Moment) -> Map<String, Long> = { emptyMap() }) = withContext(Dispatchers.Default) {
        val places = past.indices.filter { past[it].home }.drop(10)
        if (places.size < ENOUGH) return@withContext false
        val job = currentCoroutineContext()
        val last = places.takeLast((places.size / 5).coerceAtMost(200))
        val before = now
        val new = before.taught(first, past, places.dropLast(last.size).takeLast(1500), 40, Random(past.last().at), asked) { job.ensureActive() }
        val best = listOf(before, first, new).minBy {
            job.ensureActive()
            it.regret(past, last, asked)
        }
        if (best === before) return@withContext false
        if (best === first) file.delete() else {
            val numbers = best.numbers()
            val bytes = ByteBuffer.allocate(4 + 4 * numbers.size).putInt(first.numbers().contentHashCode()).also { numbers.forEach(it::putFloat) }
            val next = File(file.path + ".new")
            next.writeBytes(bytes.array())
            next.renameTo(file)
        }
        own = best
        true
    }

    private companion object {
        const val ENOUGH = 100
    }
}

/** Once a day, while the phone charges and lies still, what the dock and the pills go by learns from what has happened since. */
class Night : JobService() {
    private var job: Job? = null

    override fun onStartJob(it: JobParameters): Boolean {
        job = cautley.work.launch {
            if (cautley.choices.suggests) cautley.hunch.learn(Habits(this@Night).all())
            if (cautley.choices.errands) cautley.errands.study()
            jobFinished(it, false)
        }
        return true
    }

    override fun onStopJob(it: JobParameters): Boolean {
        job?.cancel()
        return true
    }

    companion object {
        /** Only as long as there is something to learn for. */
        fun plan(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            val wanted = context.cautley.choices.run { suggests || errands }
            if (wanted == (jobs.getPendingJob(ID) != null)) return
            if (!wanted) return jobs.cancel(ID)
            jobs.schedule(
                JobInfo.Builder(ID, ComponentName(context, Night::class.java)).setPeriodic(TimeUnit.DAYS.toMillis(1))
                    .setRequiresCharging(true).setRequiresDeviceIdle(true).build(),
            )
        }

        private const val ID = 1
    }
}
