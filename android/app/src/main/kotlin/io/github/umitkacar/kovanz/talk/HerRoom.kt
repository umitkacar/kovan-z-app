package io.github.umitkacar.kovanz.talk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import io.github.umitkacar.kovanz.agents.Ending
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.link.ComputerWays
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * All that the app knows and does about one agent beside the readings of the hive. It lives above the door and the pages: what is
 * written, what is on its way and what was answered stay when a page goes. [scope] is for what must not end with a page, and ends
 * with the pairing. [isOpen] says whether the door is.
 */
class HerRoom(val talk: TalkRoom, /** What a page of hers asks the computer for. */ val ways: ComputerWays, val scope: CoroutineScope, /** Where my answers to her are kept. */ book: AnswerBook? = null, private val isOpen: () -> Boolean = { true }) : FilePlace() {
    val answering = Answering(book = book)
    val stopping = Stopping()
    val ending = Ending()
    val commands = HerCommands(talk.agent, ways)
    /** The file of hers that the person looks at. */
    val shelf = GivenShelf(ways, scope)

    /** Her page stands before the person. */
    var isShown by mutableStateOf(false)

    /** The person comes with something for the talk, so it stands before them and not her terminal. */
    var wantsTalk by mutableStateOf(false)
    /** And the talk goes to my message there. */
    var wantsMine by mutableStateOf(false)
    /** The person comes because she asks. Her talk begins at the question, or goes there when it stands open already. */
    var wantsQuestion by mutableStateOf(false)

    /** [onHerCard]: they come to answer it. Only a card with choices takes an answer, so for any other question her terminal stays first. */
    fun leadsToQuestion(reach: Reach?, onHerCard: Boolean) {
        if (reach?.asks != true) return
        wantsQuestion = true
        if (onHerCard && reach.question?.isAnswerable == true) wantsTalk = true
    }

    internal override val basket: FileBasket get() = talk.basket
    override val mostFiles: Int get() = talk.mostFiles
    override suspend fun opens() { snapshotFlow { isOpen() && isShown && talk.knowsPlaces }.first { it } }

    /** What another app handed over, when the person has chosen her. In one step: nobody may send the words without the files. */
    fun takes(words: String, files: List<ChosenFile>, more: Int) {
        talk.add(words)
        wantsTalk = true
        if (files.isNotEmpty()) scope.launch(start = CoroutineStart.UNDISPATCHED) { bring(files, more) }
    }

    /** An answer of hers that the person wants to give to another agent. The page for it stands as long as this. */
    var gives by mutableStateOf<Giving?>(null)

    /** What another agent wrote, when the person has chosen her for it. */
    internal fun takes(words: WordsOfAnother, from: String?) {
        talk.lays(words, from)
        wantsTalk = true
    }

    /** The person has touched a message of mine that came back from her. */
    fun leadsToMine() { wantsMine = true; wantsTalk = true }
}
