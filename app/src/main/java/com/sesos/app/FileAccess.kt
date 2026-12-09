package com.sesos.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/** Turns saved-file URIs into ones other apps may read. */
object FileAccess {
    fun shareable(ctx: Context, uri: Uri): Uri {
        if (uri.scheme != "file") return uri
        val path = uri.path ?: return uri
        return FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", File(path))
    }

    fun viewIntent(ctx: Context, uri: Uri, mime: String?): Intent {
        val u = shareable(ctx, uri)
        return Intent(Intent.ACTION_VIEW).setDataAndType(u, mime ?: "*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            .apply { clipData = ClipData.newRawUri(null, u) }
    }

    fun shareChooser(ctx: Context, uri: Uri, mime: String?): Intent {
        val u = shareable(ctx, uri)
        val send = Intent(Intent.ACTION_SEND).setType(mime ?: "*/*")
            .putExtra(Intent.EXTRA_STREAM, u)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .apply { clipData = ClipData.newRawUri(null, u) }
        return Intent.createChooser(send, null)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
