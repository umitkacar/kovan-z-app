package io.github.umitkacar.kovanz.joy

/** A speaker that writes down what it is told; whether a phone sounds is seen on a phone alone. */
class WrittenDown : Speaker {
    private val files = mutableListOf<String>()
    override fun load(files: Collection<String>, then: () -> Unit) = then()
    override fun start(file: String, atMs: Long) = files.add(file)
    override fun fade(file: String, overMs: Long) = Unit
    override fun lengthMs(file: String) = 0L

    /** The voice of a phone whose ringer is on and whose person has changed nothing. */
    val sounds = Sounds(this, { Surroundings(isInFront = true, isRingerOn = true) }, { SoundChoice() }, { "en" }, { 0 }, { _, _ -> })
    /** Since the last time. */
    fun heard() = files.toList().also { files.clear() }
}
