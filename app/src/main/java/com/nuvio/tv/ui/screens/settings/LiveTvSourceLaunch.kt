package com.nuvio.tv.ui.screens.settings

/** The "Add ..." form a caller wants Live TV settings to open. */
enum class LiveTvSourceForm { PLAYLIST, XTREAM, PORTAL }

/**
 * A one-shot request for the next Live TV settings screen to open one of its existing source
 * forms. Set right before navigating, used once by the screen; it never changes the forms
 * themselves.
 */
object LiveTvSourceLaunch {
    private var pending: LiveTvSourceForm? = null

    fun request(form: LiveTvSourceForm) {
        pending = form
    }

    internal fun consume(): LiveTvSourceForm? = pending.also { pending = null }
}
