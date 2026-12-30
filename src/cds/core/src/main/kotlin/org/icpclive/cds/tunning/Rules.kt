package org.icpclive.cds.tunning

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.serializer
import org.icpclive.cds.api.*
import org.icpclive.cds.util.jsonForConfigs
import org.icpclive.cds.util.logger
import org.icpclive.cds.util.runCatchingIfNotCancellation
import java.io.InputStream

private fun SerialDescriptor.unwrapInlines(): SerialDescriptor = if (isInline) elementDescriptors.first().unwrapInlines() else this

/**
 * Normalizes a field name, so that neither case nor `_`/`-` separators matter,
 * i.e. `icpc_id`, `ICPC-Id` and `icpcId` are all the same field.
 */
public fun normalizeFieldName(name: String): String = name.filter { it.isLetterOrDigit() }.lowercase()

private val fieldsLogger = logger(TuningRule::class)

private const val CUSTOM_FIELDS = "customFields"

private class KnownField(val name: String, val descriptor: SerialDescriptor)

private fun <T> KSerializer<T>.decodeIgnoringBadFields(json: JsonObject, id: Any?): T? {
    val serializer = this
    fun decode(value: JsonObject) = runCatchingIfNotCancellation { Json.decodeFromJsonElement(serializer, value) }
    decode(json).getOrNull()?.let { return it }
    val goodFields = buildJsonObject {
        for ((k, v) in json) {
            val result = decode(JsonObject(mapOf(k to v)))
            if (result.isSuccess) {
                put(k, v)
            } else {
                fieldsLogger.warning { "Can't interpret `$v` as a value of `$k` of `$id`, ignoring it: ${result.exceptionOrNull()?.message}" }
            }
        }
    }
    return decode(goodFields)
        .onFailure { fieldsLogger.warning { "Can't interpret fields of `$id`, ignoring all of them: ${it.message}" } }
        .getOrNull()
}

private inline fun <K, reified T> fieldsToOverrideImpl(rules: Map<K, Map<String, String>>) : Map<K, T> {
    val s = serializer<T>()
    val knownFields = buildMap {
        val descriptor = s.descriptor
        for ([index, element] in descriptor.elementNames.withIndex()) {
            if (element == CUSTOM_FIELDS) continue
            put(normalizeFieldName(element), KnownField(element, descriptor.getElementDescriptor(index).unwrapInlines()))
        }
    }
    return rules.mapNotNull { (id, data) ->
        val json = buildJsonObject {
            val customData = mutableMapOf<String, String>()
            for ([k, v] in data) {
                val knownField = knownFields[normalizeFieldName(k)]
                if (knownField == null) {
                    customData[k] = v
                    continue
                }
                val value = when (knownField.descriptor.kind) {
                    PrimitiveKind.STRING -> JsonPrimitive(v)
                    SerialKind.ENUM -> v.toOneOfOrNullAndWarn(knownField.descriptor.elementNames, knownField.name) { it }?.let(::JsonPrimitive)
                    PrimitiveKind.INT -> v.toIntOrNullAndWarn(knownField.name)?.let(::JsonPrimitive)
                    PrimitiveKind.DOUBLE -> v.toDoubleOrNullAndWarn(knownField.name)?.let(::JsonPrimitive)
                    PrimitiveKind.BOOLEAN -> v.toBooleanOrNullAndWarn(knownField.name)?.let(::JsonPrimitive)
                    else -> v.toObjectOrNullAndWarn<JsonElement>(knownField.name)
                } ?: continue
                if (put(knownField.name, value) != null) {
                    fieldsLogger.warning { "Several fields are matching `${knownField.name}`, the last one is used" }
                }
            }
            put(CUSTOM_FIELDS, JsonObject(customData.mapValues { JsonPrimitive(it.value) }))
        }
        s.decodeIgnoringBadFields(json, id)?.let { id to it }
    }.toMap()
}


/**
 * This is a base interface for all rules in advanced.json file.
 *
 * Ideally, all information should be received from the contest system.
 * Unfortunately, in the real world, it's not always possible, or information
 * can be not fully correct or convenient to display.
 *
 * To deal with it, you can specify advanced.json file containing a list of [TuningRule]s,
 * which would update existing information loaded from the contest system.
 */
@Serializable
public sealed interface TuningRule {
    public companion object {
        public fun listFromString(input: String): List<TuningRule> = jsonForConfigs.decodeFromString(input)
        public fun listFromInputStream(input: InputStream): List<TuningRule> = jsonForConfigs.decodeFromStream(input)
        public fun tryListFromLegacyFormatFromString(input: String): List<TuningRule>? = runCatching {
            AdvancedProperties.fromString(input).toRulesList()
        }.getOrNull()

        public fun tryListFromLegacyFormatFromInputStream(input: InputStream): List<TuningRule>? = runCatching {
            AdvancedProperties.fromInputStream(input).toRulesList()
        }.getOrNull()

        public fun fromTeamFields(input: Map<String, Map<String, String>>): TuningRule {
            return OverrideTeams(rules = fieldsToOverrideImpl(input.mapKeys { it.key.toTeamId() }))
        }
        public fun fromOrganizationFields(input: Map<String, Map<String, String>>): TuningRule {
            return OverrideOrganizations(rules = fieldsToOverrideImpl(input.mapKeys { it.key.toOrganizationId() }))
        }
        public fun fromProblemFields(input: Map<String, Map<String, String>>): TuningRule {
            return OverrideProblems(rules = fieldsToOverrideImpl(input.mapKeys { it.key.toProblemId() }))
        }
    }

    public fun process(info: ContestInfo): ContestInfo
}

// for schema generation
@Suppress("unused")
@JvmInline
@Serializable
internal value class TuningRuleList(val list: List<TuningRule>)

/**
 * A helper interface for rules that can be represented as more basic but verbose rule, if [ContestInfo] provided.
 */
public interface Desugarable {
    public fun desugar(info: ContestInfo): TuningRule
}

/**
 * A helper interface for rules that can be represented as more basic but verbose rule.
 * Mostly, such rules are just shortcuts to something more basic
 */
public interface SimpleDesugarable : Desugarable {
    public fun desugar(): TuningRule
    override fun desugar(info: ContestInfo): TuningRule = desugar()
}

private fun <K, V> mapOfNotNull(vararg pairs: Pair<K, V?>): Map<K, V> =
    pairs.filter { it.second != null }.associate { it.first to it.second!! }

internal fun AdvancedProperties.toRulesList(): List<TuningRule> = buildList buildRulesList@{
    if (contestName != null || startTime != null || contestLength != null || freezeTime != null || holdTime != null) {
        add(OverrideContestSettings(
            name = contestName,
            startTime = startTime,
            contestLength = contestLength,
            freezeTime = freezeTime,
            holdTime = holdTime
        ))
    }
    if (scoreboardOverrides != null && (scoreboardOverrides.penaltyPerWrongAttempt != null || scoreboardOverrides.showTeamsWithoutSubmissions != null || scoreboardOverrides.penaltyRoundingMode != null)) {
        add(OverrideScoreboardSettings(scoreboardOverrides.penaltyPerWrongAttempt, scoreboardOverrides.showTeamsWithoutSubmissions, scoreboardOverrides.penaltyRoundingMode))
    }
    fun TeamRegexOverrides.process(from: String) {
        if (organizationRegex != null || groupRegex != null || customFields != null) {
            add(
                OverrideTeamTemplate(
                    regexes = mapOfNotNull(
                        "org" to organizationRegex?.regexes?.let {
                            TemplateRegexParser(
                                from = from,
                                rules = it.mapValues { mapOf("id" to it.value) }
                            )
                        },
                        "group" to groupRegex?.entries?.let {
                            TemplateRegexParser(
                                from = from,
                                rules = it.associate { it.value to mapOf("id" to it.key) }
                            )
                        },
                        "custom" to customFields?.let {
                            val data = buildList {
                                for ((k, v) in it) {
                                    for ((regex, replace) in v.regexes) {
                                        add(Triple("${k}Value", regex, replace))
                                    }
                                }
                            }.groupBy({ it.second.toString() }, { it.first to it.third })
                                .mapValues { it.value.toMap() }
                            TemplateRegexParser(
                                from = from,
                                rules = data.mapKeys { Regex(it.key) }
                            )
                        }
                    ),
                    organizationId = "{regexes.org.id}".takeIf { organizationRegex != null },
                    extraGroups = listOf("{regexes.group.id}").takeIf { groupRegex != null },
                    customFields = customFields?.entries?.associate { it.key to "{regexes.custom.${it.key}Value}" }
                )
            )
        }
    }
    teamNameRegexes?.process("{team.fullName}")
    teamIdRegexes?.process("{team.id}")
    if (groupOverrides != null && groupOverrides.any { it.value.isHidden != null || it.value.isOutOfContest != null || it.value.displayName != null }) {
        add(OverrideGroups(groupOverrides))
    }
    if (organizationOverrides != null && organizationOverrides.any { it.value.fullName != null || it.value.logo != null || it.value.displayName != null }) {
        add(OverrideOrganizations(organizationOverrides))
    }

    if (teamOverrideTemplate != null) {
        val template = OverrideTeamTemplate(
            displayName = teamOverrideTemplate.displayName,
            fullName = teamOverrideTemplate.fullName,
            hashTag = teamOverrideTemplate.hashTag,
            medias = teamOverrideTemplate.medias?.mapValues { listOfNotNull(it.value) },
            color = teamOverrideTemplate.color
        )
        val serialized = Json.encodeToString(template)
        val templateFixed = Json.decodeFromString<OverrideTeamTemplate>(
            serialized
                .replace("{teamId}", "{team.id}")
                .replace("{orgDisplayName}", "{org.displayName}")
                .replace("{orgFullName}", "{org.fullName}")
        )
        add(templateFixed)
    }

    if (teamOverrides != null) {
        add(OverrideTeams(teamOverrides))
    }

    if (problemOverrides != null) {
        add(OverrideProblems(problemOverrides))
    }
    if (awardsSettings != null) {
        (val championTitle, val groupsChampionTitles, val rankAwardsMaxRank, val medalsExtra = medals, val medalGroups, val manual) = awardsSettings
        val medals = buildList {
            val original = medalGroups + medalsExtra.takeIf { it.isNotEmpty() }?.let { AwardChain(medalsExtra, emptyList(), emptyList()) }
            addAll(original.filterNotNull())
        }
        if (championTitle != null || groupsChampionTitles.isNotEmpty() || rankAwardsMaxRank != 0 || medals.isNotEmpty() || manual.isNotEmpty()) {
            add(AddKnownAwards(
                championTitle = championTitle,
                groupsChampionTitles = groupsChampionTitles.takeIf { it.isNotEmpty() },
                rankAwardsMaxRank = rankAwardsMaxRank.takeIf { it != 0 },
            ))
        }
        for (i in medals) {
            add(AddAwardChain(
                awards = i.awards,
                groups = i.groups,
                excludedGroups = i.excludedGroups,
                organizationLimit = i.organizationLimit,
                organizationLimitCustomField = i.organizationLimitCustomField,
            ))
        }
    }
    if (queueSettings != null) {
        add(OverrideQueue(queueSettings.waitTime, queueSettings.firstToSolveWaitTime, queueSettings.featuredRunWaitTime, queueSettings.inProgressRunWaitTime, queueSettings.maxQueueSize, queueSettings.maxUntestedRun))
    }
}

/**
 * Converts values in [ContestInfo] to overrides in [TuningRule]s.
 */
@OptIn(InefficientContestInfoApi::class)
public fun ContestInfo.toRulesList(): List<TuningRule> {
    return listOf(
        OverrideContestSettings(
            name = name,
            startTime = startTime,
            contestLength = contestLength,
            freezeTime = freezeTime,
            holdTime = (status as? ContestStatus.BEFORE)?.holdTime,
            customFields = customFields,
        ),
        OverrideTeams(
            rules = teamList.associate {
                it.id to OverrideTeams.Override(
                    fullName = it.fullName,
                    displayName = it.displayName,
                    organizationId = it.organizationId,
                    hashTag = it.hashTag,
                    groups = it.groups,
                    medias = it.medias,
                    customFields = it.customFields,
                    isHidden = it.isHidden,
                    isOutOfContest = it.isOutOfContest,
                    color = it.color,
                    extraGroups = null,
                )
            }
        ),
        OverrideProblems(
            rules = problemList.associate {
                it.id to OverrideProblems.Override(
                    displayName = it.displayName,
                    fullName = it.fullName,
                    color = it.color,
                    ordinal = it.ordinal,
                    minScore = it.minScore,
                    maxScore = it.maxScore,
                    scoreMergeMode = it.scoreMergeMode,
                    isHidden = it.isHidden,
                    weight = it.weight,
                    ftsMode = it.ftsMode,
                    customFields = it.customFields,
                    uuid = it.uuid,
                    timeLimit = it.timeLimit,
                    memoryLimit = it.memoryLimit,
                    outputLimit = it.outputLimit,
                    codeLimit = it.codeLimit,
                    testDataCount = it.testDataCount,
                )
            }
        ),
        OverrideGroups(
            rules = groupList.associate {
                it.id to OverrideGroups.Override(
                    displayName = it.displayName,
                    isHidden = it.isHidden,
                    isOutOfContest = it.isOutOfContest,
                )
            }
        ),
        OverrideOrganizations(
            rules = organizationList.associate {
                it.id to OverrideOrganizations.Override(
                    displayName = it.displayName,
                    fullName = it.fullName,
                    logo = it.logo,
                    country = it.country,
                    countryFlag = it.countryFlag,
                    countrySubdivision = it.countrySubdivision,
                    countrySubdivisionFlag = it.countrySubdivisionFlag,
                    customFields = it.customFields
                )
            }
        ),
        OverridePersons(
            rules = personsList.associate {
                it.id to OverridePersons.Override(
                    name = it.name,
                    role = it.role,
                    icpcId = it.icpcId,
                    teamIds = it.teamIds,
                    title = it.title,
                    email = it.email,
                    sex = it.sex,
                    photo = it.photo,
                )
            }
        ),
        OverrideScoreboardSettings(
            penaltyPerWrongAttempt = penaltyPerWrongAttempt,
            penaltyRoundingMode = penaltyRoundingMode,
            problemColorPolicy = problemColorPolicy,
            showTeamsWithoutSubmissions = showTeamsWithoutSubmissions,
        ),
        *awardsSettings.map {  AddAwardChain(
            awards = it.awards,
            groups = it.groups,
            excludedGroups = it.excludedGroups,
            organizationLimit = it.organizationLimit,
            organizationLimitCustomField = it.organizationLimitCustomField,
        ) }.toTypedArray(),
        OverrideQueue(
            waitTime = queueSettings.waitTime,
            firstToSolveWaitTime = queueSettings.firstToSolveWaitTime,
            featuredRunWaitTime = queueSettings.featuredRunWaitTime,
            inProgressRunWaitTime = queueSettings.inProgressRunWaitTime,
            maxQueueSize = queueSettings.maxQueueSize,
            maxUntestedRun = queueSettings.maxUntestedRun,
        ),
    )
}

public fun TuningRule.toFilteredJsonObject(fields: Set<String>) : JsonObject? {
    val formatter = Json {
        encodeDefaults = true
        explicitNulls = true
    }

    val serializer = object : JsonTransformingSerializer<TuningRule>(TuningRule.serializer()) {
        override fun transformSerialize(element: JsonElement): JsonElement {
            if (element !is JsonObject) return element
            if ("all" in fields) return element
            val prefix = element["type"]?.jsonPrimitive?.content?.removePrefix("override")?.lowercase() ?: return element
            if (fields.none { it.startsWith(prefix) }) return JsonNull
            if ("$prefix.all" in fields || prefix in fields) return element
            val filtered = if ("rules" !in element) {
                JsonObject(element.filterKeys { it == "type" || "$prefix.${it.lowercase()}" in fields })
            } else {
                JsonObject(element.mapValues { (k, v) ->
                    if (k == "rules" && v is JsonObject) {
                        val filteredRules = v.mapValues { (_, value) ->
                            if (value is JsonObject) {
                                val sub = value.filterKeys { "$prefix.${it.lowercase()}" in fields }
                                if (sub.isNotEmpty()) JsonObject(sub) else JsonNull
                            } else {
                                value
                            }
                        }.filterValues { it !is JsonNull }
                        if (filteredRules.isNotEmpty()) {
                            JsonObject(filteredRules)
                        } else {
                            JsonNull
                        }
                    } else {
                        v
                    }
                }.filterValues { it !is JsonNull })
            }
            if (filtered.keys.any { it != "type" }) return filtered
            return JsonNull
        }
    }
    return formatter.encodeToJsonElement(serializer, this) as? JsonObject
}