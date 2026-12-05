package snippets.commands

import com.github.rocketraman.bootable.boot.AppServices
import com.github.rocketraman.bootable.boot.Bootable
import com.github.rocketraman.bootable.boot.BootableCommand
import com.github.rocketraman.bootable.boot.BootableModule
import com.github.rocketraman.bootable.boot.boot
import com.github.rocketraman.bootable.boot.bootCommand
import com.github.rocketraman.bootable.boot.bootableModule
import com.github.rocketraman.bootable.config.ConfigModule
import com.github.rocketraman.bootable.config.common.HostPort
import com.github.rocketraman.bootable.config.hopliteConfigModule
import com.github.rocketraman.bootable.db.exposed.ExposedDatabaseModule
import com.github.rocketraman.bootable.db.exposed.exposedDatabaseModule
import com.github.rocketraman.bootable.db.flyway.FlywayMigrationModule
import com.github.rocketraman.bootable.db.flyway.flywayMigrationModule
import com.github.rocketraman.bootable.db.jdbc.HikariPoolModule
import com.github.rocketraman.bootable.db.jdbc.JdbcDataSourceModule
import com.github.rocketraman.bootable.db.jdbc.SqliteConfigSource
import com.github.rocketraman.bootable.db.jdbc.hikariPoolModule
import com.github.rocketraman.bootable.db.jdbc.jdbcDataSourceModule
import com.github.rocketraman.bootable.server.http.ktor.CioKtorService
import io.ktor.server.application.*
import org.kodein.di.inara.Binding
import org.kodein.di.inara.DIModule
import snippets.database.NoteRepository
import snippets.database.NoteTable

class NoteServer(private val notes: NoteRepository) : CioKtorService("notes", HostPort(port = 8000)) {
  override fun Application.module() = Unit
}

// tag::subset[]
@DIModule(composed = true)
interface ServerModule :
  ConfigModule, BootableModule, JdbcDataSourceModule, HikariPoolModule, FlywayMigrationModule, ExposedDatabaseModule {
  val noteRepository: NoteRepository
  @AppServices val noteConsumer: NoteConsumer
  @AppServices val noteServer: NoteServer
}

// composed of the same parts, without the server's own services
@DIModule(composed = true)
interface BackfillModule :
  ConfigModule, BootableModule, JdbcDataSourceModule, HikariPoolModule, FlywayMigrationModule, ExposedDatabaseModule {
  val backfill: Backfill
}

fun serverModule() = ServerModule(
  configModule = hopliteConfigModule(),
  bootableModule = bootableModule(),
  jdbcDataSourceModule = jdbcDataSourceModule(SqliteConfigSource),
  hikariPoolModule = hikariPoolModule(),
  flywayMigrationModule = flywayMigrationModule(),
  exposedDatabaseModule = exposedDatabaseModule(setOf(NoteTable)),
  noteRepository = Binding.single { NoteRepository(database) },
  noteConsumer = Binding.single { NoteConsumer(noteRepository) },
  noteServer = Binding.single { NoteServer(noteRepository) },
)

fun backfillModule() = BackfillModule(
  configModule = hopliteConfigModule(),
  bootableModule = bootableModule(),
  jdbcDataSourceModule = jdbcDataSourceModule(SqliteConfigSource),
  hikariPoolModule = hikariPoolModule(),
  flywayMigrationModule = flywayMigrationModule(),
  exposedDatabaseModule = exposedDatabaseModule(setOf(NoteTable)),
  backfill = Binding.single { Backfill(NoteRepository(database)) },
)

fun server() = boot { serverModule().bootable }

fun main() = bootCommand { backfill() }

fun backfill(): BootableCommand {
  val module = backfillModule()
  return module.bootable.command { module.backfill.run() }
}
// end::subset[]

// tag::pick[]
fun migrate(): BootableCommand {
  val module = serverModule()
  // builds, and starts, only these two, and what they use
  return Bootable(setOf(module.jdbcDataSourceService, module.flywayMigrationService)).command { 0 }
}
// end::pick[]
