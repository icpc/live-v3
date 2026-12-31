@file:Suppress("unused")

package org.icpclive.converter

import com.github.ajalt.clikt.core.*
import com.github.ajalt.clikt.output.MordantHelpFormatter
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.multiple
import com.github.ajalt.mordant.terminal.danger
import com.github.ajalt.mordant.terminal.info
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.html.*
import io.ktor.server.http.content.*
import io.ktor.server.plugins.conditionalheaders.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import org.icpclive.cds.InfoUpdate
import org.icpclive.cds.adapters.addComputedData
import org.icpclive.cds.api.*
import org.icpclive.cds.scoreboard.ContestStateWithScoreboard
import org.icpclive.cds.scoreboard.calculateScoreboard
import org.icpclive.cds.util.*
import org.icpclive.converter.commands.*
import org.icpclive.converter.export.Exporter
import org.icpclive.converter.export.Router
import org.icpclive.converter.export.clics.ClicsExporter
import org.icpclive.converter.export.icpc.IcpcCsvExporter
import org.icpclive.converter.export.pcms.PCMSHtmlExporter
import org.icpclive.converter.export.pcms.PCMSXmlExporter
import org.icpclive.converter.export.reactions.ReactionsExporter
import org.icpclive.server.*
import kotlin.system.exitProcess


object MainCommand : CliktCommand(name = "java -jar cds-converter.jar") {
    init {
        context {
            helpFormatter = { MordantHelpFormatter(it, showRequiredTag = true, showDefaultValues = true)}
        }
    }
    override val invokeWithoutSubcommand = true
    override val treatUnknownOptionsAsArgs = true
    val unused by argument().multiple()
    override fun run() {
        if (currentContext.invokedSubcommand == null) {
            if (unused.isNotEmpty()) {
                currentContext.terminal.danger("Unknown command ${unused.firstOrNull()}")
                currentContext.terminal.info("")
            }
            throw PrintHelpMessage(currentContext, true)
        }
    }
}

private fun AccountInfo.isAdminAccount() = type == "admin"

class ConverterAdminPrincipal(
    val accountInfo: AccountInfo,
    override val loggedIn: Boolean,
) : AdminPrincipal {
    override val name: String = accountInfo.username
    override val confirmed: Boolean = accountInfo.isAdminAccount()
}

fun main(args: Array<String>): Unit = MainCommand.subcommands(
    PCMSDumpCommand,
    PCMSScoreboardDumpCommand,
    ClicsArchiveCommand,
    ServerCommand,
    IcpcCSVDumpCommand
).main(args)


private val logger by getLogger()


@Suppress("unused") // application.yaml references the main function. This annotation prevents the IDE from marking it as unused.
fun Application.module() {
    setupDefaultKtorPlugins()

    val handler = CoroutineExceptionHandler { coroutineContext, throwable ->
        environment.log.error("Uncaught exception in coroutine context $coroutineContext", throwable)
        exitProcess(1)
    }

    ServerCommand.publisher?.let { startPublisher(it) }

    val routers = mutableListOf<Router>()

    val scope = this + handler + Dispatchers.Default
    val adminContestInfoFlow = DeferredFlow<ContestInfo>()
    val nonAdminContestInfoFlow = DeferredFlow<ContestInfo>()
    val accounts = DeferredFlow<Map<String, AccountInfo>>()

    class ContestInfoTracker : Exporter {
        private fun Flow<ContestStateWithScoreboard>.toContestInfos() = filter { it.state.lastEvent is InfoUpdate }
                .map { it.state.infoAfterEvent }
                .stateIn(scope, SharingStarted.Eagerly, null)
                .filterNotNull()
        override fun CoroutineScope.runOn(contestUpdates: Flow<ContestStateWithScoreboard>, adminContestUpdates: Flow<ContestStateWithScoreboard>): Router {
            adminContestInfoFlow.complete(adminContestUpdates.toContestInfos())
            nonAdminContestInfoFlow.complete(contestUpdates.toContestInfos())
            accounts.complete(adminContestInfoFlow
                .map { it.accounts.values.associateBy { it.username } }
                .stateIn(scope, SharingStarted.Eagerly, emptyMap()))
            return Router {  }
        }
    }

    fun Exporter.run(
        nonAdminScope: SharedFlowSubscriptionScope<ContestStateWithScoreboard>,
        adminScope: SharedFlowSubscriptionScope<ContestStateWithScoreboard>,
    )  {
        fun Flow<ContestStateWithScoreboard>.wrap(name: String): Flow<ContestStateWithScoreboard> {
            return flow {
                var previousStatus: ContestStatus? = null
                collect {
                    val nextStatus = it.state.infoAfterEvent?.status
                    if (previousStatus != nextStatus) {
                        logger.info { "Exporter ${this@run::class.simpleName} reached contest status $nextStatus on $name cds data" }
                    }
                    previousStatus = nextStatus
                    emit(it)
                }
            }
        }
        nonAdminScope.withSubscription(subscriptionCount) { nonAdminFlow ->
            adminScope.withSubscription(subscriptionCount) { adminFlow ->
                routers += (scope + CoroutineName(this@run::class.simpleName!!)).runOn(
                    contestUpdates = nonAdminFlow.wrap("user"),
                    adminContestUpdates = adminFlow.wrap("admin"),
                )
            }
        }
    }

    ServerCommand.cdsOptions.toFlow().shareWith(scope) {
        withSubscription(2) { rootFlow ->
            val nonAdminFlow = rootFlow
                .addComputedData {
                    submissionResultsAfterFreeze = false
                    submissionsAfterEnd = false
                    autoFinalize = ServerCommand.cdsOptions.autoFinalize
                }
                .dropAdminOnlyData()
                .calculateScoreboard(OptimismLevel.NORMAL)
            val adminFlow = rootFlow.addComputedData {
                submissionResultsAfterFreeze = !ServerCommand.cdsOptions.freeze
                submissionsAfterEnd = ServerCommand.cdsOptions.upsolving
                autoFinalize = ServerCommand.cdsOptions.autoFinalize
            }.calculateScoreboard(OptimismLevel.NORMAL)

            nonAdminFlow.buffer(Channel.UNLIMITED).shareWith(scope) nonAdmin@{
                adminFlow.buffer(Channel.UNLIMITED).shareWith(scope) admin@{
                    fun Exporter.start() = run(this@nonAdmin, this@admin)
                    ContestInfoTracker().start()
                    PCMSXmlExporter().start()
                    PCMSHtmlExporter().start()
                    IcpcCsvExporter().start()
                    ClicsExporter(ServerCommand.mediaDirectory).start()
                    ReactionsExporter().start()
                }
            }
        }
    }

    routing {
        install(ContentNegotiation) { json(serverResponseJsonSettings()) }
        install(Authentication) {
            basic("auth") {
                realm = "Access to cds-converter"
                validate {
                    val account = accounts.first()[it.name] ?: return@validate null
                    if (it.password == account.password?.value) {
                        ConverterAdminPrincipal(account, loggedIn = true)
                    } else {
                        null
                    }
                }
            }
            val unknownUser = AccountInfo("unknown-user".toAccountId(), "unknown", type = "other")
            val unknownAdmin = AccountInfo("unknown-admin".toAccountId(), "unknown", type = "admin")
            val guestConfig = object: AuthenticationProvider.Config("guest") {}
            register(object : AuthenticationProvider(guestConfig) {
                override suspend fun onAuthenticate(context: AuthenticationContext) {
                    if (accounts.first().none { it.value.isAdminAccount() }) {
                        context.principal(guestConfig.name, ConverterAdminPrincipal(unknownAdmin, loggedIn = false))
                    } else {
                        context.principal(guestConfig.name, ConverterAdminPrincipal(unknownUser, loggedIn = false))
                    }
                }
            })
        }
        route("/api/admin") {
            authenticate("auth", "guest", strategy = AuthenticationStrategy.FirstSuccessful) {
                configureDefaultConfigRouting(
                    ServerCommand.cdsOptions.settingsPath,
                    ServerCommand.cdsOptions.advancedJsonPath,
                    ServerCommand.visualConfigFile,
                    ServerCommand.cdsOptions.customFieldsCsvPath,
                    ServerCommand.cdsOptions.orgCustomFieldsCsvPath,
                    ServerCommand.cdsOptions.problemCustomFieldsCsvPath,
                    {
                        val principal = principal<ConverterAdminPrincipal>()
                        if (principal?.confirmed == true) {
                            adminContestInfoFlow
                        } else {
                            nonAdminContestInfoFlow
                        }
                    },
                    sanitizeSettings = ServerCommand.cdsOptions::validateAndSanitizeSettingsCredentials,
                    onSettingsReload = ServerCommand.serverOptions::requestReload,
                    authEnabled = { accounts.first().values.any { it.isAdminAccount() } },
                )
            }
        }


        authenticate("auth", "guest", strategy = AuthenticationStrategy.FirstSuccessful) {
            for (router in routers) {
                with(router) {
                    setUpRoutes()
                }
            }
        }

        configureMainPageRouting(
            listOf(
                UsefulLink(name = "GitHub", url = "https://github.com/icpc/live-v3"),
                UsefulLink(name = "CLICS API", url = "/clics/api"),
                UsefulLink(name = "PCMS HTML", url = "/pcms/standings.html"),
                UsefulLink(name = "PCMS XML", url = "/pcms/standings.xml"),
                UsefulLink(name = "Reactions API", url = "/reactions"),
                UsefulLink(name = "Advanced json from current data", url = "/api/admin/advancedJsonPreview?fields=all"),
            )
        )

        configureLoginRouting("auth")

        staticFiles("/media", ServerCommand.mediaDirectory.toFile())

        route("/") {
            install(ConditionalHeaders)
            staticResources("/schemas", "schemas")
            get { call.respondRedirect("/admin") }
            singlePageApplication {
                useResources = true
                applicationRoute = "/admin"
                react("admin-converter")
            }
        }
    }

    log.info("Configuration is done")
}
