package org.icpclive.converter.export.clics

import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.Json
import org.icpclive.cds.*
import org.icpclive.cds.api.*
import org.icpclive.cds.scoreboard.ContestStateWithScoreboard
import org.icpclive.cds.util.stateInCompletable
import org.icpclive.clics.Url
import org.icpclive.clics.events.*
import org.icpclive.clics.objects.*
import org.icpclive.clics.objects.Award
import org.icpclive.clics.objects.Location
import org.icpclive.clics.objects.ScoreboardRow
import org.icpclive.clics.objects.TeamLocation
import org.icpclive.clics.withQueryParams
import kotlin.collections.map
import org.icpclive.cds.api.Location as ApiLocation
import org.icpclive.cds.api.TeamLocation as ApiTeamLocation

/**
 * An event, which is not created until it's known who would receive it.
 */
private sealed interface EventProducer {
    /**
     * Creates the event for a client, who can see only objects satisfying [hasAccess].
     *
     * @return null if nothing changes for this client.
     */
    fun createEvent(hasAccess: (ObjectWithId) -> Boolean): Event?
}

private class GlobalEventProducer(val event: GlobalEvent<*>) : EventProducer {
    override fun createEvent(hasAccess: (ObjectWithId) -> Boolean) = event
}

/**
 * @param new the value of the object after the event, null if it's deleted.
 * @param old the value of the object before the event, null if there was no such object.
 */
private class IdEventProducer<T : ObjectWithId>(
    private val new: T?,
    private val old: T?,
    private val create: (T?) -> Event,
) : EventProducer {
    override fun createEvent(hasAccess: (ObjectWithId) -> Boolean): Event? {
        val visibleNew = new?.takeIf(hasAccess)
        val visibleOld = old?.takeIf(hasAccess)
        // if the client could see the old value, but can't see the new one, it looks like a deletion
        return if (visibleNew == null && visibleOld == null) null else create(visibleNew)
    }
}

private typealias PendingEvent = (EventToken) -> EventProducer

internal class ClicsFeedGenerator(scope: CoroutineScope, updates: Flow<ContestStateWithScoreboard>) {
    private val eventProducers = generateEventProducers(updates)
        .shareIn(scope, SharingStarted.Eagerly, replay = Int.MAX_VALUE)
        .transformWhile {
            emit(it)
            val event = (it as? GlobalEventProducer)?.event
            event !is StateEvent || event.data.endOfUpdates == null
        }
    private fun eventFeed(hasAccess: (ObjectWithId) -> Boolean) = eventProducers.mapNotNull { it.createEvent(hasAccess) }

    private val fullEventFeed = eventFeed { true }
    private val contestFlow = fullEventFeed.filterGlobalEvent<_, ContestEvent>(scope)
    private val stateFlow = fullEventFeed.filterGlobalEvent<_, StateEvent>(scope)

    private val judgementTypesFlow = fullEventFeed.filterIdEvent<_, JudgementTypeEvent>(scope)
    private val languagesFlow = fullEventFeed.filterIdEvent<_, LanguageEvent>(scope)
    private val problemsFlow = fullEventFeed.filterIdEvent<_, ProblemEvent>(scope)
    private val groupsFlow = fullEventFeed.filterIdEvent<_, GroupEvent>(scope)
    private val organizationsFlow = fullEventFeed.filterIdEvent<_, OrganizationEvent>(scope)
    private val teamsFlow = fullEventFeed.filterIdEvent<_, TeamEvent>(scope)
    private val submissionsFlow = fullEventFeed.filterIdEvent<_, SubmissionEvent>(scope)
    private val judgementsFlow = fullEventFeed.filterIdEvent<_, JudgementEvent>(scope)
    //val runsFlow = fullEventFeed.filterIdEvent<_, RunsEvent>(scope)
    private val commentaryFlow = fullEventFeed.filterIdEvent<_, CommentaryEvent>(scope)
    private val personsFlow = fullEventFeed.filterIdEvent<_, PersonEvent>(scope)
    private val accountsFlow = fullEventFeed.filterIdEvent<_, AccountEvent>(scope)
    //val clarificationsFlow = fullEventFeed.filterIdEvent<_, ClarificationEvent>(scope)
    private val awardsFlow = fullEventFeed.filterIdEvent<_, AwardEvent>(scope)

    /**
     * Returns the feed as it's seen by a client, who has access only to objects satisfying [hasAccess].
     *
     * It's the only way to read the feed, so nothing can be sent without checking access to it.
     */
    fun withAccessPolicy(hasAccess: (ObjectWithId) -> Boolean): ClicsFeed = object : ClicsFeed {
        private fun <T : ObjectWithId> Flow<Map<String, T>>.onlyVisible() = map { it.filterValues(hasAccess) }

        override val eventFeed = eventFeed(hasAccess)
        override val contestFlow = this@ClicsFeedGenerator.contestFlow
        override val stateFlow = this@ClicsFeedGenerator.stateFlow

        override val judgementTypesFlow = this@ClicsFeedGenerator.judgementTypesFlow.onlyVisible()
        override val languagesFlow = this@ClicsFeedGenerator.languagesFlow.onlyVisible()
        override val problemsFlow = this@ClicsFeedGenerator.problemsFlow.onlyVisible()
        override val groupsFlow = this@ClicsFeedGenerator.groupsFlow.onlyVisible()
        override val organizationsFlow = this@ClicsFeedGenerator.organizationsFlow.onlyVisible()
        override val teamsFlow = this@ClicsFeedGenerator.teamsFlow.onlyVisible()
        override val submissionsFlow = this@ClicsFeedGenerator.submissionsFlow.onlyVisible()
        override val judgementsFlow = this@ClicsFeedGenerator.judgementsFlow.onlyVisible()
        override val commentaryFlow = this@ClicsFeedGenerator.commentaryFlow.onlyVisible()
        override val personsFlow = this@ClicsFeedGenerator.personsFlow.onlyVisible()
        override val accountsFlow = this@ClicsFeedGenerator.accountsFlow.onlyVisible()
        override val awardsFlow = this@ClicsFeedGenerator.awardsFlow.onlyVisible()

        override suspend fun getScoreboard(groupId: String?) = currentState.filterNotNull().first().toClicsScoreboard(groupId)
    }

    private fun sanitize(s: String) = s.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
    private val TeamId.sanitizedValue get() = sanitize(value)
    private val OrganizationId.sanitizedValue get() = sanitize(value)
    private val LanguageId.sanitizedValue get() = sanitize(value)
    private val ProblemId.sanitizedValue get() = sanitize(value)
    private val GroupId.sanitizedValue get() = sanitize(value)
    private val RunId.sanitizedValue get() = sanitize(value)
    private val PersonId.sanitizedValue get() = sanitize(value)
    private val CommentaryMessageId.sanitizedValue get() = sanitize(value)
    private val AccountId.sanitizedValue get() = sanitize(value)

    private fun ApiLocation.toClicsLocation() = Location(latitude = latitude, longitude = longitude)

    private fun ApiTeamLocation.toClicsLocation() = TeamLocation(x = x, y = y, rotation = rotation)

    private fun ProblemInfo.toClicsProblem() = Problem(
        id = id.sanitizedValue,
        ordinal = ordinal,
        label = displayName,
        name = fullName,
        rgb = color?.value,
        uuid = uuid,
        timeLimit = timeLimit,
        memoryLimit = memoryLimit,
        outputLimit = outputLimit,
        codeLimit = codeLimit,
        testDataCount = testDataCount,
        maxScore = maxScore,
        customFields = buildMap {
            putAll(customFields)
            minScore?.let { put("minScore", it.toString()) }
            if (weight != 1) put("weight", weight.toString())
            scoreMergeMode?.let { put("scoreMergeMode", it.name) }
            when (val mode = ftsMode) {
                is FtsMode.Auto -> null
                is FtsMode.Hidden -> mode
                is FtsMode.Custom -> FtsMode.Custom(mode.runId.sanitizedValue.toRunId())
            }?.let { put("ftsMode", Json.encodeToString(it)) }
            if (colorPolicy != ProblemColorPolicy.Always) put("colorPolicy", Json.encodeToString(colorPolicy))
        },
    )

    private fun GroupInfo.toClicsGroup() = Group(
        id = id.sanitizedValue,
        name = displayName,
        icpcId = icpcId,
        type = type,
        location = location?.toClicsLocation(),
        customFields = buildMap {
            if (isOutOfContest) put("isOutOfContest", "true")
        },
    )

    private fun OrganizationInfo.toClicsOrg() = Organization(
        id = id.sanitizedValue,
        name = displayName,
        formalName = fullName,
        logo = logo.mapNotNull { it.toClicsMedia() },
        country = country,
        countryFlag = countryFlag.mapNotNull { it.toClicsMedia() },
        countrySubdivision = countrySubdivision,
        countrySubdivisionFlag = countrySubdivisionFlag.mapNotNull { it.toClicsMedia() },
        icpcId = icpcId,
        twitterAccount = customFields["clicsTwitterAccount"],
        twitterHashtag = customFields["clicsTwitterHashtag"],
        customFields = customFields - setOf("clicsTwitterAccount", "clicsTwitterHashtag"),
        url = url,
        location = location?.toClicsLocation(),
    )

    private fun LanguageInfo.toClicsLang() = Language(
        id = id.sanitizedValue,
        name = name,
        extensions = extensions
    )

    private fun PersonInfo.toClicsPerson() = Person(
        id = id.sanitizedValue,
        name = name,
        icpcId = icpcId,
        teamIds = teamIds.map { it.sanitizedValue },
        title = title,
        email = email,
        sex = sex,
        role = role,
        photo = photo.mapNotNull { it.toClicsMedia() },
    )

    private fun AccountInfo.toClicsAccount() = Account(
        id = id.sanitizedValue,
        username = username,
        name = name,
        password = password?.value,
        type = type,
        teamId = teamId?.sanitizedValue,
        personId = personId?.sanitizedValue,
    )

    private fun CommentaryMessage.toClicsCommentary() = Commentary(
        id = id.sanitizedValue,
        time = time,
        contestTime = relativeTime,
        message = message,
        tags = tags,
        teamIds = teamIds.map { it.sanitizedValue },
        problemIds = problemIds.map { it.sanitizedValue },
        submissionIds = runIds.map { it.sanitizedValue },
        sourceId = sourceId?.sanitizedValue,
    )


    private fun MediaType.toClicsMedia(): File? {
        return when (this) {
            is MediaType.Object -> null
            is MediaType.Image -> File(mime ?: "image", Url(url), width = width, height = height, filename = filename, tags = tags, hash = hash)
            is MediaType.Video -> File(mime ?: "video", Url(url), filename = filename, tags = tags, hash = hash)
            is MediaType.Audio -> File(mime ?: "audio", Url(url), filename = filename, tags = tags, hash = hash)
            is MediaType.Text -> File(mime ?: "text/plain", Url(url), filename = filename, tags = tags, hash = hash)
            is MediaType.ZipArchive -> File(mime ?: "application/zip", Url(url), filename = filename, tags = tags, hash = hash)
            is MediaType.M2tsVideo -> File(mime ?: "video/m2ts", Url(url), filename = filename, tags = tags, hash = hash)
            is MediaType.HLSVideo -> File(mime ?: "application/vnd.apple.mpegurl", Url(url), filename = filename, tags = tags, hash = hash)
            is MediaType.WebRTCGrabberConnection -> File(
                mime ?: "application/vnd.webrtc-grabber.stream",
                Url(this.url).withQueryParams("peerName" to peerName, "streamType" to streamType, "credential" to (credential ?: "")), filename = filename, tags = tags, hash = hash
            )

            is MediaType.WebRTCProxyConnection -> null
        }
    }

    private fun TeamInfo.toClicsTeam() = Team(
        id = id.sanitizedValue,
        label = customFields["label"] ?: id.sanitizedValue,
        icpcId = icpcId,
        name = fullName,
        displayName = displayName,
        groupIds = groups.map { it.sanitizedValue },
        organizationId = organizationId?.sanitizedValue,
        photo = medias[TeamMediaType.PHOTO]?.mapNotNull { it.toClicsMedia() }.orEmpty(),
        video = medias[TeamMediaType.RECORD]?.mapNotNull { it.toClicsMedia() }.orEmpty(),
        desktop = medias[TeamMediaType.SCREEN]?.mapNotNull { it.toClicsMedia() }.orEmpty(),
        webcam = medias[TeamMediaType.CAMERA]?.mapNotNull { it.toClicsMedia() }.orEmpty(),
        audio = medias[TeamMediaType.AUDIO]?.mapNotNull { it.toClicsMedia() }.orEmpty(),
        backup = medias[TeamMediaType.BACKUP]?.mapNotNull { it.toClicsMedia() }.orEmpty(),
        keyLog = medias[TeamMediaType.KEYLOG]?.mapNotNull { it.toClicsMedia() }.orEmpty(),
        toolData = medias[TeamMediaType.TOOL_DATA]?.mapNotNull { it.toClicsMedia() }.orEmpty(),
        customFields = buildMap {
            putAll(customFields - setOf("label"))
            hashTag?.let { put("hashTag", it) }
            color?.let { put("color", it.value) }
            if (isOutOfContest) put("isOutOfContest", "true")
        },
        location = location?.toClicsLocation(),
    )

    private fun Verdict.toJudgmentType() = when (this) {
        Verdict.Accepted -> JudgementType("AC", "correct", solved = true, penalty = false)

        Verdict.Fail -> JudgementType("JE", "judging error", solved = false, penalty = false)
        Verdict.Ignored -> JudgementType("IG", "ignored", solved = false, penalty = false)
        Verdict.CompilationError -> JudgementType("CE", "compiler error", solved = false, penalty = false)

        Verdict.Challenged -> JudgementType("CH", "challenged", solved = false, penalty = true)

        Verdict.CompilationErrorWithPenalty -> JudgementType("CEP", "compiler error penalised", solved = false, penalty = true)
        Verdict.IdlenessLimitExceeded -> JudgementType("IL", "idleness limit", solved = false, penalty = true)
        Verdict.MemoryLimitExceeded -> JudgementType("MLE", "memory limit", solved = false, penalty = true)
        Verdict.OutputLimitExceeded -> JudgementType("OLE", "output limit", solved = false, penalty = true)
        Verdict.PresentationError -> JudgementType("PE", "presentation error", solved = false, penalty = true)
        Verdict.Rejected -> JudgementType("RE", "rejected", solved = false, penalty = true)
        Verdict.RuntimeError -> JudgementType("RTE", "run-time error", solved = false, penalty = true)
        Verdict.SecurityViolation -> JudgementType("SV", "security violation", solved = false, penalty = true)
        Verdict.TimeLimitExceeded -> JudgementType("TLE", "time limit", solved = false, penalty = true)
        Verdict.WrongAnswer -> JudgementType("WA", "wrong answer", solved = false, penalty = true)
    }

    private val judgmentTypes = Verdict.all.associateWith {
        it.toJudgmentType()
    }

    private val unknownLanguage = LanguageInfo(
        id = "unknown".toLanguageId(),
        name = "unknown",
        extensions = emptyList()
    )

    private suspend fun <ID, T : ObjectWithId> FlowCollector<PendingEvent>.updateEvent(id: ID, data: T?, oldData: T?, block : (ID, EventToken, T?) -> Event) = emit { token ->
        IdEventProducer(data, oldData) { block(id, token, it) }
    }

    private suspend fun <T> FlowCollector<PendingEvent>.updateEvent(data: T, block : (EventToken, T) -> GlobalEvent<T>) = emit { token ->
        GlobalEventProducer(block(token, data))
    }

    private fun getContest(info: ContestInfo) = Contest(
        id = sanitize(info.id),
        name = info.name,
        formalName = info.formalName,
        startTime = info.startTime,
        countdownPauseTime = (info.status as? ContestStatus.BEFORE)?.holdTime,
        duration = info.contestLength,
        scoreboardFreezeDuration = info.freezeTime?.let { info.contestLength - it },
        scoreboardThawTime = info.status.thawedAtOrNull,
        scoreboardType = when (info.resultType) {
            ContestResultType.ICPC -> "pass-fail"
            ContestResultType.IOI -> "score"
        },
        penaltyTime = info.penaltyPerWrongAttempt,
        mainScoreboardGroupId = info.mainScoreboardGroupId?.sanitizedValue,
        customFields = info.customFields,
        logo = info.logo.mapNotNull { it.toClicsMedia() },
        banner = info.banner.mapNotNull { it.toClicsMedia() },
        location = info.location?.toClicsLocation(),
    )

    private suspend fun <T: ObjectWithId> FlowCollector<PendingEvent>.diffAt(
        old: MutableMap<String, T>,
        key: String,
        new: T?,
        toFinalEvent: (String, EventToken, T?) -> Event
    ) {
        if (old[key] != new) {
            updateEvent(key, new, old[key],toFinalEvent)
            if (new == null) {
                old.remove(key)
            } else {
                old[key] = new
            }
        }
    }

    private suspend fun <T: ObjectWithId> FlowCollector<PendingEvent>.diffChange(
        old: MutableMap<String, T>,
        new: List<T>,
        toFinalEvent: (String, EventToken, T?) -> Event
    ) {
        for (n in new) {
            diffAt(old, n.id, n, toFinalEvent)
        }
    }

    private suspend fun <T : ObjectWithId> FlowCollector<PendingEvent>.diffRemove(
        old: MutableMap<String, T>,
        new: List<T>,
        toFinalEvent: (String, EventToken, T?) -> Event
    ) {
        val values = new.map { it.id }.toSet()
        for (k in old.keys.toList()) {
            if (k !in values) {
                diffAt(old, k, null, toFinalEvent)
            }
        }
    }

    private fun getState(info: ContestInfo) = when (val status = info.status) {
        is ContestStatus.BEFORE -> State(
            ended = null,
            frozen = null,
            started = null,
            finalized = null,
            thawed = null,
            endOfUpdates = null
        )

        is ContestStatus.RUNNING -> State(
            ended = null,
            frozen = status.frozenAt,
            started = status.startedAt,
            finalized = null,
            thawed = null,
            endOfUpdates = null
        )

        is ContestStatus.OVER -> State(
            ended = status.finishedAt,
            frozen = status.frozenAt,
            started = status.startedAt,
            finalized = null,
            thawed = status.thawedAt,
            endOfUpdates = null
        )
        is ContestStatus.FINALIZED -> State(
            ended = status.finishedAt,
            frozen = status.frozenAt,
            started = status.startedAt,
            finalized = status.finalizedAt,
            thawed = status.thawedAt,
            endOfUpdates = status.finalizedAt
        )
    }

    private val submissionsMap = mutableMapOf<String, Submission>()
    private val judgementsMap = mutableMapOf<String, Judgement>()

    private suspend fun FlowCollector<PendingEvent>.processRun(info: ContestInfo, run: RunInfo) {
        val endContestTime = run.testedTime ?: run.time
        val submission = Submission(
            id = run.id.sanitizedValue,
            languageId = (run.languageId ?: unknownLanguage.id).sanitizedValue,
            problemId = run.problemId.sanitizedValue,
            teamId = run.teamId.sanitizedValue,
            accountId = run.accountId?.sanitizedValue,
            time = info.startTimeOrZero + run.time,
            contestTime = run.time,
            files = run.sourceFiles.mapNotNull { it.toClicsMedia() },
            reaction = run.reactionVideos.mapNotNull { it.toClicsMedia() },
        ).takeUnless { run.isHidden }
        val judgement = when (val result = run.result) {
            is RunResult.ICPC -> Judgement(
                id = run.id.sanitizedValue,
                submissionId = run.id.sanitizedValue,
                judgementTypeId = judgmentTypes[result.verdict]?.id,
                startTime = info.startTimeOrZero + run.time,
                startContestTime = run.time,
                endTime = info.startTimeOrZero + endContestTime,
                endContestTime = endContestTime,
                current = true,
            )

            is RunResult.IOI -> Judgement(
                id = run.id.sanitizedValue,
                submissionId = run.id.sanitizedValue,
                judgementTypeId = judgmentTypes[result.wrongVerdict ?: Verdict.Accepted]?.id,
                score = result.score.sum().takeIf { result.wrongVerdict == null },
                customFields = buildMap {
                    if (result.wrongVerdict == null && result.score.size != 1) put("score", Json.encodeToString(result.score))
                },
                startTime = info.startTimeOrZero + run.time,
                startContestTime = run.time,
                endTime = info.startTimeOrZero + endContestTime,
                endContestTime = endContestTime,
                current = true,
            )
            is RunResult.InProgress -> Judgement(
                id = run.id.sanitizedValue,
                submissionId = run.id.sanitizedValue,
                startTime = info.startTimeOrZero + run.time,
                startContestTime = run.time,
                current = true,
            )
        }.takeUnless { run.isHidden }
        if (submission == null) {
            // judgement references submission, so it should be removed first
            diffAt(judgementsMap, run.id.sanitizedValue, judgement, ::JudgementEvent)
            diffAt(submissionsMap, run.id.sanitizedValue, submission, ::SubmissionEvent)
        } else {
            diffAt(submissionsMap, run.id.sanitizedValue, submission, ::SubmissionEvent)
            diffAt(judgementsMap, run.id.sanitizedValue, judgement, ::JudgementEvent)
        }
    }

    private suspend fun <T> FlowCollector<PendingEvent>.diff(oldInfo: ContestInfo?, newInfo: ContestInfo, getter: ContestInfo.() -> T, event : (EventToken, T) -> GlobalEvent<T>) {
        val old = oldInfo?.getter()
        val new = newInfo.getter()
        if (old != new) {
            updateEvent(new, event)
        }
    }

    private val groupsMap = mutableMapOf<String, Group>()
    private val orgsMap = mutableMapOf<String, Organization>()
    private val languagesMap = mutableMapOf<String, Language>()
    private val problemsMap = mutableMapOf<String, Problem>()
    private val teamsMap = mutableMapOf<String, Team>()
    private val awardsMap = mutableMapOf<String, Award>()
    private val personsMap = mutableMapOf<String, Person>()
    private val accountsMap = mutableMapOf<String, Account>()
    private val commentariesMap = mutableMapOf<String, Commentary>()

    @OptIn(InefficientContestInfoApi::class)
    private suspend fun FlowCollector<PendingEvent>.calculateDiff(oldInfo: ContestInfo?, newInfo: ContestInfo, awards: List<Award>) {
        diff(oldInfo, newInfo, ::getContest, ::ContestEvent)
        diff(oldInfo, newInfo, ::getState, ::StateEvent)
        if (oldInfo == null) {
            for (type in judgmentTypes.values) {
                updateEvent(type.id, type,  null,::JudgementTypeEvent)
            }
        }
        val clicsProblems = newInfo.problemList.filterNot { it.isHidden }.map { it.toClicsProblem() }
        val clicsGroups = newInfo.groupList.filterNot { it.isHidden }.map { it.toClicsGroup() }
        val clicsOrgs = newInfo.organizationList.map { it.toClicsOrg() }
        val clicsLangs = (newInfo.languagesList + unknownLanguage).map { it.toClicsLang() }
        val clicsTeams = newInfo.teamList.mapNotNull { it.takeUnless { it.isHidden }?.toClicsTeam() }
        val clicsPersons = newInfo.personsList.map { it.toClicsPerson() }
        val clicsAccounts = newInfo.accountsList.map { it.toClicsAccount() }

        diffChange(problemsMap, clicsProblems, ::ProblemEvent)
        diffChange(groupsMap, clicsGroups, ::GroupEvent)
        diffChange(orgsMap, clicsOrgs, ::OrganizationEvent)
        diffChange(languagesMap, clicsLangs, ::LanguageEvent)
        diffChange(teamsMap, clicsTeams, ::TeamEvent)
        diffChange(personsMap, clicsPersons, ::PersonEvent)
        diffChange(accountsMap, clicsAccounts, ::AccountEvent)

        // awards reference teams, so they must be updated after new teams appear, but before old ones are removed
        diffAwards(awards)

        diffRemove(accountsMap, clicsAccounts, ::AccountEvent)
        diffRemove(personsMap, clicsPersons, ::PersonEvent)
        diffRemove(teamsMap, clicsTeams, ::TeamEvent)
        diffRemove(groupsMap, clicsGroups, ::GroupEvent)
        diffRemove(orgsMap, clicsOrgs, ::OrganizationEvent)
        diffRemove(languagesMap, clicsLangs, ::LanguageEvent)
        diffRemove(problemsMap, clicsProblems, ::ProblemEvent)
    }

    private suspend fun FlowCollector<PendingEvent>.processCommentaryMessage(event: CommentaryMessage) {
        diffChange(
            commentariesMap,
            listOf(event.toClicsCommentary()),
            ::CommentaryEvent
        )
    }

    private suspend fun FlowCollector<PendingEvent>.diffAwards(newAwards: List<Award>) {
        diffChange(awardsMap, newAwards, ::AwardEvent)
        diffRemove(awardsMap, newAwards, ::AwardEvent)
    }

    private val currentState = MutableStateFlow<ContestStateWithScoreboard?>(null)

    private fun generateEventProducers(updates: Flow<ContestStateWithScoreboard>) : Flow<EventProducer> {
        var eventCounter = 1
        return updates.transform { state ->
            currentState.value = state
            val newAwards = state.toClicsAwards()
            when (val event = state.state.lastEvent) {
                is InfoUpdate -> calculateDiff(state.state.infoBeforeEvent, event.newInfo, newAwards)
                is RunUpdate -> {
                    processRun(state.state.infoBeforeEvent!!, event.newInfo)
                    diffAwards(newAwards)
                }
                is CommentaryMessagesUpdate -> {
                    processCommentaryMessage(event.message)
                    diffAwards(newAwards)
                }
            }
        }.map { it(EventToken("live-cds-${eventCounter++}")) }
    }

    private fun List<Pair<TeamId, Int>>.removeNotInGroup(info: ContestInfo, group: GroupId?) : List<Pair<TeamId, Int>> {
        if (group == null) return this
        return buildList {
            var curRank = 1
            var nextRank = 1
            var prevGlobalRank = -1
            for ([teamId, rank] in this@removeNotInGroup) {
                if (rank != prevGlobalRank) {
                    prevGlobalRank = rank
                    curRank = nextRank
                }
                if (info.teams[teamId]?.groups?.contains(group) != true) continue
                nextRank++
                add(teamId to curRank)
            }
        }
    }

    private fun ContestStateWithScoreboard.toClicsScoreboard(groupId: String?): Scoreboard {
        val info = state.infoAfterEvent!!
        // group_id comes from the client, so it's the sanitized id we exported, not the internal one
        val group = if (groupId == null) {
            info.mainScoreboardGroupId
        } else {
            info.groups.keys.firstOrNull { it.sanitizedValue == groupId } ?: groupId.toGroupId()
        }
        return Scoreboard(
            time = info.startTimeOrZero + lastSubmissionTime,
            contestTime = lastSubmissionTime,
            state = getState(info),
            rows = rankingAfter.order.zip(rankingAfter.ranks)
                .filter { it.second > 0 }
                .removeNotInGroup(info, group)
                .map { [teamId, rank] ->
                val row = scoreboardRowAfter(teamId)
                ScoreboardRow(
                    rank,
                    teamId.sanitizedValue,
                    ScoreboardRowScore(
                        numSolved = row.totalScore.toInt().takeIf { info.resultType == ContestResultType.ICPC },
                        totalTime = row.penalty.takeIf { info.resultType == ContestResultType.ICPC },
                        score = row.totalScore.takeIf { info.resultType == ContestResultType.IOI },
                        time = row.lastAccepted.takeIf { row.totalScore > 0 }
                    ),
                    row.problemResults.mapIndexed { index, v ->
                        when (v) {
                            is ICPCProblemResult -> ScoreboardRowProblem(
                                problemId = info.scoreboardProblems[index].id.sanitizedValue,
                                numJudged = v.wrongAttempts + (if (v.isSolved) 1 else 0),
                                numPending = v.pendingAttempts,
                                solved = v.isSolved,
                                time = v.lastSubmitTime.takeIf { v.isSolved }
                            )

                            is IOIProblemResult -> ScoreboardRowProblem(
                                problemId = info.scoreboardProblems[index].id.sanitizedValue,
                                numJudged = v.totalAttempts,
                                numPending = v.pendingAttempts,
                                score = v.score,
                                time = v.lastSubmitTime.takeIf { v.score != null }
                            )
                        }
                    }
                )
            }
        )
    }

    private fun ContestStateWithScoreboard.toClicsAwards() = buildList {
        val info = state.infoAfterEvent!!
        for (award in rankingAfter.awards) {
            add(Award(sanitize(award.id), award.citation, award.teams.map { it.sanitizedValue }))
        }
        for ([index, problem] in info.scoreboardProblems.withIndex()) {
            add(
                Award(
                    "first-to-solve-${problem.id.sanitizedValue}",
                "First to solve problem ${problem.displayName}",
                rankingAfter.order.map { it to scoreboardRowAfter(it) }
                    .filter {
                        when (val result = it.second.problemResults[index]) {
                            is ICPCProblemResult -> result.isFirstToSolve
                            is IOIProblemResult -> result.isFirstBest
                        }
                    }
                    .map { it.first.sanitizedValue }
            ))
        }
    }
    private inline fun <X: Any, reified T: GlobalEvent<X>> Flow<Event>.filterGlobalEvent(scope: CoroutineScope) = filterIsInstance<T>()
        .map { it.data }
        .stateInCompletable(scope)

    private inline fun <X: ObjectWithId, reified T: IdEvent<X>> Flow<Event>.filterIdEvent(scope: CoroutineScope) = filterIsInstance<T>()
        .runningFold(persistentMapOf<String, X>()) { accumulator, value ->
            val data = value.data
            if (data == null) {
                accumulator.removing(value.id)
            } else {
                accumulator.putting(value.id, data)
            }
        }.stateInCompletable(scope, emptyMap())

}