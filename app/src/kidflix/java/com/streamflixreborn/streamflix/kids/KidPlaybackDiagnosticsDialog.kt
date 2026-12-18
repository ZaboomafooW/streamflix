package com.streamflixreborn.streamflix.kids

import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.streamflixreborn.streamflix.utils.PlaybackReportQrExport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal object KidPlaybackDiagnosticsDialog {
    fun show(fragment: Fragment) {
        val context = fragment.requireContext()
        val owner = fragment.viewLifecycleOwner
        val diagnostics = KidPlaybackDiagnostics(context.applicationContext)
        var selected = KidPlaybackDiagnostics.Mode.CATALOG
        var running: Job? = null
        var dialog: AlertDialog? = null
        val margin = (context.resources.displayMetrics.density * 18).toInt()
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(margin, 0, margin, margin)
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        val status = TextView(context).apply {
            text = "Runs silently, one source at a time. Closing this window pauses the scan. Choose the same scan to resume."
            textSize = 16f
            setPadding(0, margin, 0, margin)
        }
        actions.addView(status)
        val modeButtons = mutableListOf<Button>()
        fun addAction(label: String, operation: () -> Unit): Button {
            val button = Button(context).apply {
                text = label
                isAllCaps = false
                setOnClickListener { operation() }
            }
            actions.addView(button, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            return button
        }
        fun enableModeSelection(enabled: Boolean) {
            modeButtons.forEach { it.isEnabled = enabled }
        }
        fun run(mode: KidPlaybackDiagnostics.Mode) {
            if (running?.isActive == true) return
            selected = mode
            enableModeSelection(false)
            status.text = "Starting ${mode.label.lowercase()}…"
            running = owner.lifecycleScope.launch {
                try {
                    diagnostics.inspect(mode) { status.text = it }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    status.text = "Couldn’t finish this pass. Progress is saved; try resuming."
                } finally {
                    enableModeSelection(true)
                }
            }
        }
        modeButtons += addAction("Check sources / resume quick check") { run(KidPlaybackDiagnostics.Mode.QUICK) }
        modeButtons += addAction("Scan entire catalog / resume") { run(KidPlaybackDiagnostics.Mode.CATALOG) }
        addAction("Pause scan") {
            running?.cancel()
            status.text = "Paused. Completed checks are saved."
        }
        fun viewReport(mode: KidPlaybackDiagnostics.Mode) {
            selected = mode
            owner.lifecycleScope.launch {
                val report = TextView(context).apply {
                    textSize = 14f
                    setPadding(margin, margin, margin, margin)
                    text = diagnostics.recent(mode)
                }
                AlertDialog.Builder(context).setTitle(mode.label + " report · recent")
                    .setView(ScrollView(context).apply { addView(report) })
                    .setPositiveButton("Close", null).show()
            }
        }
        addAction("View quick report") { viewReport(KidPlaybackDiagnostics.Mode.QUICK) }
        addAction("View catalog report") { viewReport(KidPlaybackDiagnostics.Mode.CATALOG) }
        addAction("Send selected report to phone (QR)") {
            val mode = selected
            owner.lifecycleScope.launch {
                try {
                    PlaybackReportQrExport.show(fragment, diagnostics.report(mode))
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    status.text = "Couldn’t export the ${mode.label.lowercase()} report."
                }
            }
        }
        addAction("Start selected scan over") {
            if (running?.isActive == true) {
                status.text = "Pause the current scan before starting over."
            } else {
                val mode = selected
                AlertDialog.Builder(context).setTitle("Clear this scan’s results?")
                    .setMessage("This only clears the diagnostic report. Your catalog and watch history won’t change.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Clear report") { _, _ ->
                        owner.lifecycleScope.launch {
                            diagnostics.reset(mode)
                            status.text = "Report cleared. Choose a scan to start again."
                        }
                    }.show()
            }
        }
        val observer = object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) { dialog?.dismiss() }
        }
        owner.lifecycle.addObserver(observer)
        dialog = AlertDialog.Builder(context)
            .setTitle("Playback diagnostics")
            .setView(ScrollView(context).apply { addView(actions) })
            .setNegativeButton("Close", null)
            .setOnDismissListener { running?.cancel(); owner.lifecycle.removeObserver(observer) }
            .show()
        modeButtons.firstOrNull()?.requestFocus()
    }
}
