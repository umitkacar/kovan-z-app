package io.github.umitkacar.kovanz

/** The four workers. An agent has the same one on every phone, iPhone or Android. */
enum class Worker(val still: Int, val calling: Int, val resting: Int) {
    SCOUT(R.drawable.scout_still, R.drawable.scout_call_still, R.drawable.scout_rest),
    ROVER(R.drawable.rover_still, R.drawable.rover_call_still, R.drawable.rover_rest),
    BUILDER(R.drawable.builder_still, R.drawable.builder_call_still, R.drawable.builder_rest),
    VETERAN(R.drawable.veteran_still, R.drawable.veteran_call_still, R.drawable.veteran_rest);

    companion object {
        /** The sum of KovanKit's WorkerKind(for:), number for number: with another one everybody would lose the bee they know. */
        fun of(name: String): Worker {
            var h = 0xcbf29ce484222325uL xor 17917uL
            for (byte in name.encodeToByteArray()) h = (h xor byte.toUByte().toULong()) * 0x100000001b3uL
            h = (h xor (h shr 33)) * 0xff51afd7ed558ccduL
            h = (h xor (h shr 33)) * 0xc4ceb9fe1a85ec53uL
            h = h xor (h shr 33)
            return entries[(h % entries.size.toULong()).toInt()]
        }
    }
}
