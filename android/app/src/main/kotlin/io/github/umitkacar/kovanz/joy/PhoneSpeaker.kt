package io.github.umitkacar.kovanz.joy

import android.content.Context
import android.content.res.AssetManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import java.io.IOException
import java.util.concurrent.Executors

/**
 * Plays the files on this phone. The short ones lie ready in memory (SoundPool), so that a click comes with the finger; music, the
 * scene and the dance have a player each (MediaPlayer), because they begin in the middle and go out softly.
 *
 * It asks for no audio focus: the sounds lie over the person's music and do not stop it. Make it on the main thread.
 */
class PhoneSpeaker(context: Context) : Speaker {
    private val assets: AssetManager = context.applicationContext.assets
    private val main = Handler(Looper.getMainLooper())
    private val reader = Executors.newSingleThreadExecutor { Thread(it, "sounds").apply { isDaemon = true } }
    /** The volume keys change it like music. Whether the ringer is on is asked before ([Surroundings.isRingerOn]). */
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private val pool = SoundPool.Builder().setMaxStreams(6).setAudioAttributes(attributes).build()

    /** The name in the package, with its ending: some are FLAC, some AAC. */
    private val names by lazy { assets.list("").orEmpty().filter { it.endsWith(".flac") || it.endsWith(".m4a") }.associateBy { it.substringBeforeLast('.') } }
    private val short = mutableMapOf<String, Int>()
    private val long = mutableMapOf<String, MediaPlayer>()
    /** Read, or impossible to read: nobody waits for these any more. */
    private val settled = mutableSetOf<String>()
    private val underWay = mutableSetOf<String>()
    private val arrivals = PoolArrivals { file, id, isRead -> if (isRead) short[file] = id; settle(file) }
    private val waiting = mutableListOf<Pair<Set<String>, () -> Unit>>()
    /** Counts the starts and fades of a file: an old fade must not take the volume of a new start. */
    private val turns = mutableMapOf<String, Int>()

    init {
        pool.setOnLoadCompleteListener { _, id, status -> arrivals.read(id, status == 0) }
    }

    private fun isLong(file: String) = file.startsWith("song-") || Tone.Common.entries.any { it.key == file }

    override fun load(files: Collection<String>, then: () -> Unit) {
        val missing = files.filterNot { it in settled }.toSet()
        if (missing.isEmpty()) return then()
        waiting += missing to then
        for (file in missing) if (underWay.add(file)) reader.execute { if (isLong(file)) readLong(file) else readShort(file) }
    }

    private fun settle(file: String) {
        underWay -= file
        settled += file
        val (done, rest) = waiting.partition { (files, _) -> settled.containsAll(files) }
        waiting.clear()
        waiting += rest
        for ((_, then) in done) then()
    }

    private fun readShort(file: String) {
        val id = try { assets.openFd(names.getValue(file)).use { pool.load(it, 1) } } catch (_: IOException) { 0 } catch (_: NoSuchElementException) { 0 }
        // The pool may say "read" before this word is there.
        main.post { if (id == 0) settle(file) else arrivals.named(id, file) }
    }

    private fun readLong(file: String) {
        val player = MediaPlayer()
        val isRead = try {
            player.setAudioAttributes(attributes)
            assets.openFd(names.getValue(file)).use { player.setDataSource(it) }
            player.prepare()
            true
        } catch (_: IOException) { false } catch (_: IllegalStateException) { false } catch (_: NoSuchElementException) { false }
        if (!isRead) player.release()
        main.post { if (isRead) long[file] = player; settle(file) }
    }

    override fun start(file: String, atMs: Long): Boolean {
        short[file]?.let { return pool.play(it, 1f, 1f, 1, 0, 1f) != 0 }
        val player = long[file] ?: return false
        if (atMs >= player.duration) return false
        turns.merge(file, 1, Int::plus)
        player.setVolume(1f, 1f)
        player.seekTo(atMs, MediaPlayer.SEEK_CLOSEST)
        player.start()
        return true
    }

    override fun fade(file: String, overMs: Long) {
        val player = long[file] ?: return
        if (!player.isPlaying) return
        val turn = turns.merge(file, 1, Int::plus)
        val steps = (overMs / STEP_MS).toInt()
        fun step(n: Int) {
            if (turns[file] != turn) return
            if (n >= steps) return player.pause()
            val left = 1 - (n + 1f) / (steps + 1)
            player.setVolume(left, left)
            main.postDelayed({ step(n + 1) }, STEP_MS)
        }
        step(0)
    }

    override fun lengthMs(file: String): Long = long[file]?.duration?.toLong() ?: 0

    companion object {
        private const val STEP_MS = 25L

        /** How the phone is now. [isInFront] comes from the activity. */
        fun surroundings(context: Context, isInFront: Boolean): Surroundings {
            val audio = context.getSystemService(AudioManager::class.java)
            return Surroundings(isInFront, isRingerOn = audio.ringerMode == AudioManager.RINGER_MODE_NORMAL, hasOtherMusic = audio.isMusicActive)
        }
    }
}
