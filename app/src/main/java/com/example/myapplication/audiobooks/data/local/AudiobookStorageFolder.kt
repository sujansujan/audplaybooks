package com.example.myapplication.audiobooks.data.local

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import com.example.myapplication.audiobooks.torrent.TorrentFiles
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages the user-selected local download & cache folder so downloaded audiobooks (both BitTorrent
 * and HTTP) are stored in standard playable folders accessible by any other audiobook/file app.
 */
class AudiobookStorageFolder(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _folderPath = MutableStateFlow(currentRoot().absolutePath)
    val folderPath: StateFlow<String> = _folderPath.asStateFlow()

    private val _isSharedAccessible = MutableStateFlow(computeSharedAccessible())
    val isSharedAccessible: StateFlow<Boolean> = _isSharedAccessible.asStateFlow()

    fun hasAllFilesAccess(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

    fun defaultRoot(): File {
        val dir = if (hasAllFilesAccess()) {
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_AUDIOBOOKS), "AudPlayBooks")
        } else {
            File(context.getExternalFilesDir(Environment.DIRECTORY_AUDIOBOOKS) ?: context.filesDir, "AudPlayBooks")
        }
        dir.mkdirs()
        return dir
    }

    fun currentRoot(): File {
        val saved = prefs.getString(KEY_FOLDER_PATH, null)?.trim()?.takeIf { it.isNotEmpty() }
        if (saved != null) {
            val custom = File(saved)
            if ((custom.exists() || custom.mkdirs()) && custom.isDirectory && custom.canWrite()) {
                return custom
            }
        }
        return defaultRoot()
    }

    fun setCustomFolder(dir: File): Boolean {
        if (!dir.exists() && !dir.mkdirs()) return false
        if (!dir.isDirectory || !dir.canWrite()) return false
        prefs.edit().putString(KEY_FOLDER_PATH, dir.absolutePath).apply()
        refreshState()
        return true
    }

    fun resetToDefault() {
        prefs.edit().remove(KEY_FOLDER_PATH).apply()
        refreshState()
    }

    fun refreshState() {
        val root = currentRoot()
        _folderPath.value = root.absolutePath
        _isSharedAccessible.value = computeSharedAccessible()
    }

    fun resolveTreeUriToFile(treeUri: Uri): File? {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
        val path = parseTreeDocumentIdToPath(docId, Environment.getExternalStorageDirectory().absolutePath)
            ?: return null
        return File(path)
    }

    fun bookDir(title: String, fallbackKey: String): File {
        val dir = File(currentRoot(), sanitizeFolderName(title, fallbackKey))
        dir.mkdirs()
        return dir
    }

    fun storageBytes(): Long =
        currentRoot().walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun notifyMediaScanner(dirOrFile: File) {
        val paths = if (dirOrFile.isFile) {
            listOf(dirOrFile.absolutePath)
        } else {
            dirOrFile.walkTopDown()
                .filter { it.isFile && TorrentFiles.isAudio(it.name) }
                .map { it.absolutePath }
                .toList()
        }
        if (paths.isEmpty()) return
        runCatching {
            MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null)
        }
    }

    private fun computeSharedAccessible(): Boolean {
        val rootPath = currentRoot().absolutePath
        val primaryRoot = Environment.getExternalStorageDirectory().absolutePath
        val appScopedPrefix = "/Android/data/${context.packageName}"
        return hasAllFilesAccess() && rootPath.startsWith(primaryRoot) && !rootPath.contains(appScopedPrefix)
    }

    companion object {
        private const val PREFS_NAME = "audplaybooks_storage"
        private const val KEY_FOLDER_PATH = "custom_folder_path"

        fun parseTreeDocumentIdToPath(
            docId: String,
            primaryRoot: String = "/storage/emulated/0",
        ): String? {
            if (docId.startsWith("raw:")) {
                return docId.removePrefix("raw:").takeIf { it.startsWith("/") }
            }
            val sep = docId.indexOf(':')
            if (sep < 0) return null
            val volume = docId.substring(0, sep)
            val relative = docId.substring(sep + 1).trimStart('/')
            val base = when {
                volume.equals("primary", ignoreCase = true) -> primaryRoot.trimEnd('/')
                volume.isNotEmpty() -> "/storage/$volume"
                else -> return null
            }
            return if (relative.isEmpty()) base else "$base/$relative"
        }

        fun sanitizeFolderName(raw: String, fallback: String = "Audiobook"): String {
            val cleaned = raw
                .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
                .trim('.')
                .take(80)
                .trim()
            return cleaned.ifEmpty {
                fallback
                    .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_")
                    .trim()
                    .ifEmpty { "Audiobook" }
            }
        }
    }
}
