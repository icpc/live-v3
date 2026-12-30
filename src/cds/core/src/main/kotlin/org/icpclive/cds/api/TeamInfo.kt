package org.icpclive.cds.api

import kotlinx.serialization.*

@JvmInline
@Serializable
public value class TeamId internal constructor(public val value: String) {
    override fun toString(): String = value
}

public fun String.toTeamId(): TeamId = TeamId(this)
public fun Int.toTeamId(): TeamId = toString().toTeamId()
public fun Long.toTeamId(): TeamId = toString().toTeamId()


@Serializable
public enum class TeamMediaType {
    @SerialName("camera")
    CAMERA,

    @SerialName("screen")
    SCREEN,

    @SerialName("record")
    RECORD,

    @SerialName("photo")
    PHOTO,

    @SerialName("reactionVideo")
    REACTION_VIDEO,

    @SerialName("achievement")
    ACHIEVEMENT,

    @SerialName("audio")
    AUDIO,

    @SerialName("backup")
    BACKUP,

    @SerialName("keylog")
    KEYLOG,

    @SerialName("toolData")
    TOOL_DATA,
}

@Serializable
public data class TeamInfo(
    val id: TeamId,
    @SerialName("name") val fullName: String,
    @SerialName("shortName") val displayName: String,
    val groups: List<GroupId>,
    val hashTag: String?,
    val medias: Map<TeamMediaType, List<MediaType>>,
    val isHidden: Boolean,
    val isOutOfContest: Boolean,
    val organizationId: OrganizationId?,
    @Serializable(with = ColorSerializer::class) val color: Color? = null,
    @Required val customFields: Map<String, String> = emptyMap(),
    @Required val reactionVideoTemplate: List<MediaType>? = null,
    @Required val sourceTemplate: List<MediaType>? = null,
    val location: TeamLocation? = null,
    val icpcId: String? = null,
)