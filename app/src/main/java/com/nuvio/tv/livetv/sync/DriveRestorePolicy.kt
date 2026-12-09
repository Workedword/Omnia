package com.nuvio.tv.livetv.sync

import com.nuvio.tv.livetv.backup.LiveTvBackupFormat
import org.json.JSONObject

/**
 * Add-only policy for the fresh-install Drive restore.
 *
 * The Drive copy is never applied as a replacement. [LiveTvBackupFormat.merge] keeps every value
 * this TV already has and only adds sources and settings it does not, so a local setup that is
 * newer than the copy cannot be overwritten. This is deliberately not a timestamp comparison:
 * TVs' clocks differ, and merge-by-value is the stronger guarantee.
 */
internal object DriveRestorePolicy {

    /** The one-time fresh-install offer: only when Drive is configured and it has not been used. */
    fun shouldOffer(available: Boolean, dismissed: Boolean): Boolean = available && !dismissed

    /** What this TV would look like after adding the Drive copy. */
    fun target(local: JSONObject, remote: JSONObject): JSONObject =
        LiveTvBackupFormat.merge(local, remote)

    /** False when the copy adds nothing this TV does not already have. */
    fun changesAnything(local: JSONObject, remote: JSONObject): Boolean =
        target(local, remote).toString() != local.toString()
}
