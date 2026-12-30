package org.icpclive.cds

import org.icpclive.cds.api.ContestInfo
import org.icpclive.cds.api.ContestResultType
import org.icpclive.cds.api.MediaType
import org.icpclive.cds.api.PenaltyRoundingMode
import org.icpclive.cds.api.TeamInfo
import org.icpclive.cds.api.TeamLocation
import org.icpclive.cds.api.TeamMediaType
import org.icpclive.cds.api.toTeamId
import org.icpclive.cds.tunning.OverrideTeamTemplate
import org.icpclive.cds.tunning.TemplateOrValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

object TeamInfoOverrideTemplateTest {

    @Test
    fun `check url encodes`() {
        val teamName = "Team name with spaces & other / strange : symbols?"
        val teamReplaced = "Team%20name%20with%20spaces%20%26%20other%20%2F%20strange%20%3A%20symbols%3F"
        val url = "http://this-should-not-be-replaced:12345/url"

        val info = ContestInfo(
            teamList = listOf(
                TeamInfo(
                    id = "a".toTeamId(),
                    fullName = "WRONG",
                    displayName = "WRONG",
                    groups = emptyList(),
                    medias = emptyMap(),
                    isHidden = false,

                    customFields = mapOf(
                        "teamName" to teamName,
                        "grabberUrl" to url
                    ),
                    hashTag = null,
                    isOutOfContest = false,
                    organizationId = null,
                    color = null
                )
            ),
            name = "",
            resultType = ContestResultType.ICPC,
            startTime = Instant.Companion.fromEpochMilliseconds(123456),
            contestLength = 18000.seconds,
            freezeTime = 14400.seconds,
            problemList = emptyList(),
            groupList = emptyList(),
            organizationList = emptyList(),
            languagesList = emptyList(),
            penaltyRoundingMode = PenaltyRoundingMode.EACH_SUBMISSION_DOWN_TO_MINUTE,
            penaltyPerWrongAttempt = 20.minutes,
            cdsSupportsFinalization = false,
        )

        val newInfo = OverrideTeamTemplate(
            displayName = "{teamName}",
            medias = mapOf(
                TeamMediaType.CAMERA to listOf(MediaType.Image("http://photos-server/{teamName}")),
                TeamMediaType.REACTION_VIDEO to listOf(MediaType.WebRTCGrabberConnection(
                    url = "{!grabberUrl}",
                    peerName = "{teamName}",
                    streamType = "",
                    credential = null
                ))
            )
        ).process(info)
        val team = newInfo.teams["a".toTeamId()]
        assertNotNull(team)
        assertEquals(teamName, team.displayName)
        assertEquals("http://photos-server/${teamReplaced}", (team.medias[TeamMediaType.CAMERA]!![0] as MediaType.Image).url)
        assertEquals(url, (team.medias[TeamMediaType.REACTION_VIDEO]!![0] as MediaType.WebRTCGrabberConnection).url)
        assertEquals(teamName, (team.medias[TeamMediaType.REACTION_VIDEO]!![0] as MediaType.WebRTCGrabberConnection).peerName)
    }

    @Test
    fun `check non string fields`() {
        val info = contestInfo(
            customFields = mapOf(
                "hide" to "YES",
                "showInStandings" to "",
                "place" to """{"x": 1.0, "y": 2.0}""",
            )
        )

        val newInfo = OverrideTeamTemplate(
            isHidden = TemplateOrValue.Template("{hide}"),
            isOutOfContest = TemplateOrValue.Template("{showInStandings}"),
            location = TemplateOrValue.Template("{place}"),
        ).process(info)
        val team = newInfo.teams["a".toTeamId()]
        assertNotNull(team)
        assertEquals(true, team.isHidden)
        assertEquals(true, team.isOutOfContest)
        assertEquals(TeamLocation(x = 1.0, y = 2.0), team.location)
    }

    @Test
    fun `check non string fields are kept on bad values`() {
        val info = contestInfo(customFields = mapOf("place" to "not a json"))

        val newInfo = OverrideTeamTemplate(
            isHidden = TemplateOrValue.Template("{noSuchField}"),
            isOutOfContest = TemplateOrValue.Template("maybe"),
            location = TemplateOrValue.Template("{place}"),
        ).process(info)
        val team = newInfo.teams["a".toTeamId()]
        assertNotNull(team)
        assertEquals(false, team.isHidden)
        assertEquals(true, team.isOutOfContest)
        assertEquals(null, team.location)
    }

    private fun contestInfo(customFields: Map<String, String>) = ContestInfo(
        teamList = listOf(
            TeamInfo(
                id = "a".toTeamId(),
                fullName = "",
                displayName = "",
                groups = emptyList(),
                medias = emptyMap(),
                isHidden = false,
                customFields = customFields,
                hashTag = null,
                isOutOfContest = true,
                organizationId = null,
                color = null
            )
        ),
        name = "",
        resultType = ContestResultType.ICPC,
        startTime = Instant.Companion.fromEpochMilliseconds(123456),
        contestLength = 18000.seconds,
        freezeTime = 14400.seconds,
        problemList = emptyList(),
        groupList = emptyList(),
        organizationList = emptyList(),
        languagesList = emptyList(),
        penaltyRoundingMode = PenaltyRoundingMode.EACH_SUBMISSION_DOWN_TO_MINUTE,
        penaltyPerWrongAttempt = 20.minutes,
        cdsSupportsFinalization = false,
    )
}
