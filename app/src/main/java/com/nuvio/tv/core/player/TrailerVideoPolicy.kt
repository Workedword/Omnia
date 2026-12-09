package com.nuvio.tv.core.player

import android.content.Context
import com.nuvio.tv.ui.screens.player.NuvioExoPlayerPerformanceHelper

/**
 * Trailers render through a TextureView on top of the home UI, so a 4K trailer costs a few hundred
 * MB of decoder and GPU memory that full-screen playback (SurfaceView) never pays. The "4K trailers"
 * setting decides whether trailers may go above 1080p; it starts off on devices with 2 GB of RAM or less.
 */
object TrailerVideoPolicy {
    const val MAX_TRAILER_HEIGHT_WITHOUT_4K = 1080

    // Same 2 GB / 3 GB boundary as NuvioExoPlayerPerformanceHelper.getFriendlyRamLabel. Devices
    // report less than their marketed RAM (a 2 GB stick ~1.8-1.95 GB, a 3 GB SHIELD ~2.88 GB).
    private const val UP_TO_2GB_THRESHOLD_BYTES = 2_355L * 1024L * 1024L

    // The stream heights YouTube actually publishes. A cap has to land on one of these: the
    // extractor keeps the tallest stream at or below the cap, so an arbitrary pixel height would
    // quietly drop to the next class down.
    private val STANDARD_STREAM_HEIGHTS = intArrayOf(360, 480, 720, 1080, 1440, 2160)

    // Below 360p a trailer on a TV reads as mush; a 171dp card is still only ~342px tall at
    // density 2, so 480p is already more lines than the card can show.
    private const val MIN_PREVIEW_HEIGHT = 360

    /** Default for the "4K trailers" setting: off up to 2 GB of RAM, on above that or when unknown. */
    fun default4kTrailers(context: Context): Boolean {
        val totalRam = NuvioExoPlayerPerformanceHelper.getDevicePhysicalRamBytes(context)
        return totalRam !in 1 until UP_TO_2GB_THRESHOLD_BYTES
    }

    /** Tallest trailer video to play; [Int.MAX_VALUE] means no cap. */
    fun maxTrailerVideoHeight(allow4k: Boolean): Int =
        if (allow4k) Int.MAX_VALUE else MAX_TRAILER_HEIGHT_WITHOUT_4K

    /**
     * Stream height worth decoding for a trailer drawn into a surface [displayHeightPx] tall.
     *
     * The 4K setting only decides whether a trailer may go above 1080p; it says nothing about the
     * surface the trailer is actually shown on. A trailer in an expanded card is a poster-height
     * box (~342px at density 2), yet it was decoding 1080p (2.07M pixels per frame) or 4K into it.
     * Picking the smallest standard height that still covers the surface cuts that decode and the
     * GPU sampling per frame by roughly the pixel ratio, without changing what is on screen.
     */
    fun previewHeightForSurface(displayHeightPx: Int, deviceMaxHeight: Int): Int {
        val needed = displayHeightPx.coerceAtLeast(MIN_PREVIEW_HEIGHT)
        val bucket = STANDARD_STREAM_HEIGHTS.firstOrNull { it >= needed }
            ?: STANDARD_STREAM_HEIGHTS.last()
        return bucket.coerceAtMost(deviceMaxHeight)
    }
}
