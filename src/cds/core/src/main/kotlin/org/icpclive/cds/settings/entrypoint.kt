package org.icpclive.cds.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import org.icpclive.cds.util.jsonForConfigs
import java.nio.file.Path

public fun interface CredentialProvider {
    public operator fun invoke(s: String): Credential
}

private fun jsonFormat(
    credentialProvider: CredentialProvider,
    path: Path,
): Json = Json(jsonForConfigs) {
    serializersModule = CDSSettings.serializersModule(credentialProvider, path)
}

public fun CDSSettings.Companion.fromFile(path: Path, credentialProvider: CredentialProvider): CDSSettings {
    val file = path.toFile()
    return if (!file.exists()) {
        throw IllegalArgumentException("File ${file.absolutePath} does not exist")
    } else {
        file.inputStream().use { jsonFormat(credentialProvider, path).decodeFromStream(it) }
    }
}


public fun CDSSettings.Companion.fromContent(content: String, relativePathRoot: Path, credentialProvider: CredentialProvider): CDSSettings {
    // use stream parsing to workaorund https://github.com/Kotlin/kotlinx.serialization/issues/3326
    return jsonFormat(credentialProvider, relativePathRoot).decodeFromStream(content.byteInputStream())
}