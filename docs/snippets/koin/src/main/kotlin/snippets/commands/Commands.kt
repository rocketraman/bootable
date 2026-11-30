package snippets.commands

import com.github.rocketraman.bootable.boot.AppService
import com.github.rocketraman.bootable.boot.Bootable
import com.github.rocketraman.bootable.boot.BootableCommand
import com.github.rocketraman.bootable.boot.boot
import com.github.rocketraman.bootable.boot.bootCommand
import com.github.rocketraman.bootable.boot.koin.bootableModule
import com.github.rocketraman.bootable.config.common.HostPort
import com.github.rocketraman.bootable.config.koin.hopliteConfigModule
import com.github.rocketraman.bootable.db.exposed.koin.exposedDatabaseModule
import com.github.rocketraman.bootable.db.flyway.FlywayMigrationService
import com.github.rocketraman.bootable.db.flyway.koin.flywayMigrationModule
import com.github.rocketraman.bootable.db.jdbc.JdbcDataSourceService
import com.github.rocketraman.bootable.db.jdbc.koin.hikariPoolModule
import com.github.rocketraman.bootable.db.jdbc.koin.jdbcDataSourceModule
import com.github.rocketraman.bootable.db.jdbc.koin.sqliteConfigModule
import com.github.rocketraman.bootable.server.http.ktor.CioKtorService
import io.ktor.server.application.*
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import snippets.database.NoteRepository

class NoteServer(private val notes: NoteRepository) : CioKtorService("notes", HostPort(port = 8000)) {
  override fun Application.module() = Unit
}

// tag::subset[]
// what the server and its commands share
fun databaseModules() = listOf(
  bootableModule(),
  hopliteConfigModule(),
  jdbcDataSourceModule(),
  sqliteConfigModule(),
  hikariPoolModule(),
  flywayMigrationModule(),
  exposedDatabaseModule(),
  module { single { NoteRepository(get()) } },
)

fun serverKoin() = koinApplication {
  modules(databaseModules())
  modules(module {
    single<AppService>(named<NoteConsumer>()) { NoteConsumer(get()) }
    single<AppService>(named<NoteServer>()) { NoteServer(get()) }
  })
}.koin

fun backfillKoin() = koinApplication {
  modules(databaseModules())
  modules(module { single { Backfill(get()) } })
}.koin

fun server() = boot { serverKoin().get<Bootable>() }

fun main() = bootCommand { backfill() }

fun backfill(): BootableCommand {
  val koin = backfillKoin()
  return koin.get<Bootable>().command { koin.get<Backfill>().run() }
}
// end::subset[]

// tag::pick[]
fun migrate(): BootableCommand {
  val koin = serverKoin()
  // builds, and starts, only these two, and what they use
  return Bootable(setOf(koin.get<JdbcDataSourceService>(), koin.get<FlywayMigrationService>())).command { 0 }
}
// end::pick[]
