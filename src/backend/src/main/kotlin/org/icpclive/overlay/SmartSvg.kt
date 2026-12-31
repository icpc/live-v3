package org.icpclive.overlay

import io.ktor.http.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.util.*
import kotlinx.coroutines.flow.first
import org.icpclive.data.DataBus
import org.icpclive.util.loadSVG
import org.icpclive.util.resolveInside
import java.io.File
import java.nio.file.Path

context(dataBus: DataBus)
fun Route.configureSvgAchievementRouting(mediaDirectory: Path) {
    get("{path...}") {
        val relativePath = call.parameters.getAll("path")?.joinToString(File.separator) ?: ""
        val path = mediaDirectory.resolveInside(relativePath) ?: return@get call.respond(HttpStatusCode.NotFound)

        val substitute = call.request.queryParameters.toMap().mapValues { it.value.first() }.toMutableMap()
        val contestInfo = dataBus.contestInfoFlow.first()
        call.respondBytes(ContentType.Image.SVG) {
            loadSVG(path, substitute, contestInfo).toByteArray()
        }
    }
}
