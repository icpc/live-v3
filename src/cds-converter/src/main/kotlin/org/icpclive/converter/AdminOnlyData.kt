package org.icpclive.converter

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.icpclive.cds.*
import org.icpclive.cds.api.*

/**
 * Removes all the data, which should be available only to admins.
 *
 * It's applied to the whole non-admin flow, so exporters don't need to care about who would see their output.
 */
internal fun Flow<ContestUpdate>.dropAdminOnlyData(): Flow<ContestUpdate> = map {
    when (it) {
        is InfoUpdate -> InfoUpdate(it.newInfo.dropAdminOnlyData())
        is RunUpdate, is CommentaryMessagesUpdate -> it
    }
}

@OptIn(InefficientContestInfoApi::class)
private fun ContestInfo.dropAdminOnlyData() = copy(
    // policy can contain the real color of a problem, while it's still hidden
    problemList = problemList.map { it.copy(colorPolicy = ProblemColorPolicy.Always) },
    accountsList = accountsList.map { it.copy(password = null) },
)
