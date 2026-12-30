package org.icpclive.cds.tunning

import io.ktor.http.*
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.serializer
import org.icpclive.cds.api.*
import org.icpclive.cds.util.logger
import org.icpclive.cds.util.runCatchingIfNotCancellation
import kotlin.enums.enumEntries


private val templateRegex = SerializableRegex("\\{(!?[a-z0-9A-Z_.-]*)}")

public interface TemplateSubstitutor {
    public fun substitute(data: String, sanitizer: (String) -> String): String
}

public fun TemplateSubstitutor.substituteUrlSafe(data: String): String = substitute(data) { it.encodeURLParameter() }

public fun TemplateSubstitutor.substitute(type: MediaType): MediaType {
    return when (type) {
        is MediaType.Image -> type.copy(url = substituteUrlSafe(type.url))
        is MediaType.Video -> type.copy(url = substituteUrlSafe(type.url))
        is MediaType.M2tsVideo -> type.copy(url = substituteUrlSafe(type.url))
        is MediaType.HLSVideo -> type.copy(url = substituteUrlSafe(type.url))
        is MediaType.Object -> type.copy(url = substituteUrlSafe(type.url))
        is MediaType.WebRTCProxyConnection -> type.copy(url = substituteUrlSafe(type.url))
        is MediaType.WebRTCGrabberConnection -> type.copy(
            url = substituteUrlSafe(type.url),
            peerName = substituteRaw(type.peerName),
            credential = type.credential?.let { substituteRaw(it) }
        )
        is MediaType.Audio -> type.copy(url = substituteUrlSafe(type.url))
        is MediaType.Text -> type.copy(url = substituteUrlSafe(type.url))
        is MediaType.ZipArchive -> type.copy(url = substituteUrlSafe(type.url))
    }
}
public fun TemplateSubstitutor.substituteRaw(data: String): String = substitute(data) { it }

@JvmName("substituteRawNullable")
public fun TemplateSubstitutor.substituteRaw(data: String?): String? = data?.let { substituteRaw(it) }
@JvmName("substituteUrlNullable")
public fun TemplateSubstitutor.substituteUrlSafe(data: String?): String? = data?.let { substituteUrlSafe(it) }
@JvmName("substituteNullable")
public fun TemplateSubstitutor.substitute(data: MediaType?): MediaType? = data?.let { substitute(it) }


internal class TemplateSubstitutorImpl(private val data: JsonObject) : TemplateSubstitutor {
    private fun getByKey(key: String): String? {
        var result: JsonElement = data
        val parts = key.split(".")
        for (part in parts) {
            result = when (result) {
                is JsonArray -> part.toIntOrNull()?.let { result.getOrNull(it) }
                is JsonObject -> result[part]
                else -> null
            } ?: return null
        }
        return when (result) {
            is JsonArray, is JsonObject -> Json.encodeToString(result)
            JsonNull -> null
            is JsonPrimitive -> result.content
        }
    }


    private fun String.getTemplateValue(
        sanitizer: (String) -> String
    ): String {
        return replace(templateRegex) {
            val str = it.groups[1]!!.value
            if (str.startsWith("!")) {
                getByKey(str.removePrefix("!"))
            } else {
                getByKey(str)?.let(sanitizer)
            } ?: it.value
        }
    }


    override fun substitute(data: String, sanitizer: (String) -> String): String = data.getTemplateValue(sanitizer)
}

internal fun getSubstitutor(
    regexes: Map<String, TemplateRegexParser>,
    teamInfo: TeamInfo?,
    orgInfo: OrganizationInfo?,
    problemInfo: ProblemInfo? = null,
): TemplateSubstitutor {
    return buildTemplateSubstitutor {
        teamInfo?.let(::addTeam)
        orgInfo?.let(::addOrganization)
        problemInfo?.let(::addProblem)
        regexes.forEach { (name, parser) -> addRegex(name, parser) }
    }
}

/**
 * @see [OverrideTeamTemplate] for details
 */
@Serializable
public class TemplateRegexParser(
    public val from: String,
    public val rules: Map<SerializableRegex, Map<String, String>>,
)

internal fun String.hasNoUnsubstitutedRegex() = takeUnless { it.contains(templateRegex) }

internal fun String?.toBooleanOrNullAndWarn(fieldName: String): Boolean? = when (val value = this?.trim()?.lowercase()) {
    null, "" -> null
    "true", "yes" -> true
    "false", "no" -> false
    else -> {
        templateLogger.warning { "Can't interpret `$value` as a boolean value of `$fieldName`, ignoring it" }
        null
    }
}

private inline fun <T: Any> String?.toNumberOrNullAndWarn(typeName: String, fieldName: String, parse: (String) -> T?): T? {
    val value = this?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return parse(value).also {
        if (it == null) templateLogger.warning { "Can't interpret `$value` as $typeName value of `$fieldName`, ignoring it" }
    }
}

internal fun String?.toIntOrNullAndWarn(fieldName: String): Int? =
    toNumberOrNullAndWarn("an integer", fieldName) { it.toIntOrNull() }

internal fun String?.toDoubleOrNullAndWarn(fieldName: String): Double? =
    toNumberOrNullAndWarn("a number", fieldName) { it.toDoubleOrNull()?.takeIf(Double::isFinite) }

internal inline fun <reified T: Enum<T>> String?.toEnumOrNullAndWarn(fieldName: String): T? =
    toOneOfOrNullAndWarn(enumEntries<T>(), fieldName) { it.name }

internal fun <T: Any> String?.toOneOfOrNullAndWarn(options: Iterable<T>, fieldName: String, name: (T) -> String): T? {
    val value = this?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return options.firstOrNull { name(it).equals(value, ignoreCase = true) }.also {
        if (it == null) templateLogger.warning { "Can't interpret `$value` as a value of `$fieldName`, ignoring it" }
    }
}

internal fun <T: Any> String?.toObjectOrNullAndWarn(serializer: DeserializationStrategy<T>, fieldName: String): T? {
    val value = this?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return runCatchingIfNotCancellation { Json.decodeFromString(serializer, value) }
        .onFailure { templateLogger.warning { "Can't interpret `$value` as a value of `$fieldName`, ignoring it: ${it.message}" } }
        .getOrNull()
}

internal inline fun <reified T: Any> String?.toObjectOrNullAndWarn(fieldName: String): T? {
    return toObjectOrNullAndWarn(serializer<T>(), fieldName)
}


private val templateLogger = logger(TemplateSubstitutor::class)

public class TemplateSubstitutionBuilder @PublishedApi internal constructor() {
    private var map = mutableMapOf<String, JsonElement>()

    public fun addJson(key: String, value: JsonElement) {
        map[key] = value
    }
    public fun addTeam(info: TeamInfo, name: String = "team", withFlatCustomFields: Boolean = true) {
        val teamJson = Json.encodeToJsonElement(info) as JsonObject
        addJson(name, buildJsonObject {
            for ((k, v) in teamJson) {
                put(k, v)
                if (k == "name") put("fullName", v)
                if (k == "shortName") put("displayName", v)
            }
        })
        if (withFlatCustomFields) {
            for ((k, v) in (teamJson["customFields"] as? JsonObject).orEmpty()) {
                addJson(k, v)
            }
        }
    }
    public fun addOrganization(info: OrganizationInfo, name: String = "org") {
        addJson(name, Json.encodeToJsonElement(info) as JsonObject)
    }
    public fun addProblem(info: ProblemInfo, name: String = "problem", withFlatCustomFields: Boolean = true) {
        val problemJson = Json.encodeToJsonElement(info) as JsonObject
        addJson(name, buildJsonObject {
            for ((k, v) in problemJson) {
                put(k, v)
                if (k == "name") put("fullName", v)
                if (k == "letter") put("displayName", v)
            }
        })
        if (withFlatCustomFields) {
            for ((k, v) in (problemJson["customFields"] as? JsonObject).orEmpty()) {
                addJson(k, v)
            }
        }
    }
    public fun addRegex(groupName: String, parser: TemplateRegexParser, name: String = "regexes") {
        fun <T> Result<T>.getOrNullAndWarn(regex: Regex, value: String, replacement: String? = null): T? {
            exceptionOrNull()?.let {
                logger(OverrideTeamTemplate::class).error(it) {
                    "Problems during executing regular expression `${regex}` on value `$value` with replacement `$replacement`"
                }
            }
            return getOrNull()
        }

        val fromValue = with (build()) { substituteRaw(parser.from) }
        val result = buildMap {
            for ((regex, extras) in parser.rules) {
                val match = runCatchingIfNotCancellation {
                    regex.matchEntire(fromValue)
                }.getOrNullAndWarn(regex, fromValue, null) ?: continue
                for ([index, group] in match.groupValues.withIndex().drop(1)) {
                    put("$index", group)
                }
                for ((key, value) in extras) {
                    put(key, runCatchingIfNotCancellation {
                        regex.replace(fromValue, value)
                    }.getOrNullAndWarn(regex, fromValue, value) ?: continue)
                }
                break
            }
        }
        val oldValue = (map[name] as? JsonObject)
        val newValue = mapOf(groupName to JsonObject(result.mapValues { JsonPrimitive(it.value) })) + oldValue.orEmpty()
        addJson(name, JsonObject(newValue))
    }

    @PublishedApi
    internal fun build(): TemplateSubstitutor = TemplateSubstitutorImpl(JsonObject(map))
}

public inline fun buildTemplateSubstitutor(block: TemplateSubstitutionBuilder.() -> Unit): TemplateSubstitutor = TemplateSubstitutionBuilder().apply(block).build()