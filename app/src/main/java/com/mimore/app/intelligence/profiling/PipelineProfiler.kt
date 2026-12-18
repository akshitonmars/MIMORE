package com.mimore.app.intelligence.profiling

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

data class StageStats(
    val calls: Int,
    val totalNanos: Long,
) {
    val totalMs: Double get() = totalNanos / 1_000_000.0
    val avgMs: Double get() = if (calls > 0) totalMs / calls else 0.0
}

data class PipelineBenchmarkSnapshot(
    val stages: Map<String, StageStats>,
    val aiRequestCount: Int,
    val estimatedPromptCharsTotal: Int,
    val estimatedPromptTokensTotal: Int,
    val cacheHits: Int,
    val cacheMisses: Int,
    val dbQueries: Int,
    val fastPathHits: Int,
    val timeToFirstActionMs: Double,
    val totalTaskTimeMs: Double,
)

/**
 * Lightweight nanosecond-precision profiler for Mimore's perception, retrieval,
 * planning, action execution, verification, and learning stages.
 */
@Singleton
class PipelineProfiler @Inject constructor() {

    private class MutableCounter {
        val calls = AtomicInteger(0)
        val nanos = AtomicLong(0L)
    }

    private val stageCounters = ConcurrentHashMap<String, MutableCounter>()
    private val aiRequests = AtomicInteger(0)
    private val promptChars = AtomicInteger(0)
    private val cacheHits = AtomicInteger(0)
    private val cacheMisses = AtomicInteger(0)
    private val dbQueries = AtomicInteger(0)
    private val fastPathHits = AtomicInteger(0)

    @Volatile
    private var taskStartNs: Long = 0L

    @Volatile
    private var firstActionNs: Long = 0L

    @Volatile
    private var taskEndNs: Long = 0L

    fun reset() {
        stageCounters.clear()
        aiRequests.set(0)
        promptChars.set(0)
        cacheHits.set(0)
        cacheMisses.set(0)
        dbQueries.set(0)
        fastPathHits.set(0)
        taskStartNs = System.nanoTime()
        firstActionNs = 0L
        taskEndNs = 0L
    }

    fun markTaskFinished() {
        taskEndNs = System.nanoTime()
    }

    fun markFirstAction() {
        if (firstActionNs == 0L) {
            firstActionNs = System.nanoTime()
        }
    }

    fun recordAiRequest(estimatedChars: Int) {
        aiRequests.incrementAndGet()
        promptChars.addAndGet(estimatedChars)
    }

    fun recordCacheHit() {
        cacheHits.incrementAndGet()
    }

    fun recordCacheMiss() {
        cacheMisses.incrementAndGet()
    }

    fun recordDbQuery() {
        dbQueries.incrementAndGet()
    }

    fun recordFastPathHit() {
        fastPathHits.incrementAndGet()
    }

    inline fun <T> trace(stage: String, block: () -> T): T {
        val start = System.nanoTime()
        try {
            return block()
        } finally {
            recordStage(stage, System.nanoTime() - start)
        }
    }

    fun recordStage(stage: String, elapsedNanos: Long) {
        val counter = stageCounters.getOrPut(stage) { MutableCounter() }
        counter.calls.incrementAndGet()
        counter.nanos.addAndGet(elapsedNanos)
    }

    fun snapshot(): PipelineBenchmarkSnapshot {
        val endNs = if (taskEndNs > 0L) taskEndNs else System.nanoTime()
        val ttfaMs = if (firstActionNs > 0L && taskStartNs > 0L) {
            (firstActionNs - taskStartNs) / 1_000_000.0
        } else {
            0.0
        }
        val totalMs = if (taskStartNs > 0L) (endNs - taskStartNs) / 1_000_000.0 else 0.0
        val chars = promptChars.get()
        return PipelineBenchmarkSnapshot(
            stages = stageCounters.mapValues { (_, v) -> StageStats(v.calls.get(), v.nanos.get()) },
            aiRequestCount = aiRequests.get(),
            estimatedPromptCharsTotal = chars,
            estimatedPromptTokensTotal = (chars + 3) / 4,
            cacheHits = cacheHits.get(),
            cacheMisses = cacheMisses.get(),
            dbQueries = dbQueries.get(),
            fastPathHits = fastPathHits.get(),
            timeToFirstActionMs = ttfaMs,
            totalTaskTimeMs = totalMs,
        )
    }
}
