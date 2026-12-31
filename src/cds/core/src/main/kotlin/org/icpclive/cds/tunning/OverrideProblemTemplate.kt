package org.icpclive.cds.tunning

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.icpclive.cds.api.*

/**
 * This is a rule, allowing to update many problems in the same way.
 *
 * Each field is transformed to the corresponding field of [OverrideProblems.Override].
 *
 * Fields, which are not strings in [OverrideProblems.Override], can be set here either as is, or as strings, so that substitutions can be used. Substitutions are done only in strings.
 * As strings, boolean ones accept `true`/`yes` and `false`/`no` in any case, numeric ones accept numbers, enum ones accept the name of the value in any case, object ones accept json.
 * For such fields, empty value, as well as a value which can't be interpreted, means the field is not overridden.
 * Fields, which are strings in [OverrideProblems.Override], are set to the result of substitution as is, even if it is empty.
 *
 * All string values are used after substitution of templates of form `{variableName}` to corresponding values.
 * The following variable names are supported:
 * * `{problem.id}`, `{problem.displayName}`, `{problem.fullName}`, `{problem.ordinal}`, `{problem.color}` - corresponding property of a problem.
 * * `{regexes.group.value}` - values parsed by [regexes] field of current rule, see later for details
 * * `{customFieldName}` - value from problem [ProblemInfo.customFields]
 *
 * The operation is atomic, all updates happen at the same time. So substitution can't use value set by this operation.
 * If you need this, you can add several instances of the rule.
 *
 * @see [OverrideTeamTemplate] for details on how [regexes] work.
 *
 */
@Serializable
@SerialName("overrideProblemTemplate")
public data class OverrideProblemTemplate(
    public val regexes: Map<String, TemplateRegexParser> = emptyMap(),
    public val displayName: String? = null,
    public val fullName: String? = null,
    public val color: String? = null,
    public val ordinal: TemplateOrValue<Int>? = null,
    public val minScore: TemplateOrValue<Double>? = null,
    public val maxScore: TemplateOrValue<Double>? = null,
    public val scoreMergeMode: String? = null,
    public val isHidden: TemplateOrValue<Boolean>? = null,
    public val weight: TemplateOrValue<Int>? = null,
    public val ftsMode: TemplateOrValue<FtsMode>? = null,
    public val colorPolicy: TemplateOrValue<ProblemColorPolicy>? = null,
    public val customFields: Map<String, String>? = null,
    public val uuid: String? = null,
    @SerialName("timeLimitSeconds") public val timeLimit: TemplateOrValue<Double>? = null,
    @SerialName("memoryLimitMegabytes") public val memoryLimit: TemplateOrValue<Double>? = null,
    @SerialName("outputLimitMegabytes") public val outputLimit: TemplateOrValue<Double>? = null,
    @SerialName("codeLimitKilobytes") public val codeLimit: TemplateOrValue<Double>? = null,
    public val testDataCount: TemplateOrValue<Int>? = null,
): Desugarable, TuningRule {
    override fun process(info: ContestInfo): ContestInfo {
        return desugar(info).process(info)
    }

    @OptIn(InefficientContestInfoApi::class)
    override fun desugar(info: ContestInfo): TuningRule {
        return OverrideProblems(
            info.problemList.associate { problemInfo ->
                with(getSubstitutor(regexes, null, null, problemInfo)) {
                    problemInfo.id to OverrideProblems.Override(
                        displayName = substituteRaw(displayName),
                        fullName = substituteRaw(fullName),
                        color = substituteRaw(color)?.toColorOrNull(),
                        ordinal = substitute(ordinal) { it.toIntOrNullAndWarn("ordinal") },
                        minScore = substitute(minScore) { it.toDoubleOrNullAndWarn("minScore") },
                        maxScore = substitute(maxScore) { it.toDoubleOrNullAndWarn("maxScore") },
                        scoreMergeMode = substituteRaw(scoreMergeMode).toEnumOrNullAndWarn("scoreMergeMode"),
                        isHidden = substitute(isHidden) { it.toBooleanOrNullAndWarn("isHidden") },
                        weight = substitute(weight) { it.toIntOrNullAndWarn("weight") },
                        ftsMode = substitute(ftsMode) { it.toObjectOrNullAndWarn("ftsMode") },
                        colorPolicy = substitute(colorPolicy) { it.toObjectOrNullAndWarn("colorPolicy") },
                        customFields = customFields?.mapValues { substituteRaw(it.value) },
                        uuid = substituteRaw(uuid),
                        timeLimit = substitute(timeLimit) { it.toDoubleOrNullAndWarn("timeLimitSeconds") },
                        memoryLimit = substitute(memoryLimit) { it.toDoubleOrNullAndWarn("memoryLimitMegabytes") },
                        outputLimit = substitute(outputLimit) { it.toDoubleOrNullAndWarn("outputLimitMegabytes") },
                        codeLimit = substitute(codeLimit) { it.toDoubleOrNullAndWarn("codeLimitKilobytes") },
                        testDataCount = substitute(testDataCount) { it.toIntOrNullAndWarn("testDataCount") },
                    )
                }
            }
        )
    }
}
