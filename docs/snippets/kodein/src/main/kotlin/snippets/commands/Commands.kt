package snippets.commands

import com.github.rocketraman.bootable.boot.Bootable
import com.github.rocketraman.bootable.boot.BootableCommand
import com.github.rocketraman.bootable.boot.bindAppService
import com.github.rocketraman.bootable.boot.boot
import com.github.rocketraman.bootable.boot.bootCommand
import com.github.rocketraman.bootable.boot.bootableModule
import com.github.rocketraman.bootable.config.common.HostPort
import com.github.rocketraman.bootable.config.hopliteConfigModule
import com.github.rocketraman.bootable.db.exposed.exposedDatabaseModule
import com.github.rocketraman.bootable.db.flyway.FlywayMigrationService
import com.github.rocketraman.bootable.db.flyway.flywayMigrationModule
import com.github.rocketraman.bootable.db.jdbc.JdbcDataSourceService
import com.github.rocketraman.bootable.db.jdbc.hikariPoolModule
import com.github.rocketraman.bootable.db.jdbc.jdbcDataSourceModule
import com.github.rocketraman.bootable.db.jdbc.sqliteConfigModule
import com.github.rocketraman.bootable.server.http.ktor.CioKtorService
import io.ktor.server.application.*
import org.kodein.di.DI
import org.kodein.di.bindSingleton
import org.kodein.di.direct
import org.kodein.di.instance
import org.kodein.di.new
import org.kodein.di.singleton
import snippets.database.NoteRepository

class NoteServer(private val notes: NoteRepository) : CioKtorService("notes", HostPort(port = 8000)) {
  override fun Application.module() = Unit
}

// tag::subset[]
// what the server and its commands share
val databaseModule by DI.Module {
  import(bootableModule)
  import(hopliteConfigModule)
  import(jdbcDataSourceModule)
  import(sqliteConfigModule)
  import(hikariPoolModule)
  import(flywayMigrationModule)
  import(exposedDatabaseModule)
  bindSingleton { new(::NoteRepository) }
}

fun serverDI() = DI {
  import(databaseModule)
  bindAppService { singleton { new(::NoteConsumer) } }
  bindAppService { singleton { new(::NoteServer) } }
}

fun backfillDI() = DI {
  import(databaseModule)
  bindSingleton { new(::Backfill) }
}

fun server() = boot { serverDI().direct.instance<Bootable>() }

fun main() = bootCommand { backfill() }

fun backfill(): BootableCommand {
  val di = backfillDI().direct
  return di.instance<Bootable>().command { di.instance<Backfill>().run() }
}
// end::subset[]

// tag::pick[]
fun migrate(): BootableCommand {
  val di = serverDI().direct
  // builds, and starts, only these two, and what they use
  return Bootable(setOf(di.instance<JdbcDataSourceService>(), di.instance<FlywayMigrationService>())).command { 0 }
}
// end::pick[]
