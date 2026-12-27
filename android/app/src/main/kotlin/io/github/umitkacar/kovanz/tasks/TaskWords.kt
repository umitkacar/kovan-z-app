package io.github.umitkacar.kovanz.tasks

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.annotation.StringRes
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Worker
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.ProjectWord
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.Task
import io.github.umitkacar.kovanz.hive.PaneLook
import java.util.Locale

// The words and the look of a task (TaskWords of the iPhone app).

internal val Task.State.look: PaneLook get() = when (this) {
    Task.State.NEEDS_YOU -> PaneLook.NEEDS_YOU
    Task.State.WORKING -> PaneLook.WORKING
    Task.State.WAITING -> PaneLook.STANDBY
    Task.State.DONE -> PaneLook.DONE
    Task.State.UNKNOWN, Task.State.OTHER -> PaneLook.UNKNOWN
}

/** Over the tasks of one group of [TaskRoom.groups]. */
internal val Task.State.head: Int @StringRes get() = when (this) {
    Task.State.NEEDS_YOU -> R.string.waiting_for_you
    Task.State.WORKING -> R.string.at_work
    Task.State.WAITING -> R.string.next_in_line
    Task.State.DONE -> R.string.finished
    Task.State.UNKNOWN, Task.State.OTHER -> R.string.status_unknown
}

internal val Task.State.word: Int @StringRes get() = if (this == Task.State.WAITING) R.string.task_waiting else look.word

/** Why it waits, or why nobody knows. Null when there is nothing to say. */
internal val Task.reason: Int? @StringRes get() = when (why) {
    Task.Why.BUSY -> R.string.she_works_on_something_else_this
    Task.Why.DRAFT -> R.string.somebody_is_writing_at_the_computer
    Task.Why.STARTING -> R.string.a_new_agent_is_starting
    Task.Why.TRUST -> R.string.claude_code_asks_at_the_computer
    Task.Why.FULL -> R.string.the_agents_for_tasks_are_all
    Task.Why.ENDED -> R.string.she_ended_before_the_task_was
    // Only a clear no says that nothing was begun.
    Task.Why.CLEARED -> if (isTyped == false) R.string.the_task_was_not_given_to_her else R.string.her_conversation_was_begun_anew
    Task.Why.LATE -> R.string.it_waited_for_a_day_so
    Task.Why.UNCERTAIN -> R.string.nobody_knows_whether_she_got_it
    Task.Why.REFUSED -> R.string.the_computer_did_not_allow_it
    Task.Why.NO_FILE -> R.string.a_file_of_this_task_is
    Task.Why.OTHER -> R.string.look_at_the_computer_this_phone
    null -> null
}

@get:StringRes internal val Task.removal: Int get() = if (canBeDropped) R.string.take_it_back else R.string.delete

/** The computer writes its ids in small letters and the iPhone in large ones; the bee has to be the same. */
internal val Task.worker: Worker get() = Worker.of(agent?.name ?: id.uppercase(Locale.ROOT))

@get:StringRes internal val RemoveResult.sentence: Int get() = when (this) {
    RemoveResult.UNDERWAY -> R.string.she_has_begun_already
    RemoveResult.NOT_ALLOWED -> R.string.the_computer_does_not_allow_it
    RemoveResult.UNSIGNED -> R.string.could_not_sign
    RemoveResult.REMOVED, RemoveResult.NO_ANSWER -> R.string.the_computer_did_not_answer_look
}

/** What stands over the button of a new task. Null: nothing. */
@get:StringRes internal val TaskRoom.Giving.sentence: Int? get() = when (this) {
    TaskRoom.Giving.Ready, TaskRoom.Giving.Sending -> null
    TaskRoom.Giving.Unsure -> R.string.the_computer_did_not_answer_sending
    is TaskRoom.Giving.Failed -> when (why) {
        GiveResult.NoProject -> R.string.this_folder_is_not_there_any
        GiveResult.NoFile -> R.string.nothing_was_started_a_file_is
        GiveResult.BadText -> R.string.the_computer_cannot_take_this_text
        GiveResult.TooMany -> R.string.too_many_tasks_are_open_take
        GiveResult.NoClaude -> R.string.no_claude_code_there
        GiveResult.Clock -> R.string.file_clocks
        GiveResult.Unsigned -> R.string.could_not_sign
        GiveResult.Late -> R.string.too_late_nobody_started
        GiveResult.NotKept -> R.string.task_could_not_be_saved
        GiveResult.NotAllowed, GiveResult.NoAnswer, is GiveResult.Given -> R.string.the_computer_does_not_allow_it
    }
}

/** For example 5 min. In the largest unit alone: nobody needs the seconds of an hour. */
internal fun duration(ms: Long, locale: Locale): String {
    val seconds = maxOf(0, ms) / 1_000
    val (number, unit) = when {
        seconds < 60 -> seconds to MeasureUnit.SECOND
        seconds < 3_600 -> seconds / 60 to MeasureUnit.MINUTE
        seconds < 86_400 -> seconds / 3_600 to MeasureUnit.HOUR
        else -> seconds / 86_400 to MeasureUnit.DAY
    }
    return MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.SHORT).format(Measure(number, unit))
}

/** In which project somebody works there now. The computer says it for the folder of an agent; a project without anybody in it has no word. */
internal fun List<Session>.wordOf(project: Project): ProjectWord? {
    val place = project.place ?: return null
    return firstNotNullOfOrNull { session -> session.panes.firstNotNullOfOrNull { pane -> pane.reach?.takeIf { it.folder == place }?.project } }
}

/** Where she sits now, while the same program still runs in her pane. */
internal fun List<Session>.paneOf(task: Task): Pair<Session, Pane>? {
    val agent = task.agent?.id ?: return null
    for (session in this) for (pane in session.panes) if (pane.reach?.agent == agent) return session to pane
    return null
}
