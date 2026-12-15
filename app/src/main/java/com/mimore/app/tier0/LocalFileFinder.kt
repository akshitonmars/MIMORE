package com.mimore.app.tier0

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.mimore.app.data.prefs.SecurePreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class LocalPdfResult(
    val displayName: String,
    val uri: Uri,
    val modifiedEpochSec: Long,
    val sizeBytes: Long,
)

data class PdfCandidate(
    val displayName: String,
    val modifiedEpochSec: Long,
    val sizeBytes: Long,
    val uriString: String,
)

object LocalPdfScorer {

    fun selectBestMatch(candidates: List<PdfCandidate>, keyword: String): PdfCandidate? {
        if (candidates.isEmpty()) return null
        val tokens = tokenize(keyword)
        if (tokens.isEmpty()) {
            return candidates.maxByOrNull { it.modifiedEpochSec }
        }

        val scored = candidates.mapNotNull { candidate ->
            val nameLower = candidate.displayName.lowercase()
            var matchScore = 0
            for (token in tokens) {
                val stem = token.trimEnd('s')
                when {
                    nameLower.contains(token) -> matchScore += 10
                    stem.length >= 3 && nameLower.contains(stem) -> matchScore += 7
                }
            }
            if (matchScore == 0) null else matchScore to candidate
        }

        return scored
            .sortedWith(
                compareByDescending<Pair<Int, PdfCandidate>> { it.first }
                    .thenByDescending { it.second.modifiedEpochSec },
            )
            .firstOrNull()
            ?.second
    }

    private fun tokenize(input: String): List<String> {
        val stopWords = setOf("the", "me", "my", "send", "find", "pdf", "file", "document", "please", "a", "an")
        return input.lowercase()
            .split(Regex("""[^a-z0-9]+"""))
            .filter { it.length >= 2 && it !in stopWords }
    }
}

@Singleton
class LocalFileFinder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val securePreferences: SecurePreferences,
) {
    suspend fun findBestPdf(keyword: String): LocalPdfResult? = withContext(Dispatchers.IO) {
        val candidates = linkedMapOf<String, LocalPdfResult>()

        queryMediaStore(MediaStore.Downloads.EXTERNAL_CONTENT_URI, candidates)
        queryMediaStore(MediaStore.Files.getContentUri("external"), candidates)
        querySafFolderIfConfigured(candidates)
        queryPublicFoldersFallback(candidates)

        val scored = LocalPdfScorer.selectBestMatch(
            candidates = candidates.values.map {
                PdfCandidate(
                    displayName = it.displayName,
                    modifiedEpochSec = it.modifiedEpochSec,
                    sizeBytes = it.sizeBytes,
                    uriString = it.uri.toString(),
                )
            },
            keyword = keyword,
        ) ?: return@withContext null

        candidates[dedupeKey(scored.displayName, scored.sizeBytes)]
    }

    private fun queryMediaStore(
        collectionUri: Uri,
        out: MutableMap<String, LocalPdfResult>,
    ) {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE,
        )
        val selection = "${MediaStore.MediaColumns.MIME_TYPE} = ? OR ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
        val selectionArgs = arrayOf("application/pdf", "%.pdf")
        val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"

        runCatching {
            context.contentResolver.query(
                collectionUri,
                projection,
                selection,
                selectionArgs,
                sortOrder,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)

                var count = 0
                while (cursor.moveToNext() && count < 100) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: continue
                    if (!name.endsWith(".pdf", ignoreCase = true)) continue
                    val modified = cursor.getLong(dateCol)
                    val size = cursor.getLong(sizeCol)
                    val uri = ContentUris.withAppendedId(collectionUri, id)
                    val key = dedupeKey(name, size)
                    out.putIfAbsent(key, LocalPdfResult(name, uri, modified, size))
                    count++
                }
            }
        }
    }

    private fun querySafFolderIfConfigured(out: MutableMap<String, LocalPdfResult>) {
        val treeUriStr = securePreferences.getSafTreeUri() ?: return
        val treeUri = runCatching { Uri.parse(treeUriStr) }.getOrNull() ?: return
        val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return

        fun walk(doc: DocumentFile, depth: Int) {
            if (depth > 2) return
            for (child in doc.listFiles()) {
                if (child.isDirectory) {
                    walk(child, depth + 1)
                } else {
                    val name = child.name ?: continue
                    if (name.endsWith(".pdf", ignoreCase = true)) {
                        val size = child.length()
                        val modifiedSec = child.lastModified() / 1000L
                        out.putIfAbsent(
                            dedupeKey(name, size),
                            LocalPdfResult(name, child.uri, modifiedSec, size),
                        )
                    }
                }
            }
        }
        runCatching { walk(rootDoc, 0) }
    }

    private fun queryPublicFoldersFallback(out: MutableMap<String, LocalPdfResult>) {
        val dirs = listOfNotNull(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
        )
        for (dir in dirs) {
            if (!dir.exists() || !dir.canRead()) continue
            val files = dir.listFiles { file ->
                file.isFile && file.name.endsWith(".pdf", ignoreCase = true)
            } ?: continue
            for (file in files.take(100)) {
                val uri = runCatching {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                }.getOrNull() ?: continue
                val key = dedupeKey(file.name, file.length())
                out.putIfAbsent(
                    key,
                    LocalPdfResult(
                        displayName = file.name,
                        uri = uri,
                        modifiedEpochSec = file.lastModified() / 1000L,
                        sizeBytes = file.length(),
                    ),
                )
            }
        }
    }

    private fun dedupeKey(name: String, sizeBytes: Long): String = "${name.lowercase()}:$sizeBytes"
}
