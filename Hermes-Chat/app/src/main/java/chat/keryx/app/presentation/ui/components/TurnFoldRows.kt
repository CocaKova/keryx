package chat.keryx.app.presentation.ui.components

import chat.keryx.core.model.SenderType
import chat.keryx.core.model.TurnFold

/**
 * What the transcript list draws once settled turns fold (3.2, "Worked for 33 s"): the display
 * items as they were, except that each settled turn's steps (its tool runs, thoughts and interim
 * prose) ride in ONE row that sits right above the turn's answer. The row holds the steps
 * whether it is open or folded; opening it only reveals them in place, so the list's item count,
 * keys and the answer's position never change when a fold is tapped.
 *
 * Every row keeps the index its item had in the unfolded list ([Plain.index], [Folded.steps]),
 * because the transcript reads neighbours and "newest" by that index.
 */
sealed interface TranscriptRow {
    val key: String

    data class Plain(val item: ChatRenderItem, val index: Int) : TranscriptRow {
        override val key: String get() = item.key
    }

    /** [steps] are newest first, as the list is; draw them reversed (oldest at the top). */
    data class Folded(val fold: TurnFold, val steps: List<Pair<ChatRenderItem, Int>>) : TranscriptRow {
        override val key: String get() = "fold:" + fold.promptId
    }
}

/** The message ids a display item stands for (a run is keyed by its oldest message). */
internal fun ChatRenderItem.messageIds(): List<String> = when (this) {
    is ChatRenderItem.Single -> listOf(message.id)
    is ChatRenderItem.ToolRun -> listOf(id)
    is ChatRenderItem.Album -> photos.map { it.id }
    is ChatRenderItem.Arrival -> listOf(message.id)
    is ChatRenderItem.DayHeader -> emptyList()
}

/**
 * [itemsNewestFirst] with each fold's steps gathered into a [TranscriptRow.Folded] just above
 * (after, newest first) its answer. A fold is gathered only from the items directly above its
 * answer that are its steps (a day boundary inside the turn rides along); anything else ends
 * it, so a divider or a message of yours is never hidden. A fold with nothing to gather is
 * simply not drawn.
 */
fun foldTranscript(itemsNewestFirst: List<ChatRenderItem>, folds: List<TurnFold>): List<TranscriptRow> {
    if (folds.isEmpty()) return itemsNewestFirst.mapIndexed { i, it -> TranscriptRow.Plain(it, i) }
    val byAnswer = folds.associateBy { it.answerId }
    val out = ArrayList<TranscriptRow>(itemsNewestFirst.size)
    var i = 0
    while (i < itemsNewestFirst.size) {
        val item = itemsNewestFirst[i]
        out += TranscriptRow.Plain(item, i)
        val fold = (item as? ChatRenderItem.Single)?.message?.id?.let(byAnswer::get)
        i++
        if (fold == null) continue
        val stepIds = fold.stepIds.toHashSet()
        var j = i
        var lastStep = -1
        while (j < itemsNewestFirst.size) {
            val next = itemsNewestFirst[j]
            val isStep = next !is ChatRenderItem.DayHeader && next.messageIds().any { it in stepIds } && !next.isMine()
            if (isStep) lastStep = j else if (next !is ChatRenderItem.DayHeader) break
            j++
        }
        if (lastStep < i) continue
        out += TranscriptRow.Folded(fold, (i..lastStep).map { itemsNewestFirst[it] to it })
        i = lastStep + 1
    }
    return out
}

private fun ChatRenderItem.isMine(): Boolean = when (this) {
    is ChatRenderItem.Single -> message.sender == SenderType.ME
    is ChatRenderItem.Album -> photos.any { it.sender == SenderType.ME }
    else -> false
}
