package io.github.umitkacar.kovanz.link

import io.github.umitkacar.kovanz.agents.AgentWay
import io.github.umitkacar.kovanz.agents.BeginResult
import io.github.umitkacar.kovanz.agents.CloseResult
import io.github.umitkacar.kovanz.agents.FoldersRead
import io.github.umitkacar.kovanz.board.BoardWay
import io.github.umitkacar.kovanz.board.ListRead
import io.github.umitkacar.kovanz.changes.ChangesRead
import io.github.umitkacar.kovanz.changes.ChangesWay
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Board
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.Change
import io.github.umitkacar.kovanz.contract.Changes
import io.github.umitkacar.kovanz.contract.Feed
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.Happened
import io.github.umitkacar.kovanz.contract.HerCommand
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.contract.Task
import io.github.umitkacar.kovanz.contract.TooLate
import io.github.umitkacar.kovanz.contract.needList
import io.github.umitkacar.kovanz.contract.needText
import io.github.umitkacar.kovanz.happened.HappenedRead
import io.github.umitkacar.kovanz.happened.HappenedWay
import io.github.umitkacar.kovanz.search.LinesRead
import io.github.umitkacar.kovanz.search.LinesWay
import io.github.umitkacar.kovanz.talk.AnswerResult
import io.github.umitkacar.kovanz.talk.AnswerWay
import io.github.umitkacar.kovanz.talk.CommandsWay
import io.github.umitkacar.kovanz.talk.DropResult
import io.github.umitkacar.kovanz.talk.FileWay
import io.github.umitkacar.kovanz.talk.GivenResult
import io.github.umitkacar.kovanz.talk.GivenWay
import io.github.umitkacar.kovanz.talk.KeptRead
import io.github.umitkacar.kovanz.talk.LimitsRead
import io.github.umitkacar.kovanz.talk.PutResult
import io.github.umitkacar.kovanz.talk.SayResult
import io.github.umitkacar.kovanz.talk.StopAnswer
import io.github.umitkacar.kovanz.talk.StopResult
import io.github.umitkacar.kovanz.talk.StopWay
import io.github.umitkacar.kovanz.talk.TalkRead
import io.github.umitkacar.kovanz.talk.TalkWay
import io.github.umitkacar.kovanz.tasks.GiveResult
import io.github.umitkacar.kovanz.tasks.RemoveResult
import io.github.umitkacar.kovanz.tasks.TaskWay
import io.github.umitkacar.kovanz.tasks.TasksRead
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What the pages ask the paired computer for (ComputerSource of the iPhone app). [ask] signs one call and sends it.
 * Whatever is not certain counts as no answer, never as a no: the same id may be sent again, a new one may not. Only the
 * end of the page is thrown, and by [answer] also a signature that the phone did not give.
 */
class ComputerWays(private val ask: suspend (Call) -> Reply) : TalkWay, FileWay, GivenWay, AnswerWay, StopWay, TaskWay, LinesWay, AgentWay, HappenedWay, ChangesWay, CommandsWay, BoardWay {
    /** As [ask], for a call whose answer is a file. Null: this one brings none. */
    private var load: (suspend (Call) -> Answer)? = null

    constructor(load: suspend (Call) -> Answer, ask: suspend (Call) -> Reply) : this(ask) { this.load = load }

    /** Of the last call that has ended, whichever it was: whoever needs it reads it right behind the own one. */
    override var noSignature: NoSignature.Why? = null
        private set

    /**
     * [notSent]: the call never left the phone, or nobody but a stranger was there and heard nothing. [lost]: nobody knows.
     * [unsigned]: never left it because the phone could not sign, where the page has a word for that. [TooLate] is thrown: only a call with a tap knows it.
     */
    private suspend fun <T> said(call: Call, notSent: T, lost: T, unsigned: T = notSent, read: (Reply) -> T): T = try { read(ask(call).also { noSignature = null }) }
    catch (e: CancellationException) { throw e }
    catch (e: TooLate) { throw e }
    catch (e: NoSignature) { noSignature = e.why; unsigned }
    catch (e: NoAnswer) { noSignature = null; if (e.why == NoAnswer.Why.LINE) lost else notSent }
    catch (_: Exception) { noSignature = null; lost }

    /** A reading of a page that says what came in its place. [lost] gets null when nobody has answered. [unasked]: the phone is locked or the app not in front, and nobody looks. */
    private suspend fun <T> look(call: Call, unasked: T, lost: (Notice?) -> T, read: (Reply) -> T): T = try { read(ask(call)) }
    catch (e: CancellationException) { throw e }
    catch (e: Exception) { if (e is NoSignature && e.why == NoSignature.Why.AWAY) unasked else lost(fault(e)) }

    override suspend fun latest(agent: AgentId) = talk(Call.talk(agent))
    override suspend fun newer(agent: AgentId, cursor: String) = talk(Call.talkAfter(agent, cursor))
    override suspend fun older(agent: AgentId, item: String) = talk(Call.talkBefore(agent, item))

    private suspend fun talk(call: Call): TalkRead = said(call, TalkRead.Lost, TalkRead.Lost) { reply ->
        when (reply.refusal?.kind) {
            null -> TalkRead.Page(TalkPage.of(reply))
            Refusal.Kind.CHANGED -> TalkRead.Changed
            // What was read of her stays on the page.
            Refusal.Kind.NO_TALK, Refusal.Kind.AGENT_ENDED, Refusal.Kind.NOT_FOUND -> TalkRead.NoTalk
            else -> TalkRead.Lost
        }
    }

    override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult = say(text, agent, id, files, now = null)
    override suspend fun sayNow(text: String, agent: AgentId, id: UUID, files: List<UUID>, tap: Tap): SayResult = say(text, agent, id, files, tap)
    /** The message itself is never too late. Only the word that she breaks off for it holds for its moment: without it she reads the message when she is ready. */
    private suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>, now: Tap?, keep: Keep? = null): SayResult {
        suspend fun goes(now: Tap?) = said(Call.say(agent, id.toString(), text, files.map(UUID::toString), now, keep), SayResult.NotSent, SayResult.NoAnswer, read = SayResult::of)
        return try { goes(now) } catch (_: TooLate) { goes(null) }
    }

    override suspend fun sayKept(text: String, agent: AgentId, id: UUID, files: List<UUID>, keep: Keep, now: Tap?): SayResult = say(text, agent, id, files, now, keep)

    override suspend fun kept(): KeptRead = said(Call.kept(), KeptRead.Lost, KeptRead.Lost) { reply ->
        when (reply.refusal?.kind) {
            null -> KeptRead.Rows(Kept.all(reply))
            Refusal.Kind.NOT_FOUND -> KeptRead.NotThere
            else -> KeptRead.Lost
        }
    }

    override suspend fun dropSaid(id: UUID): DropResult = said(Call.dropSaid(id.toString()), DropResult.NO_ANSWER, DropResult.NO_ANSWER) { reply ->
        when (reply.refusal?.kind) {
            // Any other word is no promise that she has not read it.
            null -> if (reply.isRemoved) DropResult.DROPPED else DropResult.UNKNOWN
            Refusal.Kind.BEGUN -> DropResult.BEGUN
            Refusal.Kind.NOT_FOUND -> DropResult.NOT_THERE
            else -> DropResult.NO_ANSWER
        }
    }

    override suspend fun limits(): LimitsRead = said(Call.fileLimits(), LimitsRead.Lost, LimitsRead.Lost) { reply ->
        when (reply.refusal?.kind) {
            null -> try { LimitsRead.Takes(FileLimits.of(reply)) } catch (_: NotTheContract) { LimitsRead.TakesNone }
            Refusal.Kind.NOT_FOUND -> LimitsRead.TakesNone
            else -> LimitsRead.Lost
        }
    }

    override suspend fun put(bytes: ByteArray, name: String, id: UUID): PutResult =
        said(Call.file(id.toString(), name, bytes), PutResult.NoAnswer, PutResult.NoAnswer) { PutResult.of(it, id) }

    override suspend fun forget(id: UUID) = said(Call.forgetFile(id.toString()), Unit, Unit) {}

    /** Whole or not at all: what is not the copy that the computer has named is not shown. */
    override suspend fun given(file: GivenFile): GivenResult = try {
        val answer = load?.invoke(Call.given(file.id))
        when (answer?.status) {
            200 -> if (withContext(Dispatchers.Default) { file.fits(answer.bytes) && digest(answer.bytes) == file.sha256 }) GivenResult.Here(answer.bytes) else GivenResult.Broken
            404 -> GivenResult.Gone
            503 -> GivenResult.Busy
            else -> GivenResult.NoAnswer
        }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { GivenResult.NoAnswer }

    override suspend fun forgetGiven(id: String): Boolean = said(Call.forgetGiven(id), false, false) { it.isRemoved }

    override suspend fun stop(turn: String, agent: AgentId, id: UUID): StopAnswer =
        said(Call.stop(agent, id.toString(), turn), StopResult.NOT_SENT, StopResult.NO_ANSWER, read = StopResult::of)

    override suspend fun lines(agent: AgentId): LinesRead = said(Call.lines(agent), LinesRead.Lost, LinesRead.Lost, read = LinesRead::of)

    /** An older computer has no list, and no answer brings none: neither is a trouble to speak of, since every command can be written as ever. */
    override suspend fun commands(agent: AgentId): List<HerCommand>? = said(Call.commands(agent), null, null) { if (it.refusal == null) HerCommand.all(it) else null }

    override suspend fun happened(after: String?): HappenedRead = look(Call.happened(after), HappenedRead.Unasked, { HappenedRead.Lost(it) }) { reply ->
        when (reply.refusal?.kind) {
            null -> HappenedRead.Page(Happened.of(reply))
            Refusal.Kind.NOT_FOUND -> HappenedRead.OldHost
            else -> HappenedRead.Lost(fault(reply))
        }
    }

    override suspend fun board(): ListRead<Board> = listed(Call.board(), read = Board::of)
    override suspend fun feed(after: String?, before: String?): ListRead<Feed> = listed(Call.feed(after, before), hasPlace = before != null, read = Feed::of)

    /** [hasPlace]: it asks for what stands before a message, and that one can have gone out of the list. */
    private suspend fun <T> listed(call: Call, hasPlace: Boolean = false, read: (Reply) -> T): ListRead<T> = look<ListRead<T>>(call, ListRead.Unasked, { ListRead.Lost(it) }) { reply ->
        when (reply.refusal?.kind) {
            null -> ListRead.Page(read(reply))
            Refusal.Kind.NOT_FOUND -> ListRead.No.NONE
            Refusal.Kind.NO_BOARD -> ListRead.No.UNREADABLE
            Refusal.Kind.BUSY -> ListRead.No.BUSY
            Refusal.Kind.BAD_REQUEST -> if (hasPlace) ListRead.No.NO_PLACE else ListRead.Lost(fault(reply))
            else -> ListRead.Lost(fault(reply))
        }
    }

    override suspend fun changes(agent: AgentId): ChangesRead<Changes> = look(Call.changes(agent), ChangesRead.Broken(), { ChangesRead.Broken(it) }) { ChangesRead.of(it, Changes::of) }
    override suspend fun change(agent: AgentId, file: String): ChangesRead<Change> = look(Call.change(agent, file), ChangesRead.Broken(), { ChangesRead.Broken(it) }) { ChangesRead.of(it, Change::of) }

    override suspend fun folders(): FoldersRead = said(Call.projects(), FoldersRead.Lost, FoldersRead.Lost, FoldersRead.Unsigned) { reply ->
        when (reply.refusal?.kind) {
            null -> FoldersRead.Page(Project.all(reply))
            Refusal.Kind.NOT_FOUND -> FoldersRead.OldHost
            else -> FoldersRead.Lost
        }
    }
    /** The computers that this one can introduce, each once, whatever the owner's file says. No answer is no list: the QR code is there all the same. */
    suspend fun machines(): List<String> = said(Call.machines(), emptyList(), emptyList()) { reply ->
        if (reply.refusal != null) emptyList() else reply.data.needList("machines").map { it.needText("name") }.filter { it.isNotEmpty() }.distinct()
    }

    override suspend fun begin(project: String, id: UUID, tap: Tap): BeginResult = try {
        said(Call.begin(id.toString(), project, tap), BeginResult.NotReached, BeginResult.NoAnswer, BeginResult.Unsigned, BeginResult::of)
    } catch (_: TooLate) { BeginResult.Late }
    override suspend fun close(agent: AgentId, seen: String, id: UUID, tap: Tap): CloseResult = try {
        said(Call.close(agent, id.toString(), seen, tap), CloseResult.NOT_REACHED, CloseResult.NO_ANSWER, CloseResult.UNSIGNED, CloseResult::of)
    } catch (_: TooLate) { CloseResult.LATE }

    override suspend fun read(): TasksRead {
        val projects = look(Call.projects(), TasksRead.Unasked, { TasksRead.Lost(it) }) { part(it) { reply -> TasksRead.Page(emptyList(), Project.all(reply)) } }
        if (projects !is TasksRead.Page) return projects
        return look(Call.tasks(), TasksRead.Unasked, { TasksRead.Lost(it) }) { part(it) { reply -> TasksRead.Page(Task.all(reply), projects.projects) } }
    }
    private fun part(reply: Reply, read: (Reply) -> TasksRead): TasksRead = when (reply.refusal?.kind) {
        null -> read(reply)
        Refusal.Kind.NOT_FOUND -> TasksRead.OldHost
        else -> TasksRead.Lost(fault(reply))
    }

    override suspend fun give(text: String, project: String, id: UUID, files: List<UUID>, tap: Tap): GiveResult = try {
        said(Call.give(id.toString(), project, text, files = files.map(UUID::toString), tap = tap), GiveResult.NoAnswer, GiveResult.NoAnswer, GiveResult.Unsigned, GiveResult::of)
    } catch (_: TooLate) { GiveResult.Late }
    override suspend fun drop(task: String): RemoveResult = said(Call.drop(task), RemoveResult.NO_ANSWER, RemoveResult.NO_ANSWER, RemoveResult.UNSIGNED, RemoveResult::of)
    override suspend fun forget(task: String): RemoveResult = said(Call.forget(task), RemoveResult.NO_ANSWER, RemoveResult.NO_ANSWER, RemoveResult.UNSIGNED, RemoveResult::of)

    /** Without a signature nothing went out: the card gives the choice back, and the person reads why. */
    override suspend fun answer(n: Int, hash: String, agent: AgentId, id: UUID, tap: Tap?): AnswerResult = try { answered(ask(Call.answer(agent, id.toString(), hash, n, tap))) }
    catch (e: CancellationException) { throw e }
    catch (e: NoSignature) { throw e }
    catch (_: TooLate) { AnswerResult.LATE }
    catch (_: Exception) { AnswerResult.NO_ANSWER }

    internal companion object {
        fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(Locale.ROOT, it) }

        fun answered(reply: Reply): AnswerResult = when (reply.refusal?.kind) {
            null -> if (reply.isSent) AnswerResult.SENT else AnswerResult.UNCERTAIN
            Refusal.Kind.QUESTION_CHANGED -> if (reply.refusal.by == Refusal.By.DESK) AnswerResult.ANSWERED_THERE else AnswerResult.QUESTION_CHANGED
            Refusal.Kind.AGENT_ENDED -> AnswerResult.AGENT_ENDED
            Refusal.Kind.CHANGED -> AnswerResult.CHANGED
            Refusal.Kind.CLOCK -> AnswerResult.CLOCK
            Refusal.Kind.NOT_READY -> if (reply.refusal.why == Refusal.Why.LATE) AnswerResult.LATE else AnswerResult.NOT_POSSIBLE
            Refusal.Kind.REFUSED, Refusal.Kind.BAD_REQUEST, Refusal.Kind.NOT_FOUND, Refusal.Kind.UNAUTHORIZED -> AnswerResult.NOT_POSSIBLE
            else -> AnswerResult.NO_ANSWER
        }
    }
}
