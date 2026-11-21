package com.vera.key

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AutoBackupManager {
    const val FREQUENCY_OFF = "off"
    const val FREQUENCY_DAILY = "daily"
    const val FREQUENCY_WEEKLY = "weekly"

    private const val PREFS = "auto_backup_settings"
    private const val KEY_FOLDER_URI = "folder_uri"
    private const val KEY_FREQUENCY = "frequency"
    private const val KEY_LAST_SUCCESS = "last_success"
    private const val KEY_LAST_FILE = "last_file"
    private const val KEY_LAST_ERROR = "last_error"
    private const val JOB_ID = 0x4B4559
    private const val FILE_PREFIX = "keychain-auto-"
    private const val KEEP_COUNT = 7
    private const val MIME_TYPE = "application/octet-stream"
    private const val DAY_MILLIS = 24L * 60L * 60L * 1000L

    private data class BackupDocument(val uri: Uri, val name: String)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun folderUri(context: Context): Uri? =
        prefs(context).getString(KEY_FOLDER_URI, null)?.let(Uri::parse)

    fun frequency(context: Context): String =
        prefs(context).getString(KEY_FREQUENCY, FREQUENCY_OFF) ?: FREQUENCY_OFF

    fun frequencyLabel(value: String): String = when (value) {
        FREQUENCY_DAILY -> "每天"
        FREQUENCY_WEEKLY -> "每周"
        else -> "已关闭"
    }

    fun lastSuccess(context: Context): Long = prefs(context).getLong(KEY_LAST_SUCCESS, 0L)

    fun lastFile(context: Context): String = prefs(context).getString(KEY_LAST_FILE, "").orEmpty()

    fun lastError(context: Context): String = prefs(context).getString(KEY_LAST_ERROR, "").orEmpty()

    fun configure(context: Context, folderUri: Uri, frequency: String) {
        prefs(context).edit()
            .putString(KEY_FOLDER_URI, folderUri.toString())
            .putString(KEY_FREQUENCY, frequency)
            .remove(KEY_LAST_ERROR)
            .apply()
        schedule(context, frequency)
    }

    fun setFrequency(context: Context, frequency: String) {
        if (frequency != FREQUENCY_OFF) check(folderUri(context) != null) { "请先选择备份文件夹" }
        prefs(context).edit().putString(KEY_FREQUENCY, frequency).apply()
        schedule(context, frequency)
    }

    private fun schedule(context: Context, frequency: String) {
        val appContext = context.applicationContext
        val scheduler = appContext.getSystemService(JobScheduler::class.java)
        scheduler.cancel(JOB_ID)
        if (frequency == FREQUENCY_OFF || folderUri(context) == null) {
            return
        }
        val interval = if (frequency == FREQUENCY_WEEKLY) 7L * DAY_MILLIS else DAY_MILLIS
        val job = JobInfo.Builder(JOB_ID, ComponentName(appContext, AutoBackupJobService::class.java))
            .setPersisted(true)
            .setRequiresStorageNotLow(true)
            .setPeriodic(interval)
            .build()
        check(scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS) { "无法安排自动备份任务" }
    }

    fun writeNow(context: Context): String {
        val treeUri = folderUri(context) ?: error("尚未选择备份文件夹")
        check(VaultStorage.isInitialized(context)) { "还没有可备份的数据" }
        val resolver = context.contentResolver
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri)
        )
        val timestamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val fileName = "$FILE_PREFIX$timestamp.cxb"
        val documentUri = DocumentsContract.createDocument(resolver, parentUri, MIME_TYPE, fileName)
            ?: error("无法在所选文件夹中创建备份")
        try {
            val encrypted = VaultStorage.exportEncrypted(context)
            resolver.openOutputStream(documentUri, "w")?.bufferedWriter(Charsets.UTF_8).use { writer ->
                checkNotNull(writer) { "无法写入备份文件" }
                writer.write(encrypted)
            }
        } catch (error: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, documentUri) }
            recordFailure(context, error.message ?: "未知错误")
            throw error
        }
        pruneOldBackups(context, treeUri)
        prefs(context).edit()
            .putLong(KEY_LAST_SUCCESS, System.currentTimeMillis())
            .putString(KEY_LAST_FILE, fileName)
            .remove(KEY_LAST_ERROR)
            .apply()
        return fileName
    }

    fun recordFailure(context: Context, message: String) {
        prefs(context).edit().putString(KEY_LAST_ERROR, message).apply()
    }

    private fun pruneOldBackups(context: Context, treeUri: Uri) {
        val resolver = context.contentResolver
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri)
        )
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME
        )
        val backups = mutableListOf<BackupDocument>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIndex).orEmpty()
                if (name.startsWith(FILE_PREFIX) && name.endsWith(".cxb")) {
                    backups += BackupDocument(
                        DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(idIndex)),
                        name
                    )
                }
            }
        }
        backups.sortedByDescending { it.name }.drop(KEEP_COUNT).forEach { backup ->
            runCatching { DocumentsContract.deleteDocument(resolver, backup.uri) }
        }
    }
}

class AutoBackupJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            if (AutoBackupManager.frequency(this) != AutoBackupManager.FREQUENCY_OFF &&
                AutoBackupManager.folderUri(this) != null &&
                VaultStorage.isInitialized(this)
            ) {
                runCatching { AutoBackupManager.writeNow(this) }
                    .onFailure { AutoBackupManager.recordFailure(this, it.message ?: "未知错误") }
            }
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true
}
