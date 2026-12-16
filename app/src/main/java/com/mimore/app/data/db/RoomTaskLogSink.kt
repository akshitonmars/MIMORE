package com.mimore.app.data.db

import com.mimore.app.brain.TaskLogSink
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomTaskLogSink @Inject constructor(
    private val taskLogDao: TaskLogDao,
) : TaskLogSink {

    private val idGenerator = AtomicLong(System.currentTimeMillis())
    private val activeGoals = ConcurrentHashMap<Long, String>()

    override suspend fun startTask(goal: String): Long {
        val taskId = idGenerator.incrementAndGet()
        activeGoals[taskId] = goal
        taskLogDao.insert(
            TaskLogEntity(
                taskId = taskId,
                goal = goal,
                step = 0,
                packageName = "com.mimore.app",
                thought = "Started task",
                action = "start",
                result = goal,
                provider = "Orchestrator",
                status = "RUNNING",
            ),
        )
        return taskId
    }

    override suspend fun recordStep(
        taskId: Long,
        step: Int,
        packageName: String,
        shortLabel: String,
        thought: String,
        action: String,
        result: String,
        provider: String,
    ) {
        val goal = activeGoals[taskId] ?: ""
        taskLogDao.insert(
            TaskLogEntity(
                taskId = taskId,
                goal = goal,
                step = step,
                packageName = packageName,
                shortLabel = shortLabel,
                thought = thought,
                action = action,
                result = result,
                provider = provider,
                status = "STEP",
            ),
        )
    }

    override suspend fun finishTask(taskId: Long, status: String, summary: String) {
        val goal = activeGoals.remove(taskId) ?: ""
        taskLogDao.insert(
            TaskLogEntity(
                taskId = taskId,
                goal = goal,
                step = -1,
                packageName = "com.mimore.app",
                thought = summary,
                action = "finish",
                result = summary,
                provider = "Orchestrator",
                status = status,
            ),
        )
    }
}
