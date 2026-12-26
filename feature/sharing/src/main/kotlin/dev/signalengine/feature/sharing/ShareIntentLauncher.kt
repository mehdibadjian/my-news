package dev.signalengine.feature.sharing

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

object ShareIntentLauncher {

    fun copyToClipboard(
        context: Context,
        label: String,
        text: String,
    ) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    fun shareText(
        context: Context,
        text: String,
        subject: String = "Tech & OSS Signal Digest",
    ) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(sendIntent, subject).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        launchSafely(context, chooser)
    }

    fun sharePngFile(
        context: Context,
        file: File,
        authority: String = "${context.packageName}.fileprovider",
    ) {
        val uri = FileProvider.getUriForFile(context, authority, file)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("Signal Digest Card", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, "Share Digest Card").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        launchSafely(context, chooser)
    }

    fun shareMarkdownFile(
        context: Context,
        markdown: String,
        fileName: String,
        authority: String = "${context.packageName}.fileprovider",
    ) {
        val exportsDir = File(context.cacheDir, "shared_exports").apply { mkdirs() }
        val normalizedName = fileName.trim()
            .ifEmpty { "signal_digest.md" }
            .let { if (it.endsWith(".md", ignoreCase = true)) it else "$it.md" }
            .replace(Regex("[^A-Za-z0-9._-]"), "_")

        val markdownFile = File(exportsDir, normalizedName)
        markdownFile.writeText(markdown, Charsets.UTF_8)

        val uri = FileProvider.getUriForFile(context, authority, markdownFile)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/markdown"
            putExtra(Intent.EXTRA_SUBJECT, normalizedName)
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(normalizedName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, "Export Markdown Digest").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        launchSafely(context, chooser)
    }

    fun openUrl(
        context: Context,
        url: String,
    ) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return

        val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return
        val viewIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        launchSafely(context, viewIntent)
    }

    private fun launchSafely(context: Context, intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            // No handler available on this device.
        }
    }
}
