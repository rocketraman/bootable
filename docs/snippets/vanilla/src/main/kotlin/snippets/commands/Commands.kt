package snippets.commands

import com.github.rocketraman.bootable.boot.Bootable
import com.github.rocketraman.bootable.boot.BootableCommand
import com.github.rocketraman.bootable.boot.bootCommand
import com.github.rocketraman.bootable.config.config
import com.github.rocketraman.bootable.config.hopliteConfigBinder
import com.github.rocketraman.bootable.db.exposed.ExposedDatabaseService
import com.github.rocketraman.bootable.db.flyway.FlywayMigrationService
import com.github.rocketraman.bootable.db.jdbc.HikariConnectionPoolFactory
import com.github.rocketraman.bootable.db.jdbc.JdbcDataSourceService
import com.github.rocketraman.bootable.db.jdbc.SqliteConfig
import snippets.database.NoteRepository

// tag::backfill[]
fun main() = bootCommand { backfill() }

fun backfill(): BootableCommand {
  val config = hopliteConfigBinder()
  val database = JdbcDataSourceService(
    config.config<SqliteConfig>("db.jdbc"),
    HikariConnectionPoolFactory(config.config("db.pool")),
  )
  val migrations = FlywayMigrationService(database.dataSource, config.config("db.flyway"))
  val exposed = ExposedDatabaseService(database.dataSource, config.config("db.exposed"))
  val backfill = Backfill(NoteRepository(exposed.database))

  // only these services start
  return Bootable(setOf(database, migrations, exposed)).command { backfill.run() }
}
// end::backfill[]

// tag::migrate[]
fun migrate(): BootableCommand {
  val config = hopliteConfigBinder()
  val database = JdbcDataSourceService(
    config.config<SqliteConfig>("db.jdbc"),
    HikariConnectionPoolFactory(config.config("db.pool")),
  )
  val migrations = FlywayMigrationService(database.dataSource, config.config("db.flyway"))

  // the migrations run as their service starts, so the command itself has nothing left to do
  return Bootable(setOf(database, migrations)).command { 0 }
}
// end::migrate[]
