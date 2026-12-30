package org.icpclive.clics.objects

import org.icpclive.ksp.clics.*
import kotlin.time.Duration
import kotlin.time.Instant

@SinceClics(FeedVersion.`2020_03`)
@EventSerialName("judgements")
public data class Judgement(
    @Required override val id: String,
    @Required public val submissionId: String,
    @Required public val startContestTime: Duration,
    @Required public val startTime: Instant,
    public val endTime: Instant? = null,
    public val endContestTime: Duration? = null,
    public val judgementTypeId: String? = null,
    @SinceClics(FeedVersion.`2026_01`) public val simplifiedJudgementTypeId: String? = null,
    public val score: Double? = null,
    public val maxRunTime: Double? = null,
    @SinceClics(FeedVersion.`2026_01`) public val current: Boolean? = null,
    @JsonName("icpclive:custom_fields") public val customFields: Map<String, String> = emptyMap()
): ObjectWithId
