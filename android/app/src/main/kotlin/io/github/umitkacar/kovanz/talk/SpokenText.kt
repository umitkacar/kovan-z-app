package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.TalkText
import java.util.Locale

/** A piece of an answer for the ear. */
sealed interface Spoken {
    data class Words(val text: String) : Spoken
    /** Something to look at stands here. */
    data object Code : Spoken
    data object Table : Spoken
}

/** What an answer sounds like (TalkText.spoken of the iPhone app): no signs of markdown, no code, and of an address only its house. */
object SpokenText {
    /** It is looked for at the first blank of a row of them alone: at each, a long row would take very long. */
    private val away = Regex("""(?<!\s)\s*\((?:https?|mailto|tel):[^)]*\)""")
    private val address = Regex("""https?://(?:www\.)?([^\s/)]+)[^\s)]*""")

    fun of(raw: String): List<Spoken> = buildList {
        for (block in TalkText.blocks(raw)) {
            val text = when (block) {
                is TalkText.Block.Paragraph -> block.text
                is TalkText.Block.Heading -> block.text
                is TalkText.Block.Quote -> block.text
                is TalkText.Block.Item -> block.text
                is TalkText.Block.Code -> { (if (block.table == null) Spoken.Code else Spoken.Table).let { if (lastOrNull() != it) add(it) }; continue }
                TalkText.Block.Line -> continue
            }
            // The words before a bracket with an address say where it leads.
            val words = TalkText.inline(text).joinToString("") { it.text }.replace(away, "").replace(address, "$1").trim()
            if (words.any { it.isLetterOrDigit() }) add(Spoken.Words(words))
        }
    }

    enum class Language(val tag: String, /** Some speech apps name a language with three letters. */ private val long: String) {
        TURKISH("tr", "tur"), ENGLISH("en", "eng");

        fun isNamed(name: String) = name.equals(tag, ignoreCase = true) || name.equals(long, ignoreCase = true)
    }

    /**
     * The language of the answer, not of the app: a Turkish voice cannot read English, nor the other way round. Found here and not asked
     * of the phone, whose own answer can come from another app. [otherwise]: when the text says too little.
     */
    fun languageOf(pieces: List<Spoken>, otherwise: Language): Language {
        val text = pieces.filterIsInstance<Spoken.Words>().joinToString("\n") { it.text }
        val words = text.lowercase(Locale.ROOT).split(Regex("""[^\p{L}\p{M}]+"""))
        // Letters that only Turkish has here count more than one short word.
        val turkish = words.count { it in turkishWords } + 2 * text.count { it in "ığşİĞŞ" }
        val english = words.count { it in englishWords }
        return if (turkish > english) Language.TURKISH else if (english > turkish) Language.ENGLISH else otherwise
    }

    private val turkishWords = setOf("ve", "bir", "bu", "için", "ile", "de", "da", "var", "yok", "olarak", "ama", "daha", "çok", "gibi", "sonra", "ne", "değil", "tamam", "oldu", "dosya", "hazır", "evet", "şimdi")
    private val englishWords = setOf("the", "and", "is", "to", "of", "in", "for", "it", "that", "with", "this", "are", "was", "not", "you", "on", "a", "i", "have", "file", "done", "yes", "now")
}

/** A voice that the speech app of the phone offers. */
data class SpeechVoice(val name: String, val language: String, val isFromTheNet: Boolean, val isInstalled: Boolean, val quality: Int) {
    companion object {
        /** The best one that needs no net. Null: then nothing is read, because the answer would leave the phone. */
        fun best(all: List<SpeechVoice>, language: SpokenText.Language): SpeechVoice? =
            all.filter { language.isNamed(it.language) && !it.isFromTheNet && it.isInstalled }.maxWithOrNull(compareBy<SpeechVoice> { it.quality }.thenByDescending { it.name })
    }
}
