package com.streamflixreborn.streamflix.fragments.player

import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentContainerView
import androidx.navigation.fragment.NavHostFragment
import com.streamflixreborn.streamflix.R

/** Instrumentation supplies dependencies in process. No provider or URL is read from an intent. */
internal class PlaybackFixtureActivity : FragmentActivity(), PlaybackHost by checkNotNull(fixture) {
    companion object {
        @Volatile var fixture: PlaybackHost? = null
    }

    val navigation get() = (supportFragmentManager.findFragmentById(R.id.player) as NavHostFragment).navController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FragmentContainerView(this).apply { id = R.id.player }
        setContentView(container)
        if (savedInstanceState == null) {
            val host = NavHostFragment.create(R.navigation.playback_fixture)
            supportFragmentManager.beginTransaction().replace(container.id, host)
                .setPrimaryNavigationFragment(host).commitNow()
        }
    }
}
