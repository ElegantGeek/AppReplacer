package com.elegantgeek.appreplacer

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/**
 * 只读的更新包提供器：把 filesDir/updates 下已校验的 APK 授权给系统安装器。
 * 不暴露目录列表，不接受写入/查询，文件名必须是 update-*.apk。
 */
class UpdateFileProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("更新包只读")
        val name = uri.lastPathSegment ?: throw FileNotFoundException("缺少文件名")
        if (name != File(name).name || !name.matches(Regex("update-[0-9A-Za-z._-]+\\.apk"))) {
            throw SecurityException("非法更新包名")
        }
        val context = context ?: throw FileNotFoundException("提供器未初始化")
        val dir = File(context.filesDir, "updates").canonicalFile
        val file = File(dir, name).canonicalFile
        if (file.parentFile != dir || !file.exists()) throw FileNotFoundException(name)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = throw UnsupportedOperationException("更新包提供器不提供查询")

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("更新包提供器只读")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("更新包提供器只读")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = throw UnsupportedOperationException("更新包提供器只读")
}
