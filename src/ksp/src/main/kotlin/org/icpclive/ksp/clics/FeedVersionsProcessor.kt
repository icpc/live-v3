package org.icpclive.ksp.clics

import com.google.devtools.ksp.*
import com.google.devtools.ksp.processing.*
import com.google.devtools.ksp.symbol.*
import org.icpclive.ksp.common.*
import kotlin.time.*

@OptIn(KspExperimental::class)
private fun KSType.render(feedVersion: FeedVersion?) : String = render {
    if (feedVersion != null && declaration.isAnnotationPresent(SinceClics::class)) {
        "org.icpclive.clics.${feedVersion.packageName}.objects.${declaration.simpleName.asString()}"
    } else {
        declaration.qualifiedName?.asString()!!
    }
}


class FeedVersionsProcessor(private val generator: CodeGenerator, val logger: KSPLogger) : SymbolProcessor {
    override val apiFeatures = enabledApiFeatures

    enum class EventType {
        NO, ID, GLOBAL,
    }

    class ObjectDescription(
        val names: List<String>,
        val qualifiedName: String,
        val simpleName: String,
        val eventType: EventType,
        val sinceVersion: FeedVersion,
        val eventName: String,
        val batchEventName: String,
        val containingFile: KSFile,
        val declaration: KSClassDeclaration,
    )

    private val files = mutableListOf<KSFile>()
    private val allObjects = mutableListOf<ObjectDescription>()

    @OptIn(KspExperimental::class)
    override fun process(resolver: Resolver): List<KSAnnotated> {
        val ifaces = resolver.getSymbolsWithAnnotation(SinceClics::class.qualifiedName!!).filterIsInstance<KSClassDeclaration>()
        val [toProcess, ret] = ifaces.partition { it.validate(apiFeatures = apiFeatures) }

        files.addAll(toProcess.map { it.containingFile!! })

        val objects = toProcess.map {
            val isNoEvent = it.isAnnotationPresent(NoEvent::class)
            val classSerialNames = it.getAnnotationsByType(EventSerialName::class).singleOrNull()?.names?.toList()?.takeIf { it.isNotEmpty() } ?: run {
                if (!isNoEvent) {
                    logger.error("class ${it} must have @EventSerialName")
                }
                listOf("")
            }
            val isIdEvent = it.getAllProperties().any { it.simpleName.asString() == "id" } && it.simpleName.asString() != "Contest"
            ObjectDescription(
                names = classSerialNames,
                qualifiedName = it.qualifiedName!!.asString(),
                simpleName = it.simpleName.asString(),
                eventType = when {
                    isNoEvent -> EventType.NO
                    isIdEvent -> EventType.ID
                    else -> EventType.GLOBAL
                },
                sinceVersion = it.getAnnotationsByType(SinceClics::class).single().feedVersion,
                eventName = "${it.simpleName.asString()}Event",
                batchEventName = "Batch${it.simpleName.asString()}Event",
                containingFile = it.containingFile!!,
                declaration = it
            )
        }

        for (obj in objects) {
            for (feedVersion in FeedVersion.entries.filter { it >= obj.sinceVersion }) {
                generateVersionObjectSerializer(feedVersion, obj)
            }
        }
        for (obj in objects.filter { it.eventType != EventType.NO }) {
            generator.generateFile(
                dependencies = Dependencies(true, obj.containingFile),
                packageName = "org.icpclive.clics.events",
                fileName = obj.eventName
            ) {
                if (obj.eventType == EventType.ID) {
                    withParameters(
                        "public class ${obj.eventName}",
                        listOf(
                            "override val id: String",
                            "override val token: org.icpclive.clics.events.EventToken?",
                            "override val data: ${obj.qualifiedName}?",
                        ),
                        render = { +it },
                        end = ": IdEvent<${obj.qualifiedName}>"
                    )
                    withParameters(
                        "public class Batch${obj.eventName}",
                        listOf(
                            "override val token: org.icpclive.clics.events.EventToken?",
                            "override val data: kotlin.collections.List<${obj.qualifiedName}>",
                        ),
                        render = { +it },
                        end = ": BatchEvent<${obj.qualifiedName}>"
                    )
                } else {
                    withParameters(
                        "public class ${obj.eventName}",
                        listOf(
                            "override val token: org.icpclive.clics.events.EventToken?",
                            "override val data: ${obj.qualifiedName}",
                        ),
                        render = { +it },
                        end = ": GlobalEvent<${obj.qualifiedName}>"
                    )
                }
            }

        }
        allObjects.addAll(objects)
        return ret
    }

    private fun String.toSnakeCase() : String {
        return replace(Regex("[A-Z]")) { "_${it.value.lowercase()}" }
    }

    private fun KSType.isList() : Boolean {
        return declaration.qualifiedName?.asString() == "kotlin.collections.List"
    }

    private fun KSType.isMap() : Boolean {
        return declaration.qualifiedName?.asString() == "kotlin.collections.Map"
    }

    @OptIn(KspExperimental::class)
    private fun generateVersionObjectSerializer(feedVersion: FeedVersion, obj: ObjectDescription) {
        fun KSPropertyDeclaration.hiddenIn(feedVersion: FeedVersion) =
            getAnnotationsByType(SinceClics::class).any { it.feedVersion > feedVersion } ||
                    getAnnotationsByType(UntilClics::class).any { it.feedVersion <= feedVersion }

        fun KSPropertyDeclaration.inlinedIn(feedVersion: FeedVersion) =
            getAnnotationsByType(InlinedBefore::class).any { it.feedVersion > feedVersion }

        fun KSPropertyDeclaration.coerceAbsent() : String {
            val type = type.resolve()
            if (!isAnnotationPresent(Required::class)) {
                return when {
                    type.isMarkedNullable -> ""
                    type.isList() -> " ?: emptyList()"
                    type.isMap() -> " ?: emptyMap()"
                    else -> error("Unexpected optional type: ${type.render(null)} for ${qualifiedName?.asString()}")
                }
            }
            return " ?: throw SerializationException(\"Field ${simpleName.asString()} is missing\")"
        }

        data class SerialProperty(
            val name: String,
            val type: KSType,
            val jsonName: Map<FeedVersion, String>,
            val alternativeJsonNames: List<String>,
            val accessName: String,
            val mandatory: Boolean,
            val annotated: KSAnnotated
        )

        fun KSPropertyDeclaration.getAlternativeJsonNames() : List<String> =
            getAnnotationsByType(AlternativeJsonNames::class).flatMap { it.names.toList() }.toList()

        fun KSPropertyDeclaration.getJsonName(version: FeedVersion) : String {
            getAnnotationsByType(SingleBefore::class).singleOrNull()?.takeIf { version < it.feedVersion }?.let { return it.oldName }
            getAnnotationsByType(JsonName::class).singleOrNull()?.let { return it.name }
            return simpleName.asString().toSnakeCase()
        }

        fun process(
            s: Sequence<KSPropertyDeclaration>,
        ): Sequence<SerialProperty> = sequence {
            for (property in s) {
                if (property.hiddenIn(feedVersion)) continue
                if (property.inlinedIn(feedVersion)) {
                    val ann = property.getAnnotationsByType(InlinedBefore::class).single()
                    val isNullable = property.type.resolve().isMarkedNullable
                    yieldAll(
                        process(
                            (property.type.resolve().declaration as KSClassDeclaration).getAllProperties(),
                        ).map {
                            SerialProperty(
                                name = it.name,
                                type = it.type.run { if (isNullable && !isList()) makeNullable() else this },
                                jsonName = it.jsonName.mapValues { (_, v) -> ann.prefix + v },
                                alternativeJsonNames = it.alternativeJsonNames.map { name -> ann.prefix + name },
                                accessName = property.simpleName.asString() + (if (isNullable) "?." else ".") + it.accessName,
                                mandatory = it.mandatory,
                                annotated = property,
                            )
                        }
                    )
                    continue
                }
                yield(
                    SerialProperty(
                        property.simpleName.asString(),
                        property.type.resolve(),
                        FeedVersion.entries.associateWith { property.getJsonName(it) },
                        property.getAlternativeJsonNames(),
                        property.simpleName.asString(),
                        property.isAnnotationPresent(Required::class),
                        property
                    )
                )
            }
        }

        val serialProperties = process(obj.declaration.getAllProperties()).toList()

        generator.generateFile(
            dependencies = Dependencies(true, obj.containingFile),
            packageName = "org.icpclive.clics.${feedVersion.packageName}.serializers",
            fileName = obj.simpleName
        ) {
            imports("kotlinx.serialization.*",
                "kotlinx.serialization.encoding.*",
                "kotlinx.serialization.descriptors.*",
                "kotlinx.datetime.*",
                "kotlin.time.*",
            )

            fun getSerializer(type: KSType, annotated: KSAnnotated) : String {
                if (type.declaration.isAnnotationPresent(SinceClics::class)) {
                    return "${type.declaration.simpleName.asString()}Serializer"
                }

                return when (type.declaration.qualifiedName!!.asString()) {
                    "org.icpclive.clics.Url" -> "org.icpclive.clics.UrlSerializer"
                    Instant::class.qualifiedName -> "org.icpclive.clics.time.InstantSerializer"
                    Duration::class.qualifiedName -> {
                        val longBefore = annotated.getAnnotationsByType(LongMinutesBefore::class).singleOrNull()
                        if (longBefore != null && feedVersion < longBefore.feedVersion) {
                            "org.icpclive.cds.util.serializers.DurationInMinutesSerializer"
                        } else {
                            "org.icpclive.clics.time.DurationSerializer"
                        }
                    }
                    Map::class.qualifiedName -> {
                        val [keyType, valueType] = type.arguments.map { it.type!!.resolve() }
                        "kotlinx.serialization.builtins.MapSerializer(" + getSerializer(keyType, annotated) + ", " + getSerializer(valueType, annotated) + ")"
                    }
                    List::class.qualifiedName -> {
                       val singleBefore = annotated.getAnnotationsByType(SingleBefore::class).singleOrNull()
                       val listType = type.arguments.single().type!!.resolve()
                        if (singleBefore != null && feedVersion < singleBefore.feedVersion) {
                            if (singleBefore.nullable) {
                                "org.icpclive.cds.util.serializers.SingleElementOrNullListSerializer(" + getSerializer(listType, annotated) + ")"
                            } else {
                                "org.icpclive.cds.util.serializers.SingleElementListSerializer(" + getSerializer(listType, annotated) + ")"
                            }
                        } else {
                            "kotlinx.serialization.builtins.ListSerializer(" + getSerializer(listType, annotated) + ")"
                        }
                    }
                    else -> "serializer<${type.render(null)}>()"
                }
            }

            +"@OptIn(ExperimentalSerializationApi::class)"
            withCodeBlock(
                "internal object ${obj.simpleName}Serializer : KSerializer<org.icpclive.clics.objects.${obj.simpleName}>"
            ) {
                for (i in serialProperties) {
                    +"private val ${i.name}SerializerCache = ${getSerializer(i.type.makeNotNullable(), i.annotated)}"
                }
                withCodeBlock("override val descriptor: SerialDescriptor = buildClassSerialDescriptor(\"${feedVersion}.${obj.simpleName}\")") {
                    for (i in serialProperties) {
                        val elementAnnotations = if (i.alternativeJsonNames.isEmpty()) {
                            "emptyList()"
                        } else {
                            i.alternativeJsonNames.joinToString(", ", "listOf(kotlinx.serialization.json.JsonNames(", "))") { "\"$it\"" }
                        }
                        +"element(\"${i.jsonName[feedVersion]}\", ${i.name}SerializerCache.descriptor${if (!i.mandatory) ".nullable" else ""}, $elementAnnotations, isOptional = ${!i.mandatory})"
                    }
                }
                withCodeBlock("override fun serialize(encoder: Encoder, value: org.icpclive.clics.objects.${obj.simpleName})") {
                    withCodeBlock("encoder.encodeStructure(descriptor)") {
                        for ([index, i] in serialProperties.withIndex()) {
                            val encode = "encode${if (i.type.isMarkedNullable) "Nullable" else ""}SerializableElement(descriptor, $index, ${i.name}SerializerCache, value.${i.accessName + if (i.type.isList() && i.accessName.contains("?")) " ?: emptyList()" else ""})"
                            // Extension maps aren't a part of the spec, so don't clutter the feed with empty ones.
                            if (i.type.isMap() && !i.mandatory) {
                                withCodeBlock("if (value.${i.accessName}.isNotEmpty())") {
                                    +encode
                                }
                            } else {
                                +encode
                            }
                        }
                    }
                }
                withCodeBlock("override fun deserialize(decoder: Decoder): org.icpclive.clics.objects.${obj.simpleName}") {
                    withCodeBlock("return decoder.decodeStructure(descriptor)") {
                        for (i in serialProperties) {
                            +"var ${i.name}: ${i.type.makeNullable().render(null)} = null"
                        }
                        withCodeBlock("while (true)") {
                            withCodeBlock("when (val index = decodeElementIndex(descriptor))") {
                                for ([index, i] in serialProperties.withIndex()) {
                                    +"$index -> ${i.name} = decode${if (!i.mandatory) "Nullable" else ""}SerializableElement(descriptor, $index, ${i.name}SerializerCache, ${i.name})"
                                }
                                +"CompositeDecoder.DECODE_DONE -> break"
                                +$$"else -> error(\"Unexpected index: $index\")"
                            }
                        }
                        withParameters(
                            "org.icpclive.clics.objects.${obj.simpleName}",
                            obj.declaration.getAllProperties().toList(),
                            render = { i ->
                                fun defaultProperty(i: KSPropertyDeclaration) {
                                    val type = i.type.resolve()
                                    +"${i.simpleName.asString()} = ${defaultTypeValue(type, i.qualifiedName!!.asString())}"
                                }
                                if (i.hiddenIn(feedVersion)) {
                                    defaultProperty(i)
                                } else if (i.inlinedIn(feedVersion)) {
                                    val renderedType = i.type.resolve().makeNotNullable().render(null)
                                    withParameters("${i.simpleName.asString()} = $renderedType",
                                        (i.type.resolve().declaration as KSClassDeclaration).getAllProperties().toList(),
                                        render= {j ->
                                            if (j.hiddenIn(feedVersion)) {
                                                defaultProperty(j)
                                            } else {
                                                +"${j.simpleName.asString()} = ${j.simpleName.asString()}${j.coerceAbsent()}"
                                            }
                                        })
                                } else {
                                    +"${i.simpleName.asString()} = ${i.simpleName.asString()}${i.coerceAbsent()}"
                                }
                            }
                        )
                    }
                }
            }
        }
    }



    private fun defaultTypeValue(type: KSType, name: String) : String {
        if (type.isMarkedNullable) return "null"
        return when (type.declaration.qualifiedName!!.asString()) {
            "kotlin.collections.List" -> "emptyList()"
            "kotlin.collections.Map" -> "emptyMap()"
            else -> {
                logger.error("Unknown default ${type.declaration.qualifiedName!!.asString()} for $name")
                "TODO()"
            }
        }
    }


    override fun finish() {
        if (files.isEmpty()) return
        for (feedVersion in FeedVersion.entries) {
            generator.generateFile(
                Dependencies(true, sources = files.toTypedArray()),
                "org.icpclive.clics.${feedVersion.packageName}",
                fileName = "serializersModule"
            ) {
                imports(
                    "kotlinx.serialization.*", "kotlinx.serialization.encoding.*", "kotlinx.serialization.modules.*",
                    "org.icpclive.cds.util.serializers.*", "org.icpclive.clics.*",
                    "org.icpclive.cds.util.*", "kotlinx.serialization.json.*",
                    "org.icpclive.clics.events.*"
                )
                val goodObjects = allObjects.filter { it.sinceVersion <= feedVersion }
                val objects = goodObjects.map {
                    "org.icpclive.clics.${feedVersion.packageName}.serializers.${it.simpleName}Serializer" to "org.icpclive.clics.objects.${it.simpleName}"
                }
                val events = buildList {
                    for (i in goodObjects) {
                        val serializer = "Serializer" + if (feedVersion == FeedVersion.`2020_03`) "New" else ""
                        if (i.eventType != EventType.NO) {
                            val params = if (i.eventType == EventType.ID) "a, b, c" else "b, c"
                            +"internal val ${i.eventName}$serializer = ${i.eventType.toString().lowercase().replaceFirstChar { it.uppercase() }}EventSerializer(org.icpclive.clics.${feedVersion.packageName}.serializers.${i.simpleName}Serializer, \"${i.names.first()}\", {$params -> ${i.eventName}(${params.replace("b", "b?.let(::EventToken)")}) })"
                            if (feedVersion == FeedVersion.`2020_03`) {
                                +"internal val ${i.eventName}Serializer = LegacyEventSerializer(${i.eventName}$serializer)"
                            }
                            add("${i.eventName}Serializer" to i.eventName)
                        }
                        if (i.eventType == EventType.ID && feedVersion != FeedVersion.`2020_03`) {
                            +"internal val ${i.batchEventName}Serializer = BatchEventSerializer(org.icpclive.clics.${feedVersion.packageName}.serializers.${i.simpleName}Serializer, \"${i.names.first()}\", { a, b -> ${i.batchEventName}(a?.let(::EventToken), b) })"
                            add("${i.batchEventName}Serializer" to i.batchEventName)
                        }
                    }
                }

                withCodeBlock("private object EventSerializer : JsonContentPolymorphicSerializer<org.icpclive.clics.events.Event>(org.icpclive.clics.events.Event::class)") {
                    withCodeBlock("override fun selectDeserializer(element: JsonElement): DeserializationStrategy<org.icpclive.clics.events.Event>") {
                        +"if (element !is JsonObject) throw SerializationException(\"Event expected to be object\")"
                        +"val typeElement = element[\"type\"] ?: throw SerializationException(\"Event expected to have type\")"
                        +"if (typeElement !is JsonPrimitive || !typeElement.isString) throw SerializationException(\"type expected to be string\")"
                        +"val id = element[\"id\"] ?: JsonNull"
                        withCodeBlock("if (id is JsonNull)") {
                            withCodeBlock("return when (typeElement.content)") {
                                for (obj in goodObjects) {
                                    if (obj.eventType == EventType.NO) continue
                                    if (obj.eventType == EventType.ID && feedVersion == FeedVersion.`2020_03`) continue
                                    for (name in obj.names) {
                                        +"\"$name\" -> ${if (obj.eventType == EventType.ID) obj.batchEventName else obj.eventName}Serializer"
                                    }
                                }
                                +"else -> throw SerializationException(\"Unknown event type \${typeElement.content}\")"
                            }
                        }
                        withCodeBlock("return when (typeElement.content)") {
                            for (obj in goodObjects) {
                                if (obj.eventType == EventType.NO) continue
                                for (name in obj.names) {
                                    +"\"$name\" -> ${obj.eventName}Serializer"
                                }
                            }
                            +"else -> throw SerializationException(\"Unknown event type \${typeElement.content}\")"
                        }
                    }
                }
                +"@Suppress(\"UNCHECKED_CAST\", \"REDUNDANT_ELSE_IN_WHEN\")"
                withCodeBlock("internal fun serializersModule(): SerializersModule = SerializersModule") {
                    for ([serializer, superClass] in objects) {
                        +"contextual(${superClass}::class, $serializer)"
                    }
                    for ([serializer, superClass] in events) {
                        +"contextual(${superClass}::class, $serializer)"
                    }
                    withCodeBlock("polymorphicDefaultSerializer(org.icpclive.clics.events.Event::class)") {
                        withCodeBlock("when (it)") {
                            for ([serializer, superClass] in events) {
                                +"is $superClass -> $serializer as KSerializer<Event>"
                            }
                            +"else -> null"
                        }
                    }

                    withCodeBlock("polymorphicDefaultDeserializer(org.icpclive.clics.events.Event::class)") {
                        +"EventSerializer"
                    }
                }
            }
        }
    }

}


class FeedVersionsProcessorProvider : SymbolProcessorProvider {
    override fun create(environment: SymbolProcessorEnvironment) : SymbolProcessor {
        return FeedVersionsProcessor(environment.codeGenerator, environment.logger)
    }
}
