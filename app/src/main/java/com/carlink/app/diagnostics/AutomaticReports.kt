package com.carlink.app.diagnostics

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import com.carlink.app.BuildConfig
import com.carlink.app.update.ReleaseRepo
import com.carlink.app.update.Updates
import com.carlink.core.connection.Connection
import com.carlink.core.connection.SessionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Process-wide reporting lives outside Home so a drop during projection is visible. */
internal class AutomaticReports private constructor(private val app: Context) {
    private val scope = MainScope()
    // Serialize removal and enrollment, including a quick turn-off / turn-on cycle.
    private val keyIo = Dispatchers.IO.limitedParallelism(1)
    private val enrollment = Mutex()
    // A cancelled HTTP request may still finish after Android restarts the job.
    private val uploads = Mutex()
    private val scheduler = app.getSystemService(JobScheduler::class.java)
    private val outbox = ReportOutbox(app.getSharedPreferences("shiro_reports", Context.MODE_PRIVATE))
    val status = outbox.state
    private var observation: Job? = null

    /** Only an explicit tap on Enable may enroll this head unit. No issue is posted during setup. */
    suspend fun enable(token: String): ReportProblem? = enrollment.withLock {
        if (status.value.enabled) return@withLock null
        val issues = ShiroIssues()
        when (withContext(Dispatchers.IO) { issues.check(token) }) {
            ShiroIssues.Result.Ready -> Unit
            ShiroIssues.Result.NoAccess -> return@withLock ReportProblem.ACCESS
            ShiroIssues.Result.Retry -> return@withLock ReportProblem.RETRY
            else -> return@withLock ReportProblem.REJECTED
        }
        val encrypted = withContext(keyIo) {
            // A previous installation or a Keystore failure may have left an unusable key.
            ReportKey.forget()
            ReportKey.seal(token)?.takeIf { ReportKey.open(it) == token }
        } ?: return@withLock ReportProblem.STORAGE
        outbox.enable(encrypted)
        observe()
        null
    }

    fun disable() {
        outbox.disable()
        observation?.cancel()
        observation = null
        scheduler?.cancel(JOB_ID)
        scope.launch(keyIo) { ReportKey.forget() }
    }

    fun observe() {
        if (!status.value.enabled || observation?.isActive == true) return
        observation = scope.launch(Dispatchers.Main.immediate) {
            var before: SessionState? = null
            Connection.get(app).state.collect { current ->
                val previous = before
                before = current
                // Never upload a failure which was already on screen before consent.
                if (previous == null || !status.value.enabled) return@collect
                val event = FailureSummary.transition(previous, current, BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT)
                    ?: return@collect
                outbox.enqueue(event, System.currentTimeMillis())
                schedule()
            }
        }
        schedule()
    }

    fun schedule(replace: Boolean = false) {
        val wait = outbox.delay(System.currentTimeMillis()) ?: return
        try {
            if (!replace && scheduler?.getPendingJob(JOB_ID) != null) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(app, ReportUploadService::class.java))
                .setPersisted(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(wait)
                .setBackoffCriteria(15 * 60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build()
            outbox.scheduled(scheduler?.schedule(job) == JobScheduler.RESULT_SUCCESS)
        } catch (_: IllegalStateException) {
            outbox.scheduled(false)
        } catch (_: SecurityException) {
            outbox.scheduled(false)
        }
    }

    suspend fun deliver(): Boolean = withContext(Dispatchers.IO) {
        uploads.withLock {
            val delivery = outbox.take(System.currentTimeMillis()) ?: return@withLock false
            val token = ReportKey.open(delivery.credential)
            if (!isActive || !outbox.isCurrent(delivery)) return@withLock false
            val result = token?.let {
                ShiroIssues().send(it, delivery.batch, delivery.retry) { isActive && outbox.isCurrent(delivery) }
            }
            outbox.finish(delivery, result, System.currentTimeMillis())
        }
    }

    companion object {
        private const val JOB_ID = 0x5348524F
        @Volatile private var instance: AutomaticReports? = null

        fun get(context: Context): AutomaticReports? {
            if (ReleaseRepo.current != ReleaseRepo.SHIRO || BuildConfig.DEBUG || BuildConfig.FIELD_BUILD) return null
            return instance ?: synchronized(this) {
                instance ?: if (Updates.isSupported(context)) {
                    AutomaticReports(context.applicationContext).also { instance = it }
                } else null
            }
        }
    }
}

/** Android waits for connectivity and retries transient failures, including after reboot. */
class ReportUploadService : JobService() {
    private val scope = MainScope()
    private var delivery: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val reports = AutomaticReports.get(this) ?: return false
        delivery = scope.launch {
            val retry = reports.deliver()
            if (isActive) {
                jobFinished(params, retry)
                if (!retry) reports.schedule(replace = true)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        delivery?.cancel()
        return AutomaticReports.get(this)?.status?.value?.enabled == true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
