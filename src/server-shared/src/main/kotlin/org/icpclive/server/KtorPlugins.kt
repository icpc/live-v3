package org.icpclive.server

import io.ktor.http.ContentType
import io.ktor.server.application.*
import io.ktor.server.plugins.autohead.*
import io.ktor.server.plugins.calllogging.*
import io.ktor.server.plugins.compression.*
import io.ktor.server.plugins.cors.routing.*
import io.ktor.server.plugins.defaultheaders.*
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import io.ktor.server.util.*
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import kotlin.time.Duration.Companion.seconds

public fun Application.setupDefaultKtorPlugins() {
    install(DefaultHeaders)
    install(CallLogging) {
        level = org.slf4j.event.Level.INFO
        filter { call -> call.request.path().startsWith("/") }
    }
    install(StatusPages) {
        exception<Throwable> { call, ex ->
            call.application.environment.log.error("Query ${call.url()} failed with exception", ex)
            throw ex
        }
    }
    install(Compression) {
        minimumSize(1024)
        // don't coompress streams - chuncks are typically small and need to be flushed.
        excludeContentType(
            ContentType("application", "x-ndjson"),
            ContentType.Text.EventStream,
        )
        // don't compress already compressed formats.
        excludeContentType(
            ContentType.Application.Zip,
            ContentType.Application.GZip,
            ContentType.Video.Any,
            ContentType.Audio.Any,
            ContentType.Image.JPEG,
            ContentType.Image.PNG,
            ContentType.Image.GIF,
            ContentType.Image.WEBP,
            ContentType.Image.AVIF,
            ContentType.Font.Woff,
            ContentType.Font.Woff2,
            ContentType.MultiPart.Any,
        )
    }
    install(WebSockets) {
        pingPeriod = 15.seconds
        timeout = 15.seconds
        maxFrameSize = Long.MAX_VALUE
        masking = false
    }
    install(AutoHeadResponse)
    install(IgnoreTrailingSlash)
    install(CORS) {
        allowHeader(io.ktor.http.HttpHeaders.Authorization)
        allowHeader(io.ktor.http.HttpHeaders.ContentType)
        allowHeader("*")
        allowMethod(io.ktor.http.HttpMethod.Delete)
        allowSameOrigin = true
        anyHost()
    }
}