package com.mimore.app.debug

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import com.mimore.app.data.auth.AvatarUtils
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.perception.PiiRedactor
import com.mimore.app.perception.ScreenDiffGuard
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class VisualTraceStep(
    val step: Int,
    val packageName: String,
    val perceptionMode: String,
    val somJpegBytes: ByteArray?,
    val tapXNorm: Float?,
    val tapYNorm: Float?,
    val dHashBefore: Long?,
    val dHashAfter: Long?,
    val nodesCount: Int,
    val clickableCount: Int = 0,
    val ocrCount: Int,
    val prunedXml: String = "",
    val rawModelJson: String,
    val providerAttempts: String = "",
    val actionSummary: String,
    val captureMs: Long,
    val ocrMs: Long,
    val networkMs: Long,
    val llmMs: Long = 0L,
    val execMs: Long,
)

/**
 * Self-contained Visual HTML Flight Recorder isolated strictly per account uid.
 * When toggled ON in Settings -> Server & Engine ("Save visual trace (HTML)"),
 * dumps each completed/failed run to a user-scoped folder (`/Download/mimore_traces/<uid>/`
 * or `filesDir/users/<uid>/mimore_traces/`).
 */
@Singleton
class TraceRecorder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val piiRedactor: PiiRedactor,
    private val sessionManager: SessionManager,
) {
    private val stepsByTask = LinkedHashMap<Long, MutableList<VisualTraceStep>>()
    private val ownerByTask = LinkedHashMap<Long, String>()

    @Synchronized
    fun startTask(taskId: Long) {
        stepsByTask[taskId] = mutableListOf()
        ownerByTask[taskId] = sessionManager.currentOwnerUidOrGuest()
    }

    @Synchronized
    fun recordStep(taskId: Long, step: VisualTraceStep) {
        val list = stepsByTask.getOrPut(taskId) { mutableListOf() }
        if (list.size < MAX_STEPS_PER_TRACE) {
            list += step
        }
    }

    suspend fun flushHtml(
        taskId: Long,
        goal: String,
        outcome: String,
        mode: String = "",
        totalTimeMs: Long = 0L,
        failoverChain: String = "",
    ): String? = withContext(Dispatchers.IO) {
        val (steps, ownerUid) = synchronized(this@TraceRecorder) {
            val captured = stepsByTask.remove(taskId)?.toList().orEmpty()
            val owner = ownerByTask.remove(taskId) ?: sessionManager.currentOwnerUidOrGuest()
            captured to owner
        }
        if (steps.isEmpty()) return@withContext null
        val html = renderHtml(
            taskId = taskId,
            goal = piiRedactor.redactText(goal),
            outcome = outcome,
            mode = mode,
            totalTimeMs = totalTimeMs,
            failoverChain = piiRedactor.redactText(failoverChain),
            steps = steps,
        )
        writeTraceFile(taskId, ownerUid, html)
    }

    fun discard(taskId: Long) {
        synchronized(this) {
            stepsByTask.remove(taskId)
            ownerByTask.remove(taskId)
        }
    }

    fun clearInMemoryBuffers() {
        synchronized(this) {
            stepsByTask.clear()
            ownerByTask.clear()
        }
    }

    private fun renderHtml(
        taskId: Long,
        goal: String,
        outcome: String,
        mode: String,
        totalTimeMs: Long,
        failoverChain: String,
        steps: List<VisualTraceStep>,
    ): String {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        return buildString {
            appendLine("<!doctype html><html><head><meta charset=\"utf-8\">")
            appendLine("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
            appendLine("<title>Mimore Trace #${taskId % 10000}</title>")
            appendLine("<style>")
            appendLine("body{font-family:system-ui,-apple-system,sans-serif;background:#191815;color:#f5f2eb;margin:0;padding:16px}")
            appendLine("h1{font-size:20px;margin:0 0 6px} .meta{color:#bdb8ac;font-size:13px;margin-bottom:16px}")
            appendLine(".card{background:#24221e;border:1px solid #3a362e;border-radius:12px;padding:12px;margin-bottom:16px}")
            appendLine(".head{font-weight:600;margin-bottom:8px;font-size:14px}")
            appendLine(".stage{position:relative;display:inline-block;max-width:360px;width:100%;border-radius:8px;overflow:hidden;border:1px solid #444}")
            appendLine(".stage img{display:block;width:100%;height:auto}")
            appendLine(".xhair{position:absolute;top:0;left:0;width:100%;height:100%;pointer-events:none}")
            appendLine("pre{background:#151412;border:1px solid #333;border-radius:8px;padding:8px;font-size:11px;overflow:auto;white-space:pre-wrap;word-break:break-word;margin:8px 0 0}")
            appendLine(".grid{display:flex;gap:12px;flex-wrap:wrap;align-items:flex-start}")
            appendLine(".info{flex:1;min-width:220px;font-size:12px;color:#d6d2c7}")
            appendLine(".pill{display:inline-block;background:#33302a;border-radius:6px;padding:2px 6px;margin:2px 4px 2px 0;font-size:11px}")
            appendLine("</style></head><body>")
            appendLine("<h1>Mimore Visual Trace #${taskId % 10000}</h1>")
            appendLine("<div class=\"meta\">Time: ${escapeHtml(ts)} &middot; Outcome: <b>${escapeHtml(outcome)}</b> &middot; Mode: <b>${escapeHtml(mode.ifBlank { "AUTO" })}</b> &middot; Steps: <b>${steps.size}</b> &middot; Total: <b>${totalTimeMs}ms</b>")
            if (failoverChain.isNotBlank()) {
                appendLine("<br>Failover: ${escapeHtml(failoverChain)}")
            }
            appendLine("<br>Goal: ${escapeHtml(goal)}</div>")
            for (s in steps) {
                val hamming = if (s.dHashBefore != null && s.dHashAfter != null) {
                    ScreenDiffGuard.hammingDistance(s.dHashBefore, s.dHashAfter).toString()
                } else {
                    "n/a"
                }
                val hashBeforeHex = s.dHashBefore?.let(ScreenDiffGuard::formatHex) ?: "n/a"
                val hashAfterHex = s.dHashAfter?.let(ScreenDiffGuard::formatHex) ?: "n/a"
                appendLine("<div class=\"card\">")
                appendLine("<div class=\"head\">Step ${s.step} &middot; ${escapeHtml(s.perceptionMode)} &middot; ${escapeHtml(s.packageName)}</div>")
                appendLine("<div class=\"grid\">")
                if (s.somJpegBytes != null && s.somJpegBytes.isNotEmpty()) {
                    val b64 = Base64.encodeToString(s.somJpegBytes, Base64.NO_WRAP)
                    appendLine("<div class=\"stage\">")
                    appendLine("<img src=\"data:image/jpeg;base64,$b64\" alt=\"Step ${s.step}\">")
                    if (s.tapXNorm != null && s.tapYNorm != null) {
                        val px = (s.tapXNorm.coerceIn(0f, 1f) * 100f)
                        val py = (s.tapYNorm.coerceIn(0f, 1f) * 100f)
                        appendLine("<svg class=\"xhair\" viewBox=\"0 0 100 100\" preserveAspectRatio=\"none\">")
                        appendLine("<line x1=\"$px\" y1=\"0\" x2=\"$px\" y2=\"100\" stroke=\"#ff3b30\" stroke-width=\"0.6\" opacity=\"0.85\"/>")
                        appendLine("<line x1=\"0\" y1=\"$py\" x2=\"100\" y2=\"$py\" stroke=\"#ff3b30\" stroke-width=\"0.6\" opacity=\"0.85\"/>")
                        appendLine("<circle cx=\"$px\" cy=\"$py\" r=\"2.6\" fill=\"none\" stroke=\"#ff3b30\" stroke-width=\"0.9\"/>")
                        appendLine("</svg>")
                    }
                    appendLine("</div>")
                }
                appendLine("<div class=\"info\">")
                appendLine("<div><span class=\"pill\">nodes=${s.nodesCount}</span><span class=\"pill\">clickable=${s.clickableCount}</span><span class=\"pill\">ocr=${s.ocrCount}</span><span class=\"pill\">dHash &Delta;=$hamming</span></div>")
                appendLine("<div><span class=\"pill\">capture=${s.captureMs}ms</span><span class=\"pill\">ocr=${s.ocrMs}ms</span><span class=\"pill\">network=${s.networkMs}ms</span><span class=\"pill\">llm=${s.llmMs}ms</span><span class=\"pill\">exec=${s.execMs}ms</span></div>")
                if (s.providerAttempts.isNotBlank()) {
                    appendLine("<div style=\"margin-top:6px\"><b>Providers:</b> ${escapeHtml(piiRedactor.redactText(s.providerAttempts))}</div>")
                }
                appendLine("<div style=\"margin-top:6px\"><b>dHash:</b> $hashBeforeHex &rarr; $hashAfterHex</div>")
                if (s.tapXNorm != null && s.tapYNorm != null) {
                    appendLine("<div><b>Tap:</b> (${"%.1f".format(Locale.US, s.tapXNorm * 100)}%, ${"%.1f".format(Locale.US, s.tapYNorm * 100)}%)</div>")
                }
                appendLine("<div style=\"margin-top:6px\"><b>Action:</b> ${escapeHtml(piiRedactor.redactText(s.actionSummary))}</div>")
                appendLine("<pre>${escapeHtml(piiRedactor.redactText(s.rawModelJson))}</pre>")
                if (s.prunedXml.isNotBlank()) {
                    appendLine("<details style=\"margin-top:6px\"><summary>Pruned XML</summary><pre>${escapeHtml(piiRedactor.redactText(s.prunedXml))}</pre></details>")
                }
                appendLine("</div></div></div>")
            }
            appendLine("</body></html>")
        }
    }

    private fun writeTraceFile(taskId: Long, ownerUid: String, html: String): String? {
        val userFolder = AvatarUtils.sanitizePathSegment(ownerUid)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "trace_${stamp}_${taskId}.html"
        val bytes = html.toByteArray(Charsets.UTF_8)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val savedViaMediaStore = runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/html")
                    put(
                        MediaStore.Downloads.RELATIVE_PATH,
                        "${Environment.DIRECTORY_DOWNLOADS}/mimore_traces/$userFolder",
                    )
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return@runCatching null
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                "Download/mimore_traces/$userFolder/$fileName"
            }.getOrNull()
            if (savedViaMediaStore != null) return savedViaMediaStore
        }
        return runCatching {
            val dir = File(context.filesDir, "users/$userFolder/mimore_traces")
            if (!dir.exists()) dir.mkdirs()
            val out = File(dir, fileName)
            out.writeBytes(bytes)
            out.absolutePath
        }.getOrNull()
    }

    private fun escapeHtml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    companion object {
        private const val MAX_STEPS_PER_TRACE = 30
    }
}
