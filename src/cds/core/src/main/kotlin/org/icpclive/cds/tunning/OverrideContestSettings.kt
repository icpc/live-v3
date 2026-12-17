package org.icpclive.cds.tunning

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.icpclive.cds.api.*
import org.icpclive.cds.util.ListOrSingleElementSerializer
import org.icpclive.cds.util.getLogger
import org.icpclive.cds.util.serializers.DurationInSecondsSerializer
import org.icpclive.cds.util.serializers.HumanTimeSerializer
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * A rule overriding basic settings of contest.
 *
 * All fields can be null, existing values are not changed in that case.
 *
 * If any of [startTime]/[contestLength]/[holdTime] is updated this can change [ContestStatus],
 * based on current time. In particular, overriding [startTime] to the same value can be used
 * to fix contest system reporting start time in the past, but contest in [ContestStatus.BEFORE] state.
 *
 * @param id Identifier of the contest, only used in export.
 * @param name The name of the contest
 * @param formalName Full name of the contest. Defaults to [name], only used in admin and export.
 * @param logo Logo of the contest, intended to have an aspect ratio near 1:1.
 * @param banner Banner of the contest, intended to have a large aspect ratio, around 8:1.
 * @param location Location where the contest is held.
 * @param startTime Start time of the contest.
 * @param contestLength Length of contest. Serialized in seconds as `contestLengthSeconds`
 * @param freezeTime Moment of the contest, when the freeze starts. Serialized in seconds as `freezeTimeSeconds`
 * @param holdTime Stopped timer value in before state. Ignored, if resulting contest state is not [ContestStatus.BEFORE].
 */
@Serializable
@SerialName("overrideContestSettings")
public data class OverrideContestSettings(
    public val id: String? = null,
    public val name: String? = null,
    public val formalName: String? = null,
    @Serializable(with = ListOrSingleElementSerializer::class) public val logo: List<MediaType>? = null,
    @Serializable(with = ListOrSingleElementSerializer::class) public val banner: List<MediaType>? = null,
    public val location: Location? = null,
    @Serializable(with = HumanTimeSerializer::class)
    public val startTime: Instant? = null,
    @Serializable(with = DurationInSecondsSerializer::class)
    @SerialName("contestLengthSeconds")
    public val contestLength: Duration? = null,
    @Serializable(with = DurationInSecondsSerializer::class)
    @SerialName("freezeTimeSeconds")
    public val freezeTime: Duration? = null,
    @Serializable(with = DurationInSecondsSerializer::class)
    @SerialName("holdTimeSeconds")
    public val holdTime: Duration? = null,
    public val customFields: Map<String, String?>? = null,
): TuningRule {
    override fun process(info: ContestInfo): ContestInfo {
        val status = ContestStatus.byCurrentTime(
            startTime ?: info.startTime,
            freezeTime ?: info.freezeTime,
            contestLength ?: info.contestLength,
            holdTime ?: (info.status as? ContestStatus.BEFORE)?.holdTime
        )
        val realStatus = if (status is ContestStatus.OVER && (info.status is ContestStatus.FINALIZED || info.status is ContestStatus.RUNNING && info.status.isFake)) {
            info.status
        } else {
            status.withThawedAt(info.status.thawedAtOrNull)
        }
        if (realStatus != info.status) {
            logger.info { "Contest status is overridden to ${realStatus}, contestLength = ${(contestLength ?: info.contestLength)}" }
        }
        return info.copy(
            id = id ?: info.id,
            name = name ?: info.name,
            formalName = formalName ?: info.formalName,
            logo = logo ?: info.logo,
            banner = banner ?: info.banner,
            location = location ?: info.location,
            status = realStatus,
            contestLength = contestLength ?: info.contestLength,
            freezeTime = freezeTime ?: info.freezeTime,
            customFields = mergeMaps(info.customFields, customFields)
        )
    }

    public companion object {
        private val logger by getLogger()
    }
}