package com.example.cfipbench.core

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** 后台定时跑批；失败重试 2 次。WorkManager 负责开机后自动恢复调度。 */
class BenchWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val token = TokenStore.get(applicationContext)
        if (token.isEmpty()) return Result.failure()
        return try {
            BenchRunner.run(applicationContext, token)
            Result.success()
        } catch (_: Exception) {
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }
}
