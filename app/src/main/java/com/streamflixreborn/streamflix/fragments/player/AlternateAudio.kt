package com.streamflixreborn.streamflix.fragments.player

import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.streamflixreborn.streamflix.R
import com.streamflixreborn.streamflix.utils.selectionId
import java.util.Locale

internal fun Fragment.offerAlternateAudio(model: PlayerViewModel, leave: () -> Unit): Boolean {
    val choices = model.audioAlternatives()
    if (choices.isEmpty()) return false
    val labels = choices.map { (server, languages) ->
        val audio = languages.joinToString(", ") { Locale.forLanguageTag(it).displayLanguage }
        "${server.name} · ${audio.ifBlank { getString(R.string.audio_unverified) }}"
    }
    val dialog = AlertDialog.Builder(requireContext())
        .setTitle(R.string.audio_alternatives)
        .setItems(labels.toTypedArray()) { _, index ->
            model.selectServer(choices[index].first.selectionId)
        }
        .setNegativeButton(android.R.string.cancel) { _, _ -> leave() }
        .setOnCancelListener { leave() }
        .show()
    val lifecycle = viewLifecycleOwner.lifecycle
    val observer = object : DefaultLifecycleObserver {
        override fun onDestroy(owner: LifecycleOwner) = dialog.dismiss()
    }
    lifecycle.addObserver(observer)
    dialog.setOnDismissListener { lifecycle.removeObserver(observer) }
    return true
}
