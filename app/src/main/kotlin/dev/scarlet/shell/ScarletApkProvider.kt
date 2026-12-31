package dev.scarlet.shell

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Zero-dependency read-only ContentProvider that strictly serves ONLY
 * `cacheDir/updates/scarlet-update.apk` to Android's PackageInstaller.
 */
class ScarletApkProvider : ContentProvider() {

    companion object {
        const val UPDATE_DIR_NAME = "updates"
        const val UPDATE_FILE_NAME = "scarlet-update.apk"
        const val APK_MIME = "application/vnd.android.package-archive"
    }

    override fun onCreate(): Boolean = true

    private fun resolveApkFile(uri: Uri): File {
        val ctx = context ?: throw FileNotFoundException("Provider context unavailable")
        val segments = uri.pathSegments
        if (segments.size != 1 || segments[0] != UPDATE_FILE_NAME) {
            throw SecurityException("Refusing to serve unauthorized URI: $uri")
        }
        val updatesDir = File(ctx.cacheDir, UPDATE_DIR_NAME)
        val file = File(updatesDir, UPDATE_FILE_NAME)
        val canonicalDir = updatesDir.canonicalPath
        val canonicalFile = file.canonicalPath
        if (!canonicalFile.startsWith("$canonicalDir${File.separator}")) {
            throw SecurityException("Path traversal blocked")
        }
        if (!file.exists() || !file.isFile || file.length() <= 0L) {
            throw FileNotFoundException("Update APK missing or empty")
        }
        return file
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val file = resolveApkFile(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        val row = Array<Any?>(cols.size) { i ->
            when (cols[i]) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun getType(uri: Uri): String {
        resolveApkFile(uri)
        return APK_MIME
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") {
            throw SecurityException("Read-only provider (rejected mode=$mode)")
        }
        val file = resolveApkFile(uri)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("Read-only provider")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Read-only provider")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = throw UnsupportedOperationException("Read-only provider")
}
