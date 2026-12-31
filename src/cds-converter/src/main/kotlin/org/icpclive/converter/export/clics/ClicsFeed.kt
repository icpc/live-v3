package org.icpclive.converter.export.clics

import kotlinx.coroutines.flow.Flow
import org.icpclive.clics.events.Event
import org.icpclive.clics.objects.*

/**
 * Everything exported in CLICS format, as it's seen by some client.
 */
internal interface ClicsFeed {
    val eventFeed: Flow<Event>
    val contestFlow: Flow<Contest>
    val stateFlow: Flow<State>

    val judgementTypesFlow: Flow<Map<String, JudgementType>>
    val languagesFlow: Flow<Map<String, Language>>
    val problemsFlow: Flow<Map<String, Problem>>
    val groupsFlow: Flow<Map<String, Group>>
    val organizationsFlow: Flow<Map<String, Organization>>
    val teamsFlow: Flow<Map<String, Team>>
    val submissionsFlow: Flow<Map<String, Submission>>
    val judgementsFlow: Flow<Map<String, Judgement>>
    val commentaryFlow: Flow<Map<String, Commentary>>
    val personsFlow: Flow<Map<String, Person>>
    val accountsFlow: Flow<Map<String, Account>>
    val awardsFlow: Flow<Map<String, Award>>

    suspend fun getScoreboard(groupId: String?): Scoreboard
}
