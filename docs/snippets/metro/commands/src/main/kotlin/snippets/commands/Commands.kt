package snippets.commands

import com.github.rocketraman.bootable.boot.AppService
import com.github.rocketraman.bootable.boot.BootScope
import com.github.rocketraman.bootable.boot.Bootable
import com.github.rocketraman.bootable.boot.BootableCommand
import com.github.rocketraman.bootable.boot.BootableDefaultBindings
import com.github.rocketraman.bootable.boot.BootableGraph
import com.github.rocketraman.bootable.boot.boot
import com.github.rocketraman.bootable.boot.bootCommand
import com.github.rocketraman.bootable.client.http.ktor.CioClientEngine
import com.github.rocketraman.bootable.client.http.ktor.KtorClientEngine
import com.github.rocketraman.bootable.config.HopliteConfigBindings
import com.github.rocketraman.bootable.config.common.HostPort
import com.github.rocketraman.bootable.db.exposed.ExposedBindings
import com.github.rocketraman.bootable.db.flyway.FlywayBindings
import com.github.rocketraman.bootable.db.flyway.FlywayMigrationService
import com.github.rocketraman.bootable.db.jdbc.HikariPoolBindings
import com.github.rocketraman.bootable.db.jdbc.JdbcDataSourceBindings
import com.github.rocketraman.bootable.db.jdbc.JdbcDataSourceService
import com.github.rocketraman.bootable.db.jdbc.SqliteConfigBindings
import com.github.rocketraman.bootable.server.http.ktor.CioKtorService
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createGraph
import io.ktor.server.application.*
import org.jetbrains.exposed.v1.jdbc.Database
import snippets.database.NoteRepository

sealed interface AppScope

class NoteServer(private val notes: NoteRepository) : CioKtorService("notes", HostPort(port = 8000)) {
  override fun Application.module() = Unit
}

// leader election's HTTP client, as the server depends on boot-leader-k8s-metro
@ContributesTo(AppScope::class)
interface HttpClientEngineBindings {
  @Provides fun ktorClientEngine(): KtorClientEngine = CioClientEngine()
}

// tag::subset[]
// contributed to the server's scope, with the rest of the server
@ContributesTo(AppScope::class)
interface ServerBindings {
  @Provides @SingleIn(AppScope::class)
  fun noteRepository(db: Database): NoteRepository = NoteRepository(db)

  @Provides @IntoSet @SingleIn(AppScope::class)
  fun consumer(notes: NoteRepository): AppService = NoteConsumer(notes)

  @Provides @IntoSet @SingleIn(AppScope::class)
  fun server(notes: NoteRepository): AppService = NoteServer(notes)
}

// discovers the bindings of every -metro module the application depends on
@DependencyGraph(AppScope::class, additionalScopes = [BootScope::class])
interface ServerGraph : BootableGraph {
  val database: JdbcDataSourceService
  val migrations: FlywayMigrationService
}

// discovers nothing: it has the bindings it names, and no others
@DependencyGraph(
  bindingContainers = [BootableDefaultBindings::class, HopliteConfigBindings::class, SqliteConfigBindings::class],
)
interface BackfillGraph : BootableGraph, JdbcDataSourceBindings, HikariPoolBindings, FlywayBindings, ExposedBindings {
  val backfill: Backfill

  @Provides fun backfill(db: Database): Backfill = Backfill(NoteRepository(db))
}

fun server() = boot { createGraph<ServerGraph>().bootable }

fun main() = bootCommand { backfill() }

fun backfill(): BootableCommand {
  val graph = createGraph<BackfillGraph>()
  return graph.bootable.command { graph.backfill.run() }
}
// end::subset[]

// tag::pick[]
fun migrate(): BootableCommand {
  val graph = createGraph<ServerGraph>()
  // builds, and starts, only these two, and what they use
  return Bootable(setOf(graph.database, graph.migrations)).command { 0 }
}
// end::pick[]
