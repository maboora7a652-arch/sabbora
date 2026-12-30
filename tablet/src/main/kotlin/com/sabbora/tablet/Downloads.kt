package com.sabbora.tablet

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException

/** Puts a PDF where the tablet's file apps show it. Returns the name it got, which is new if the name was taken. */
fun saveToDownloads(context: Context, name: String, bytes: ByteArray): String {
    if (Build.VERSION.SDK_INT < 29) {
        // Older systems would ask for a permission. This folder is free to use.
        val folder = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: throw IOException("no storage")
        File(folder, name).writeBytes(bytes)
        return name
    }
    val store = context.contentResolver
    val about = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, name)
        put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
    }
    val uri = store.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, about) ?: throw IOException("cannot save")
    try {
        (store.openOutputStream(uri) ?: throw IOException("cannot save")).use { it.write(bytes) }
    } catch (e: IOException) {
        store.delete(uri, null, null)
        throw e
    }
    return store.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: name
}
