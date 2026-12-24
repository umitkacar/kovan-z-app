package io.github.umitkacar.kovanz.contract

import org.json.JSONObject

/** One file that is not as it was at the last commit. Nobody knows who changed it. */
data class ChangedFile(
    /** Made by the computer. The phone never sends a path. */ val id: String,
    val name: String,
    /** The name before, for a renamed one. */ val was: String?,
    val state: State,
    /** Null for one without lines, and for a secret one. */ val added: Int?, val removed: Int?,
    val isBinary: Boolean,
    /** Its kind often holds a secret: the computer names it and hands over no line. */ val isSecret: Boolean,
    /** Another one means that the file has changed since. */ val stamp: String,
) {
    enum class State { NEW, CHANGED, DELETED, RENAMED, OTHER }

    val hasLines: Boolean get() = !isBinary && !isSecret

    companion object {
        internal fun of(file: JSONObject) = ChangedFile(
            file.needText("id"), TalkText.cleanLine(file.needText("name")), file.lineOrNull("was"),
            word<State>(file.needText("state")) ?: State.OTHER, file.countOrNull("added"), file.countOrNull("removed"), file.needYesOrNo("binary"),
            // Whatever is not a plain no keeps the lines away.
            isSecret = file.opt("secret") != false, file.needText("stamp"),
        )
    }
}

/** What is not committed in the folder of one agent: the files, and no line of any. */
data class Changes(
    val folder: String,
    /** Null when none is checked out. */ val branch: String?,
    /** The last commit. Null when there is none yet: then every file is new. */ val base: Base?,
    val files: List<ChangedFile>,
    /** There are more files than these. */ val hasMore: Boolean,
) {
    data class Base(val commit: String, val title: String, val atMs: Long)

    companion object {
        fun of(reply: Reply): Changes = reply.data.let { data ->
            Changes(
                TalkText.cleanLine(data.needText("folder")), data.lineOrNull("branch"),
                if (data.present("base") == null) null else data.needObject("base").let { Base(TalkText.cleanLine(it.needText("commit")), TalkText.cleanLine(it.needText("title")), it.needNumber("at_ms")) },
                data.needList("files").map(ChangedFile::of), data.needYesOrNo("more"),
            )
        }
    }
}

/** The lines of one file. */
data class Change(
    val file: ChangedFile,
    /** The pieces, one after the other. Between two of them lines are left out that nobody has changed. */ val pieces: List<List<Line>>,
    /** Only the beginning is here. */ val isCut: Boolean,
    /** The computer has written out signs that cannot be seen. */ val isAltered: Boolean,
    /** Every line ends as on Windows. Said once, and not behind each line. */ val endsAsOnWindows: Boolean,
    /** Words of the new lines that read as something else than they are. */ val lookAlikes: LookAlikes,
) {
    enum class Mark(val sign: String) { BOTH(" "), ADDED("+"), GONE("-") }

    /** [old] and [new]: its number in the file as it was, and as it is now. A line stands only on the side on which it exists. */
    data class Line(val mark: Mark, val text: String, val old: Int?, val new: Int?)

    companion object {
        fun of(reply: Reply): Change = reply.data.let { data ->
            Change(ChangedFile.of(data.needObject("file")), data.needList("pieces").map(::piece), data.needYesOrNo("cut"), data.needYesOrNo("altered"), data.isTrue("crlf"), LookAlikes.of(data))
        }

        private fun piece(piece: JSONObject): List<Line> {
            var old = piece.needNumber("from_old").toInt()
            var new = piece.needNumber("from_new").toInt()
            return piece.needList("lines").map { line ->
                // A mark that this app does not know could stand for a line that is gone: then nobody reads a wrong page.
                val sign = line.needText("mark")
                val mark = Mark.entries.firstOrNull { it.sign == sign } ?: throw NotTheContract("mark")
                Line(mark, TalkText.clean(line.needText("text")), if (mark == Mark.ADDED) null else old++, if (mark == Mark.GONE) null else new++)
            }
        }
    }
}

private fun JSONObject.needYesOrNo(name: String) = opt(name) as? Boolean ?: throw NotTheContract(name)
private fun JSONObject.lineOrNull(name: String) = present(name)?.let { TalkText.cleanLine(it as? String ?: throw NotTheContract(name)) }
private fun JSONObject.countOrNull(name: String) = if (present(name) == null) null else needNumber(name).toInt()
