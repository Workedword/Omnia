package com.nuvio.tv.updater

/**
 * Recognises install sessions that outlived the process that created them.
 *
 * A session is created, filled with the APK, and then committed. If the process is killed in that window nothing
 * ever commits or abandons it: the session stays in the installer's list and the system keeps reporting the app
 * as installing. [ApkInstaller] records every session it creates, so a later process can abandon the ones it can
 * no longer finish. Nothing here reacts to an error; only age makes a session stale.
 */
internal object InstallSessionReconciler {
    /**
     * Writing the APK and handing it to the installer takes well under this, even on a slow TV box, and a real
     * install does not sit unfinished for this long. A running install and an orphaned one look the same in the
     * session list, so time is the only safe signal.
     */
    const val STALE_AFTER_MS = 15 * 60_000L

    /** Recorded sessions that are still listed and are old enough to be abandoned. */
    fun staleSessionIds(
        recordedAtMs: Map<Int, Long>,
        listedSessionIds: Set<Int>,
        nowMs: Long
    ): List<Int> = recordedAtMs.asSequence()
        .filter { (sessionId, createdAtMs) ->
            sessionId in listedSessionIds && nowMs - createdAtMs >= STALE_AFTER_MS
        }
        .map { it.key }
        .sorted()
        .toList()

    /** Records the installer no longer lists, because the session finished, failed, or was abandoned. */
    fun finishedSessionIds(recordedAtMs: Map<Int, Long>, listedSessionIds: Set<Int>): Set<Int> =
        recordedAtMs.keys - listedSessionIds
}
