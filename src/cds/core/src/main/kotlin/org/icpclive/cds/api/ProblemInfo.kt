package org.icpclive.cds.api

import kotlinx.serialization.*
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.*
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import org.icpclive.cds.util.getLogger

@JvmInline
@Serializable
public value class ProblemId internal constructor(public val value: String) {
    override fun toString(): String = value
}

public fun String.toProblemId(): ProblemId = ProblemId(this)
public fun Int.toProblemId(): ProblemId = toString().toProblemId()
public fun Long.toProblemId(): ProblemId = toString().toProblemId()


public enum class ScoreMergeMode {
    /**
     * For each tests group in the problem, get maximum score over all submissions.
     */
    MAX_PER_GROUP,

    /**
     * Get maximum total score over all submissions
     */
    MAX_TOTAL,

    /**
     * Get score from last submission
     */
    LAST,

    /**
     * Get score from last submissions, ignoring submissions, which didn't pass preliminary testing (e.g. on sample tests)
     */
    LAST_OK,

    /**
     * Get the sum of scores over all submissions
     */
    SUM
}

@Serializable
public sealed class FtsMode {
    @Serializable
    @SerialName("auto")
    public object Auto : FtsMode()
    @Serializable
    @SerialName("hidden")
    public object Hidden : FtsMode()
    @Serializable
    @SerialName("custom")
    public data class Custom(val runId: RunId) : FtsMode()
}

/**
 * Defines when the real color of a problem is shown.
 *
 * In [Always], [AfterStart] and [WhenSolved], [ProblemInfo.color] is the real color of the problem.
 * In [BeforeStart] and [BeforeSolved], [ProblemInfo.color] is a temporary replacement, and the real color is stored in the policy.
 *
 * When the color is replaced, [AfterStart] becomes [BeforeStart], and [WhenSolved] becomes [BeforeSolved].
 * When the real color is revealed, the opposite happens. So neither of the colors is ever lost.
 */
@Serializable
public sealed class ProblemColorPolicy {
    /**
     * Always show the problem color
     */
    @Serializable
    @SerialName("always")
    public data object Always : ProblemColorPolicy()

    /**
     * Replace the problem color with [colorBeforeStart] until contest start
     */
    @Serializable
    @SerialName("afterStart")
    public data class AfterStart(@Serializable(with = ColorSerializer::class) val colorBeforeStart: Color? = null) : ProblemColorPolicy()

    /**
     * Replace the problem color with [colorBeforeSolved] until the problem is solved
     */
    @Serializable
    @SerialName("whenSolved")
    public data class WhenSolved(@Serializable(with = ColorSerializer::class) val colorBeforeSolved: Color? = null) : ProblemColorPolicy()

    /**
     * The problem color is shown only before contest start, and is replaced with [colorAfterStart] after it
     */
    @Serializable
    @SerialName("beforeStart")
    public data class BeforeStart(@Serializable(with = ColorSerializer::class) val colorAfterStart: Color? = null) : ProblemColorPolicy()

    /**
     * The problem color is shown only until the problem is solved, and is replaced with [colorWhenSolved] after it
     */
    @Serializable
    @SerialName("beforeSolved")
    public data class BeforeSolved(@Serializable(with = ColorSerializer::class) val colorWhenSolved: Color? = null) : ProblemColorPolicy()
}

@Serializable
public data class ProblemInfo(
    val id: ProblemId,
    @SerialName("letter") val displayName: String,
    @SerialName("name") val fullName: String,
    val ordinal: Int,
    @Required val minScore: Double? = null,
    @Required val maxScore: Double? = null,
    @Required @Serializable(with = ColorSerializer::class) val color: Color? = null,
    @Required val scoreMergeMode: ScoreMergeMode? = null,
    @Required val isHidden: Boolean = false,
    @Required val weight: Int = 1,
    @Required val ftsMode: FtsMode = FtsMode.Auto,
    @Required val colorPolicy: ProblemColorPolicy = ProblemColorPolicy.Always,
    @Required val customFields: Map<String, String> = emptyMap(),
    val uuid: String? = null,
    @SerialName("timeLimitSeconds") val timeLimit: Double? = null,
    @SerialName("memoryLimitMegabytes") val memoryLimit: Double? = null,
    @SerialName("outputLimitMegabytes") val outputLimit: Double? = null,
    @SerialName("codeLimitKilobytes") val codeLimit: Double? = null,
    val testDataCount: Int? = null,
)

@JvmInline
public value class Color internal constructor(public val value: String) {
    public companion object {
        private val log by getLogger()
        private fun String.twice() = flatMap { listOf(it, it) }.joinToString("")
        public fun normalize(data: String): Color? {
            return runCatching {
                 val colorValue = if (data.startsWith("0x")) {
                    val r = data.removePrefix("0x").toUInt(radix = 16)
                    if (data.length == 10) {
                        r.rotateLeft(8)
                    } else {
                        (r shl 8) or 0xFFu
                    }
                } else {
                    val str = data.removePrefix("#")
                    when (str.length) {
                        8 -> str.toUInt(radix = 16)
                        6 -> (str+"FF").toUInt(radix = 16)
                        3 -> (str+"F").twice().toUInt(radix = 16)
                        4 -> str.twice().toUInt(radix = 16)
                        else -> throw NumberFormatException("Invalid color string length")
                    }
                }
                Color("#%06x".format(colorValue.toInt() ushr 8))
            }.getOrElse {  e ->
                log.error(e) { "Failed to parse color from $data" }
                null
            }
        }
    }
}


internal fun String.toColorOrNull(): Color? = trim().takeIf { it.isNotEmpty() }?.let { Color.normalize(it) }

public object ColorSerializer : KSerializer<Color?> {
    private val delegate = String.serializer().nullable
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("Color", PrimitiveKind.STRING).nullable

    override fun serialize(encoder: Encoder, value: Color?) {
        delegate.serialize(encoder, value?.value)
    }

    override fun deserialize(decoder: Decoder): Color? = delegate.deserialize(decoder)?.toColorOrNull()
}