package org.icpclive.cds.tunning

import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.buildSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive

/**
 * A non-string field of a template rule.
 *
 * In json, a string is always a [Template], e.g. `"maxScore": "{maxScore}"`,
 * and anything else is a [Value], e.g. `"maxScore": 100`.
 */
@Serializable(with = TemplateOrValueSerializer::class)
public sealed class TemplateOrValue<out T> {
    /** A string, which is parsed to the value after substitution. */
    public data class Template(public val template: String) : TemplateOrValue<Nothing>()

    /** A value, which is used as is, without any substitutions. */
    public data class Value<out T>(public val value: T) : TemplateOrValue<T>()
}

public class TemplateOrValueSerializer<T>(private val valueSerializer: KSerializer<T>) : KSerializer<TemplateOrValue<T>> {
    @OptIn(InternalSerializationApi::class)
    override val descriptor: SerialDescriptor = buildSerialDescriptor("TemplateOrValue", SerialKind.CONTEXTUAL, valueSerializer.descriptor) {
        element("template", String.serializer().descriptor)
        element("value", valueSerializer.descriptor)
    }

    override fun serialize(encoder: Encoder, value: TemplateOrValue<T>) {
        when (value) {
            is TemplateOrValue.Template -> encoder.encodeString(value.template)
            is TemplateOrValue.Value -> encoder.encodeSerializableValue(valueSerializer, value.value)
        }
    }

    override fun deserialize(decoder: Decoder): TemplateOrValue<T> {
        if (decoder !is JsonDecoder) throw SerializationException("TemplateOrValue can be loaded only from json")
        val element = decoder.decodeJsonElement()
        return if (element is JsonPrimitive && element.isString) {
            TemplateOrValue.Template(element.content)
        } else {
            TemplateOrValue.Value(decoder.json.decodeFromJsonElement(valueSerializer, element))
        }
    }
}

internal inline fun <T : Any> TemplateSubstitutor.substitute(data: TemplateOrValue<T>?, parse: (String) -> T?): T? = when (data) {
    null -> null
    is TemplateOrValue.Template -> parse(substituteRaw(data.template))
    is TemplateOrValue.Value -> data.value
}
