package org.icpclive.cds.plugins.clics

import io.ktor.http.URLBuilder
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.icpclive.cds.api.*
import org.icpclive.cds.api.Color
import org.icpclive.cds.settings.Credential
import org.icpclive.cds.util.logger
import org.icpclive.cds.api.Location
import org.icpclive.cds.api.TeamLocation
import org.icpclive.clics.events.*
import org.icpclive.clics.objects.*
import org.icpclive.clics.objects.Location as ClicsLocation
import org.icpclive.clics.objects.TeamLocation as ClicsTeamLocation
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

internal class ClicsModel {
    private var contestInfoListener: (suspend (ContestInfo) -> Unit)? = null
    private var runInfoListener: (suspend (RunInfo) -> Unit)? = null
    private var commentaryMessageListener: (suspend (CommentaryMessage) -> Unit)? = null

    private val judgementTypes = mutableMapOf<String, JudgementType>()
    private val problems = mutableMapOf<String, Problem>()
    private val languages = mutableMapOf<String, Language>()
    private val organizations = mutableMapOf<String, Organization>()
    private val teams = mutableMapOf<String, Team>()
    private val submissions = mutableMapOf<String, Submission>()
    private val removedSubmissionIds = mutableSetOf<String>()
    private val commentaries = mutableMapOf<String, Commentary>()
    private val submissionJudgmentIds = mutableMapOf<String, MutableSet<String>>()
    private val judgements = mutableMapOf<String, Judgement>()
    private val runs = mutableMapOf<String, Run>()
    private val judgmentRunIds = mutableMapOf<String, MutableSet<String>>()
    private val groups = mutableMapOf<String, Group>()
    private val persons = mutableMapOf<String, Person>()
    private val accounts = mutableMapOf<String, Account>()

    private var contest: Contest? = null
    private var state: State? = null

    fun resetListeners() {
        contestInfoListener = null
        runInfoListener = null
        commentaryMessageListener = null
    }

    suspend fun setContestInfoListener(callback: suspend (ContestInfo) -> Unit) {
        contestInfoListener = callback
        callback(contestInfo)
    }
    suspend fun setRunInfoListener(callback: suspend (RunInfo) -> Unit) {
        runInfoListener = callback
        for (i in submissions.values) {
            callback(i.toApi())
        }
    }
    suspend fun setCommentaryMessageListener(callback: suspend (CommentaryMessage) -> Unit) {
        commentaryMessageListener = callback
        for (i in commentaries.values) {
            callback(i.toApi())
        }
    }
    private suspend fun contestInfoUpdated() {
        contestInfoListener?.invoke(contestInfo)
    }
    private suspend fun submissionUpdated(id: String?) {
        runInfoListener?.invoke(submissions[id]?.toApi() ?: return)
    }
    private suspend fun commentaryUpdated(id: String) {
        commentaryMessageListener?.invoke(commentaries[id]?.toApi() ?: return)
    }

    private fun File.toApi(): MediaType? {
        val mime = mime ?: return null
        val href = href?.value ?: return null
        return when {
            mime.startsWith("application/vnd.webrtc-grabber.stream") -> {
                val url = URLBuilder(href)
                val parameters = url.parameters.build()
                url.parameters.clear()
                MediaType.WebRTCGrabberConnection(
                    url = url.buildString(),
                    peerName = parameters["peerName"] ?: return null,
                    streamType = parameters["streamType"] ?: return null,
                    credential = parameters["credential"]?.takeIf { it.isNotEmpty() },
                    filename = filename,
                    hash = hash,
                    tags = tags,
                    mime = mime,
                )
            }
            mime.startsWith("image") -> MediaType.Image(url = href, width = width, height = height, filename = filename, hash = hash, tags = tags, mime = mime)
            mime.startsWith("audio") -> MediaType.Audio(url = href, filename = filename, hash = hash, tags = tags, mime = mime)
            mime.startsWith("video/m2ts") -> MediaType.M2tsVideo(url = href, filename = filename, hash = hash, tags = tags, mime = mime)
            mime.startsWith("video/mp2t") -> MediaType.M2tsVideo(url = href, filename = filename, hash = hash, tags = tags, mime = mime)
            mime.startsWith("application/vnd.apple.mpegurl") -> MediaType.HLSVideo(url = href, filename = filename, hash = hash, tags = tags, mime = mime)
            mime.startsWith("video") -> MediaType.Video(url = href, filename = filename, hash = hash, tags = tags, mime = mime)
            mime.startsWith("text") -> MediaType.Text(url = href, filename = filename, hash = hash, tags = tags, mime = mime)
            mime.startsWith("application/zip") -> MediaType.ZipArchive(url = href, filename = filename, hash = hash, tags = tags, mime = mime)
            else -> null
        }
    }

    private fun ClicsLocation.toApi() = Location(latitude = latitude, longitude = longitude)

    private fun ClicsTeamLocation.toApi() = TeamLocation(x = x, y = y, rotation = rotation)

    private fun Group.toApi(): GroupInfo =
        GroupInfo(
            id.toGroupId(),
            name!!,
            isHidden = false,
            isOutOfContest = customFields["isOutOfContest"].toBoolean(),
            icpcId = icpcId,
            type = type,
            location = location?.toApi(),
        )

    private fun AccountId.toFakeTeamId() = "account$$${value}".toTeamId()

    private fun Account.toFakeTeam() = TeamInfo(
        id = id.toTeamId(),
        fullName = name ?: id,
        displayName = name ?: id,
        groups = emptyList(),
        hashTag = null,
        medias = emptyMap(),
        isHidden = true,
        isOutOfContest = true,
        organizationId = null,
        color = null,
        customFields = emptyMap(),
        reactionVideoTemplate = null,
        sourceTemplate = null,
    )

    private fun Team.toApi(): TeamInfo {
        val teamOrganization = organizationId?.let { organizations[it] }
        return TeamInfo(
            id = id.toTeamId(),
            fullName = name,
            displayName = displayName ?: name,
            isHidden = hidden ?: false,
            groups = buildList {
                for (group in groupIds) {
                    groups[group]?.let {
                        add(it.id.toGroupId())
                    }
                }
                teamOrganization?.country?.takeIf { it.isNotEmpty() }?.let { add(it.toGroupId()) }
            },
            hashTag = customFields["hashTag"] ?: teamOrganization?.twitterHashtag,
            color = customFields["color"]?.toColor(),
            medias = buildMap {
                put(TeamMediaType.PHOTO, photo.mapNotNull { it.toApi() })
                put(TeamMediaType.RECORD, video.mapNotNull { it.toApi() })
                put(TeamMediaType.CAMERA, webcam.mapNotNull { it.toApi() })
                put(TeamMediaType.SCREEN, desktop.mapNotNull { it.toApi() })
                put(TeamMediaType.AUDIO, audio.mapNotNull { it.toApi() })
                put(TeamMediaType.BACKUP, backup.mapNotNull { it.toApi() })
                put(TeamMediaType.KEYLOG, keyLog.mapNotNull { it.toApi() })
                put(TeamMediaType.TOOL_DATA, toolData.mapNotNull { it.toApi() })
            }.filterValues { it.isNotEmpty() },
            organizationId = organizationId?.toOrganizationId(),
            isOutOfContest = customFields["isOutOfContest"]?.toBooleanStrictOrNull()
                ?: (contest?.mainScoreboardGroupId != null && contest?.mainScoreboardGroupId !in groupIds),
            customFields = buildMap {
                putAll(customFields - setOf("hashTag", "color", "isOutOfContest"))
                put("clicsTeamFullName", name)
                put("clicsTeamDisplayName", displayName ?: name)
                label?.let { put("label", it) }
            },
            location = location?.toApi(),
            icpcId = icpcId,
        )
    }

    private fun Submission.toApi(): RunInfo {
        val judgment = submissionJudgmentIds[id]?.mapNotNull { judgements[it] }?.filter { it.current != false }?.maxByOrNull { it.startContestTime }
        val problem = problems[problemId]
        val passedTests = judgment?.id?.let { judgmentRunIds[it] }?.size ?: 0
        val judgementType = judgementTypes[judgment?.judgementTypeId ?: judgment?.simplifiedJudgementTypeId]
        return RunInfo(
            id = id.toRunId(),
            result = if (judgementType == null) {
                val part = when (val count = problem?.testDataCount) {
                    null, 0 -> 0.0
                    else -> minOf(passedTests.toDouble() / count, 1.0)
                }
                RunResult.InProgress(part)
            } else {
                val verdict = Verdict.lookup(
                    shortName = judgementType.id,
                    isAccepted = judgementType.solved,
                    isAddingPenalty = judgementType.penalty,
                )
                when (resultType) {
                    ContestResultType.ICPC -> verdict.toICPCRunResult()
                    ContestResultType.IOI -> RunResult.IOI(
                        score = judgment?.customFields?.get("score")?.toScoreList() ?: listOf(judgment?.score ?: 0.0),
                        wrongVerdict = verdict.takeIf { judgment?.score == null },
                    )
                }
            },
            problemId = problemId.toProblemId(),
            teamId = (teamId?.toTeamId() ?: accountId?.toAccountId()?.toFakeTeamId()) ?: error("Either account or team should be set for submission $id"),
            time = contestTime,
            testedTime = judgment?.endContestTime,
            reactionVideos = reaction?.mapNotNull { it.toApi() } ?: emptyList(),
            languageId = languageId?.toLanguageId(),
            isHidden = id in removedSubmissionIds,
            sourceFiles = files.mapNotNull { it.toApi() },
            accountId = accountId?.toAccountId()
        )
    }

    private fun Problem.toApi() = ProblemInfo(
        id = id.toProblemId(),
        displayName = label,
        fullName = name,
        ordinal = ordinal,
        color = rgb?.toColor(),
        maxScore = if (resultType == ContestResultType.IOI) maxScore else null,
        minScore = if (resultType == ContestResultType.IOI) customFields["minScore"]?.toDoubleOrNull() else null,
        weight = customFields["weight"]?.toIntOrNull() ?: 1,
        scoreMergeMode = customFields["scoreMergeMode"]?.let { mode -> ScoreMergeMode.entries.firstOrNull { it.name == mode } },
        ftsMode = customFields["ftsMode"]?.toFtsMode() ?: FtsMode.Auto,
        colorPolicy = customFields["colorPolicy"]?.toColorPolicy() ?: ProblemColorPolicy.Always,
        customFields = customFields - setOf("minScore", "weight", "scoreMergeMode", "ftsMode", "colorPolicy"),
        uuid = uuid,
        timeLimit = timeLimit,
        memoryLimit = memoryLimit,
        outputLimit = outputLimit,
        codeLimit = codeLimit,
        testDataCount = testDataCount,
    )

    private fun String.toColor(): Color? = takeIf { it.isNotBlank() }?.let { Color.normalize(it) }

    private fun String.toFtsMode(): FtsMode? = decodeCustomField("ftsMode", FtsMode.serializer())

    private fun String.toColorPolicy(): ProblemColorPolicy? = decodeCustomField("colorPolicy", ProblemColorPolicy.serializer())

    private fun String.toScoreList(): List<Double>? = decodeCustomField("score", ListSerializer(Double.serializer()))

    private fun <T: Any> String.decodeCustomField(name: String, serializer: KSerializer<T>): T? = try {
        Json.decodeFromString(serializer, this)
    } catch (e: SerializationException) {
        logger(ClicsModel::class).warning { "Can't interpret `$this` as $name, ignoring it: ${e.message}" }
        null
    }

    private fun Organization.toApi() = OrganizationInfo(
        id = id.toOrganizationId(),
        displayName = name ?: formalName ?: id,
        fullName = formalName ?: name ?: id,
        logo = logo.mapNotNull { it.toApi() },
        country = country,
        countryFlag = countryFlag.mapNotNull { it.toApi() },
        countrySubdivision = countrySubdivision,
        countrySubdivisionFlag = countrySubdivisionFlag.mapNotNull { it.toApi() },
        customFields = buildMap {
            putAll(customFields)
            twitterHashtag?.let { put("clicsTwitterHashtag", it) }
            twitterAccount?.let { put("clicsTwitterAccount", it) }
        },
        url = url,
        location = location?.toApi(),
        icpcId = icpcId,
    )

    private fun Language.toApi() = LanguageInfo(
        id = id.toLanguageId(),
        name = name,
        extensions = extensions
    )
    private fun Person.toApi() = PersonInfo(
        id = id.toPersonId(),
        name = name ?: id,
        role = role ?: "other",
        icpcId = icpcId,
        teamIds = teamIds.map { it.toTeamId() },
        title = title,
        email = email,
        sex = sex,
        photo = photo.mapNotNull { it.toApi() }
    )

    private fun Account.toApi() = AccountInfo(
        id = id.toAccountId(),
        username = username,
        password = password?.let { Credential("***", it) },
        name = name,
        type = type ?: "other",
        teamId = teamId?.toTeamId() ?: id.toAccountId().toFakeTeamId(),
        personId = personId?.toPersonId(),
    )

    private val resultType: ContestResultType
        get() = when (contest?.scoreboardType) {
            "score" -> ContestResultType.IOI
            else -> ContestResultType.ICPC
        }

    private val status: ContestStatus
        get() {
            val state = state
            return when {
                state?.endOfUpdates != null -> ContestStatus.FINALIZED(
                    startedAt = state.started!!,
                    finishedAt = state.ended!!,
                    finalizedAt = state.endOfUpdates!!,
                    frozenAt = state.frozen,
                    thawedAt = state.thawed
                )

                state?.ended != null -> ContestStatus.OVER(
                    startedAt = state.started!!,
                    finishedAt = state.ended!!,
                    frozenAt = state.frozen,
                    thawedAt = state.thawed
                )

                state?.started != null -> ContestStatus.RUNNING(
                    startedAt = state.started!!,
                    frozenAt = state.frozen
                )

                else -> ContestStatus.BEFORE(
                    scheduledStartAt = contest?.startTime,
                    holdTime = contest?.countdownPauseTime
                )
            }
        }

    val contestInfo: ContestInfo
        get() = ContestInfo(
            name = contest?.name ?: contest?.formalName ?: "Unknown",
            status = status,
            resultType = resultType,
            contestLength = contest?.duration ?: 5.hours,
            freezeTime = contest?.let { it.duration - (it.scoreboardFreezeDuration ?: Duration.ZERO) } ?: 4.hours,
            problemList = problems.values.map { it.toApi() },
            teamList = teams.values.map { it.toApi() } + accounts.values.filter { it.teamId == null }.map { it.toFakeTeam() },
            groupList = groups.values.map { it.toApi() },
            penaltyPerWrongAttempt = contest?.penaltyTime ?: 20.minutes,
            penaltyRoundingMode = PenaltyRoundingMode.EACH_SUBMISSION_DOWN_TO_MINUTE,
            organizationList = organizations.values.map { it.toApi() },
            languagesList = languages.values.map { it.toApi() },
            personsList = persons.values.map { it.toApi() },
            accountsList = accounts.values.map { it.toApi() },
            cdsSupportsFinalization = true,
            customFields = contest?.customFields ?: emptyMap(),
            mainScoreboardGroupId = contest?.mainScoreboardGroupId?.toGroupId(),
            id = contest?.id ?: "contest",
            formalName = contest?.let { it.formalName ?: it.name } ?: "Unknown",
            logo = contest?.logo?.mapNotNull { it.toApi() } ?: emptyList(),
            banner = contest?.banner?.mapNotNull { it.toApi() } ?: emptyList(),
            location = contest?.location?.toApi(),
        )

    private inline fun <reified T: ObjectWithId> putInSet(set: MutableMap<String, T>, id: String, data: T?) {
        if (data == null) {
            set.remove(id)
        } else {
            require(id == data.id) {
                "Mismatch of id in event and ${T::class.simpleName} object: in event = ${id}, in object = ${data.id}"
            }
            set[id] = data
        }
    }

    private inline fun <reified T> putInSetWithRemoved(set: MutableMap<String, T>, removed: MutableSet<String>, id: String, data: T?, getId: T.() -> String) {
        if (data == null) {
            removed.add(id)
        } else {
            require(id == data.getId()) {
                "Mismatch of id in event and ${T::class.simpleName} object: in event = ${id}, in object = ${data.getId()}"
            }
            set[id] = data
            removed.remove(id)
        }
    }

    private inline fun <reified T: ObjectWithId> putInSetLinked(
        set: MutableMap<String, T>,
        id: String,
        data: T?,
        referenceSet: MutableMap<String, MutableSet<String>>,
        getReferenceId: T.() -> String
    ) : List<String> = buildList {
        val old = set[id]
        old?.getReferenceId()?.let {
            referenceSet[it]?.remove(id)
            add(it)
        }
        data?.getReferenceId()?.let {
            referenceSet.getOrPut(it) { mutableSetOf() }.add(id)
            add(it)
        }
        putInSet(set, id, data)
    }.distinct()

    private suspend fun processContest(contest: Contest?) {
        require(contest != null) { "Removing contest is not supported" }
        this.contest = contest
        contestInfoUpdated()
    }

    private suspend fun processLanguage(id: String, language: Language?) {
        putInSet(languages, id, language)
        contestInfoUpdated()
    }

    private suspend fun processPerson(id: String, person: Person?) {
        putInSet(persons, id, person)
        contestInfoUpdated()
    }

    private suspend fun processProblem(id: String, problem: Problem?) {
        putInSet(problems, id, problem)
        contestInfoUpdated()
    }
    private suspend fun processAccount(id: String, account: Account?) {
        putInSet(accounts, id, account)
        contestInfoUpdated()
    }

    private suspend fun processOrganization(id: String, organization: Organization?) {
        putInSet(organizations, id, organization)
        contestInfoUpdated()
    }

    private suspend fun processTeam(id: String, team: Team?) {
        putInSet(teams, id, team)
        contestInfoUpdated()
    }

    private suspend fun processJudgementType(id: String, judgementType: JudgementType?) {
        putInSet(judgementTypes, id, judgementType)
        for ((_, submission) in submissions) {
            if (submissionJudgmentIds[submission.id]?.any { judgements[it]?.judgementTypeId == id } == true) {
                submissionUpdated(submission.id)
            }
        }
    }

    private suspend fun processGroup(id: String, group: Group?) {
        putInSet(groups, id, group)
        contestInfoUpdated()
    }

    private suspend fun processSubmission(id: String, submission: Submission?) {
        if (submission != null && submission.teamId == null && submission.accountId == null) {
            logger(ClicsModel::class).error {
                "Ignoring submissions without both team or account"
            }
            putInSetWithRemoved(submissions, removedSubmissionIds, id, null, Submission::id)
        } else {
            putInSetWithRemoved(submissions, removedSubmissionIds, id, submission, Submission::id)
        }
        submissionUpdated(id)
    }

    private suspend fun processJudgement(id: String, judgement: Judgement?) {
        putInSetLinked(
            set = judgements,
            id = id,
            data = judgement,
            referenceSet = submissionJudgmentIds,
            getReferenceId = Judgement::submissionId
        ).forEach { submissionUpdated(it) }
    }

    private suspend fun processRun(id: String, run: Run?) {
        putInSetLinked(
            set = runs,
            id = id,
            data = run,
            referenceSet = judgmentRunIds,
            getReferenceId = Run::judgementId
        ).forEach { judgements[it]?.let { j -> submissionUpdated(j.submissionId)} }
    }

    private suspend fun processCommentary(id: String, commentary: Commentary?) {
        putInSet(commentaries, id, commentary)
        commentaryUpdated(id)
    }

    private fun Commentary.toApi() = CommentaryMessage(
        id.toCommentaryMessageId(),
        message,
        time,
        contestTime,
        teamIds?.map { it.toTeamId() } ?: emptyList(),
        submissionIds?.map { it.toRunId() } ?: emptyList(),
        tags = tags,
        problemIds = problemIds?.map { it.toProblemId() } ?: emptyList(),
        sourceId = sourceId?.toPersonId(),
    )

    private suspend fun processState(state: State?) {
        require(state != null) { "Removing state is not supported" }
        this.state = state
        contestInfoUpdated()
    }

    private suspend fun <T : ObjectWithId> processBatch(batch: List<T>, keys: Set<String>, single: suspend (String, T?) -> Unit) {
        for (kid in keys.toSet() - batch.map { it.id }.toSet()) {
            single(kid, null)
        }
        for (e in batch) {
            single(e.id, e)
        }
    }

    suspend fun processEvent(event: Event) {
        when (event) {
            is BatchCommentaryEvent -> processBatch(event.data, commentaries.keys, ::processCommentary)
            is BatchGroupEvent -> processBatch(event.data, groups.keys, ::processGroup)
            is BatchJudgementEvent -> processBatch(event.data, judgements.keys, ::processJudgement)
            is BatchJudgementTypeEvent ->  processBatch(event.data, judgementTypes.keys, ::processJudgementType)
            is BatchLanguageEvent -> processBatch(event.data, languages.keys, ::processLanguage)
            is BatchOrganizationEvent -> processBatch(event.data, organizations.keys, ::processOrganization)
            is BatchProblemEvent -> processBatch(event.data, problems.keys, ::processProblem)
            is BatchRunEvent -> processBatch(event.data, runs.keys, ::processRun)
            is BatchSubmissionEvent -> processBatch(event.data, submissions.keys, ::processSubmission)
            is BatchTeamEvent -> processBatch(event.data, teams.keys, ::processTeam)
            is BatchPersonEvent -> processBatch(event.data, persons.keys, ::processPerson)
            is BatchAccountEvent -> processBatch(event.data, accounts.keys, ::processAccount)
            is ContestEvent -> processContest(event.data)
            is ProblemEvent -> processProblem(event.id, event.data)
            is OrganizationEvent -> processOrganization(event.id, event.data)
            is TeamEvent -> processTeam(event.id, event.data)
            is StateEvent -> processState(event.data)
            is JudgementTypeEvent -> processJudgementType(event.id, event.data)
            is GroupEvent -> processGroup(event.id, event.data)
            is LanguageEvent -> processLanguage(event.id, event.data)
            is SubmissionEvent -> processSubmission(event.id, event.data)
            is JudgementEvent -> processJudgement(event.id, event.data)
            is RunEvent -> processRun(event.id, event.data)
            is CommentaryEvent -> processCommentary(event.id, event.data)
            is PersonEvent -> processPerson(event.id, event.data)
            is AccountEvent -> processAccount(event.id, event.data)
            is AwardEvent, is ClarificationEvent -> {}
            is BatchAwardEvent, is BatchClarificationEvent -> {}
        }
    }

}
