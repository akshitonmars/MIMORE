package com.mimore.app.data.db

import com.mimore.app.brain.TaskLogSink
import com.mimore.app.data.auth.SessionManager
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomTaskLogSink @Inject constructor(
    private val taskLogDao: TaskLogDao,
    private val sessionManager: SessionManager,
) : TaskLogSink {

    private data class ActiveTaskMeta(val goal: String, val ownerUid: String)

    private val idGenerator = AtomicLong(System.currentTimeMillis())
    private val activeTasks = ConcurrentHashMap<Long, ActiveTaskMeta>()

    override suspend fun startTask(goal: String): Long {
        val taskId = idGenerator.incrementAndGet()
        val ownerUid = sessionManager.currentOwnerUidOrGuest()
        activeTasks[taskId] = ActiveTaskMeta(goal = goal, ownerUid = ownerUid)
        taskLogDao.insert(
            TaskLogEntity(
                ownerUid = ownerUid,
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
        val meta = activeTasks[taskId]
        val ownerUid = meta?.ownerUid ?: sessionManager.currentOwnerUidOrGuest()
        taskLogDao.insert(
            TaskLogEntity(
                ownerUid = ownerUid,
                taskId = taskId,
                goal = meta?.goal.orEmpty(),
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
        val meta = activeTasks.remove(taskId)
        val ownerUid = meta?.ownerUid ?: sessionManager.currentOwnerUidOrGuest()
        taskLogDao.insert(
            TaskLogEntity(
                ownerUid = ownerUid,
                taskId = taskId,
                goal = meta?.goal.orEmpty(),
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
