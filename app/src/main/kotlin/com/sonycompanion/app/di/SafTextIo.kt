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
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
            } ?: error("Unable to open destination file")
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
