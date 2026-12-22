package com.sonycompanion.app.di

import android.content.Context
import android.net.Uri
import com.sonycompanion.core.model.AppDispatchers
import kotlinx.coroutines.withContext

/**
 * Shared Storage Access Framework UTF-8 text I/O helpers executing on injected [AppDispatchers.io].
 */
internal object SafTextIo {

    suspend fun writeUtf8(
        context: Context,
        uri: Uri,
        text: String,
        dispatchers: AppDispatchers = AppDispatchers.default(),
    ) {
        withContext(dispatchers.io) {
            val stream = try {
                context.contentResolver.openOutputStream(uri, "wt")
            } catch (_: IllegalArgumentException) {
                context.contentResolver.openOutputStream(uri)
            } catch (_: UnsupportedOperationException) {
                context.contentResolver.openOutputStream(uri)
            } ?: error("Unable to open destination file")
            stream.use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
            }
        }
    }

    suspend fun readUtf8(
        context: Context,
        uri: Uri,
        dispatchers: AppDispatchers = AppDispatchers.default(),
    ): String = withContext(dispatchers.io) {
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: error("Unable to open selected file")
    }
}
