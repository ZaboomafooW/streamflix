package com.streamflixreborn.streamflix.utils

import android.app.AlertDialog
import android.content.Context
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

object PlaybackReportQrExport {
    private const val LIFETIME_MS = 120_000L

    // Only supply an already-redacted diagnostic snapshot, never raw logs or credentials.
    fun show(fragment: Fragment, sanitizedReport: File) {
        val context = fragment.requireContext()
        val owner = fragment.viewLifecycleOwner
        if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        owner.lifecycleScope.launch {
            var server: ReportServer? = null
            var dialog: AlertDialog? = null
            val closed = CompletableDeferred<Unit>()
            val observer = object : DefaultLifecycleObserver {
                override fun onStop(owner: LifecycleOwner) {
                    closed.complete(Unit)
                }
            }
            owner.lifecycle.addObserver(observer)
            try {
                val address = withContext(Dispatchers.IO) { privateLanAddress() }
                if (address == null) {
                    notify(context, "Connect the TV and phone to the same private Wi-Fi network to export.")
                    return@launch
                }
                if (closed.isCompleted) return@launch
                val export = ReportServer(address, sanitizedReport)
                server = export
                withContext(Dispatchers.IO) { export.start(5_000, true) }
                if (closed.isCompleted) return@launch
                val qr = QrUtils.generate(export.url(), 440)
                val content = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(context, 24), dp(context, 12), dp(context, 24), dp(context, 12))
                    addView(TextView(context).apply {
                        text = "Scan on a phone on the same trusted Wi-Fi. The link works once and expires in two minutes."
                        gravity = Gravity.CENTER
                    })
                    addView(ImageView(context).apply {
                        setImageBitmap(qr)
                        contentDescription = "QR code for the KidFlix playback report"
                    }, LinearLayout.LayoutParams(dp(context, 232), dp(context, 232)).apply {
                        topMargin = dp(context, 12)
                    })
                }
                dialog = AlertDialog.Builder(context)
                    .setTitle("Download playback report")
                    .setView(content)
                    .setPositiveButton("Close", null)
                    .setOnDismissListener { closed.complete(Unit) }
                    .show()
                val sent = withTimeoutOrNull(LIFETIME_MS) {
                    select<Boolean> {
                        export.finished.onAwait { true }
                        closed.onAwait { false }
                    }
                }
                if (sent == true && !closed.isCompleted) {
                    notify(context, "Playback report sent.")
                } else if (sent == null && !closed.isCompleted) {
                    notify(context, "The download link expired. Export again for a new code.")
                }
            } catch (_: IOException) {
                if (!closed.isCompleted) {
                    notify(context, "Couldn’t open a local download. Check your TV’s network and try again.")
                }
            } catch (_: SecurityException) {
                if (!closed.isCompleted) {
                    notify(context, "This TV or network doesn’t allow the local download.")
                }
            } finally {
                owner.lifecycle.removeObserver(observer)
                dialog?.dismiss()
                withContext(NonCancellable + Dispatchers.IO) {
                    server?.stop()
                    sanitizedReport.delete()
                }
            }
        }
    }

    private fun notify(context: Context, message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(context: Context, value: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), context.resources.displayMetrics,
    ).toInt()

    private fun privateLanAddress(): String? = NetworkInterface.getNetworkInterfaces()?.toList()
        ?.filter { it.isUp && !it.isLoopback && !it.isVirtual }
        ?.sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
        ?.firstNotNullOfOrNull { network ->
            if (!network.name.startsWith("wlan") && !network.name.startsWith("eth")) {
                null
            } else {
                network.inetAddresses.toList().filterIsInstance<Inet4Address>()
                    .firstOrNull { it.isSiteLocalAddress }?.hostAddress
            }
        }

    private class ReportServer(
        private val address: String,
        private val snapshot: File,
    ) : NanoHTTPD(address, 0) {
        private val token = ByteArray(16).also(SecureRandom()::nextBytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        private val downloadPath = "/$token/kidflix-playback-report.txt"
        private val claimed = AtomicBoolean(false)
        private val deadline = SystemClock.elapsedRealtime() + LIFETIME_MS
        val finished = CompletableDeferred<Unit>()

        fun url(): String = "http://$address:$listeningPort$downloadPath"

        override fun serve(session: IHTTPSession): Response {
            if (session.method != Method.GET || session.uri != downloadPath) {
                return bareResponse(Response.Status.NOT_FOUND, "Not found")
            }
            if (SystemClock.elapsedRealtime() >= deadline || !claimed.compareAndSet(false, true)) {
                return bareResponse(Response.Status.GONE, "This one-time download has expired.")
            }

            return object : Response(
                Response.Status.OK, "text/plain; charset=utf-8",
                snapshot.inputStream(), snapshot.length(),
            ) {
                override fun send(outputStream: OutputStream) {
                    super.send(outputStream)
                    finished.complete(Unit)
                }
            }.apply {
                closeConnection(true)
                addHeader("Content-Disposition", "attachment; filename=\"kidflix-playback-report.txt\"")
                addHeader("Cache-Control", "no-store")
                addHeader("X-Content-Type-Options", "nosniff")
            }
        }

        private fun bareResponse(status: Response.Status, message: String) =
            newFixedLengthResponse(status, "text/plain; charset=utf-8", message).apply {
                closeConnection(true)
                addHeader("Cache-Control", "no-store")
            }
    }
}
