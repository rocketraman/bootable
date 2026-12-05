package snippets.commands

import com.github.rocketraman.bootable.boot.AppService
import com.github.rocketraman.bootable.boot.BootableCommand
import com.github.rocketraman.bootable.test.captureLogs
import de.infix.testBalloon.framework.core.testSuite
import kotlinx.coroutines.runBlocking
import org.kodein.di.direct
import org.kodein.di.instance

/** The commands run, for real, and start only their own services, of the server's. */
val CommandsTest by testSuite {
  test("migrate starts the pool and the migrations") {
    assert(migrate().startedServices() == listOf("JdbcDataSourceService", "FlywayMigrationService"))
  }

  test("backfill starts the database's services, and none of the server's") {
    assert(backfill().startedServices() == BACKFILL_SERVICES)
  }

  test("the server has those services, and its own") {
    val services = serverDI().direct.instance<Set<AppService>>().map { it.javaClass.simpleName }.toSet()
    assert(services == BACKFILL_SERVICES.toSet() + setOf("NoteConsumer", "NoteServer"))
  }
}

private val BACKFILL_SERVICES =
  listOf("JdbcDataSourceService", "ExposedDatabaseService", "FlywayMigrationService", "SchemaVerificationService")

/** Runs the command, and returns the services it started, in order, as Bootable logs them. */
private fun BootableCommand.startedServices(): List<String> {
  var exitCode = -1
  val logs = captureLogs("com.github.rocketraman.bootable.boot") { exitCode = runBlocking { run() } }
  assert(exitCode == 0)
  return logs.messages().filter { it.startsWith("==> Starting ") }.map { it.removePrefix("==> Starting ").removeSuffix("…") }
}
