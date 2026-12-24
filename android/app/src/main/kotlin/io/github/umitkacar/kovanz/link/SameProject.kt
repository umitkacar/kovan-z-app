package io.github.umitkacar.kovanz.link

import io.github.umitkacar.kovanz.contract.ProjectWord

/**
 * The same project on another computer of this phone (SameProject of the iPhone app). It is a fact for the person and holds nobody back;
 * that there is none is never said, since the phone knows only what the others have told it.
 */
data class SameProject(
    /** The computer, by its id. */
    val computer: String,
    val branch: String?,
    val isSameBranch: Boolean,
    /** Both have something that is not committed, on one branch: that is where work gets lost. */
    val areBothOpen: Boolean,
) {
    private val weight get() = if (areBothOpen) 2 else if (isSameBranch) 1 else 0

    companion object {
        private fun of(mine: ProjectWord, other: ProjectWord, computer: String): SameProject {
            val isSame = mine.branch != null && mine.branch == other.branch
            return SameProject(computer, other.branch, isSame, isSame && mine.isOpen == true && other.isOpen == true)
        }

        /** Of each computer what matters most, and those first that matter most. */
        fun found(mine: ProjectWord, among: Map<String, Set<ProjectWord>>): List<SameProject> = among.mapNotNull { (computer, words) ->
            words.filter { it.same == mine.same }.map { of(mine, it, computer) }.minWithOrNull(compareByDescending<SameProject> { it.weight }.thenBy { it.branch.orEmpty() })
        }.sortedWith(compareByDescending<SameProject> { it.weight }.thenBy { it.computer })
    }
}
