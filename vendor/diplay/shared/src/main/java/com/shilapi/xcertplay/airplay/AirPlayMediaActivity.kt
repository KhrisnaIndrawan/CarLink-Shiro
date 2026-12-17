package com.shilapi.xcertplay.airplay

// CarLink: one projection per process. Only decrypted media can contradict a missing Wi-Fi client.
object AirPlayMediaActivity {
    @Volatile private var lastPacketNs = 0L

    internal fun received() { lastPacketNs = System.nanoTime() }

    fun recent(): Boolean {
        val last = lastPacketNs
        return last != 0L && System.nanoTime() - last in 0L until 1_000_000_000L
    }
}
