package org.icpclive.cds.adapters.impl

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.icpclive.cds.*
import org.icpclive.cds.api.*
import org.icpclive.cds.api.ProblemColorPolicy.AfterStart
import org.icpclive.cds.api.ProblemColorPolicy.BeforeSolved
import org.icpclive.cds.api.ProblemColorPolicy.BeforeStart
import org.icpclive.cds.api.ProblemColorPolicy.WhenSolved
import org.icpclive.cds.util.zipWithPrevious
import org.icpclive.cds.utils.withGroupedRuns

private fun RunInfo.shouldDiscloseColor() = (result as? RunResult.ICPC)?.verdict?.isAccepted == true && !isHidden

@OptIn(InefficientContestInfoApi::class)
private fun ContestInfo.applyColors(problems: Set<ProblemId>): ContestInfo {
    val newProblemList = problemList.map {
        val isStarted = status !is ContestStatus.BEFORE
        val isSolved = it.id in problems
        when (it.colorPolicy) {
            is WhenSolved if !isSolved ->
                it.copy(color = it.colorPolicy.colorBeforeSolved, colorPolicy = BeforeSolved(it.color))

            is BeforeSolved if isSolved ->
                it.copy(color = it.colorPolicy.colorWhenSolved, colorPolicy = WhenSolved(it.color))

            is AfterStart if !isStarted ->
                it.copy(color = it.colorPolicy.colorBeforeStart, colorPolicy = BeforeStart(it.color))

            is BeforeStart if isStarted ->
                it.copy(color = it.colorPolicy.colorAfterStart, colorPolicy = AfterStart(it.color))

            else -> it
        }
    }
    return if (newProblemList != problemList) {
        this.copy(problemList = newProblemList)
    } else {
        this
    }
}

internal fun selectProblemColors(flow: Flow<ContestUpdate>): Flow<ContestUpdate> = flow.withGroupedRuns({ run: RunInfo ->
    run.problemId to run.shouldDiscloseColor()
}).map {
    it to it.runs.entries.mapNotNull { [key, runs] ->
        key.first.takeIf { key.second && runs.isNotEmpty() }
    }.toSet()
}.zipWithPrevious { [state, solved], old ->
    if (solved != old?.second && state.event !is InfoUpdate) {
        val info = state.infoAfterEvent
        val oldInfo = if (old != null) info?.applyColors(old.second) else null
        val newInfo = info?.applyColors(solved)
        if (newInfo != null && newInfo != oldInfo) {
            emit(InfoUpdate(newInfo))
        }
    }

    when (state.event) {
        is InfoUpdate -> emit(InfoUpdate(state.event.newInfo.applyColors(solved)))
        is RunUpdate, is CommentaryMessagesUpdate -> emit(state.event)
    }
}
