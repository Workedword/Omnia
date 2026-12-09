package com.nuvio.stalker

import kotlin.random.Random

/**
 * A virtual MAC for Stalker / Ministra portals: the 00:1A:79 prefix these portals accept, then
 * three random octets, uppercase with colons. It only fills the form; the field stays editable,
 * so a provider-issued address still works exactly as before.
 */
object VirtualMac {
    const val PREFIX = "00:1A:79"

    fun generate(random: Random = Random.Default): String = buildString {
        append(PREFIX)
        repeat(3) {
            append(':')
            append(random.nextInt(256).toString(16).padStart(2, '0').uppercase())
        }
    }
}
