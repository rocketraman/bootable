# Commands

> Run a task and exit, such as migrations, a backfill, or a Kubernetes Job, on the services it needs, with its exit code.

A command is a program that runs one task and exits: migrations, a backfill, an admin tool, a Kubernetes `Job`. `bootCommand { }` runs one on Bootable: it starts the services the command needs, runs a suspending function, stops the services in order, and exits with the function’s exit code. So a command’s config, logging, and lifecycle work as the application’s do, and it can share the application’s wiring.

```kotlin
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
```

`bootCommand`'s block builds the application, as [`boot`](https://rocketraman.github.io/bootable/bootable/next/concepts/lifecycle.html.md#boot)'s does, and returns a command, from `Bootable`'s `command`. The command’s function returns its exit code, here that of this class:

```kotlin
class Backfill(private val notes: NoteRepository) {
  /** Adds the missing notes, and returns the exit code. */
  suspend fun run(): Int {
    repeat(3) { notes.add("note $it") }
    println("${notes.count()} notes")
    return 0
  }
}
```

The function runs once every service has started, on `Dispatchers.Default`, with the services it needs running. Wrap blocking calls in it, such as JDBC or file IO, in `withContext(Dispatchers.IO)`. It returns an exit code, rather than calling `exitProcess`, so that the services stop first.

## Only the services it needs

A command starts every service of its `Bootable`, as an application does. So give it only the ones it needs: an application’s own `Bootable` also has its servers, its consumers, and its leader election.

Leaving out the `Serving` phase isn’t enough. Leader election starts in `Infrastructure`, the health server in `Telemetry`, and a consumer that declares no ordering in `Application`.

There are two ways to wire a subset, shown here for an application with a database, a server, and a consumer.

### A smaller graph

Build a graph for the command from the parts it shares with the server, without the server’s own services. The command gets every service those parts provide, without listing them.

**Vanilla:**

List the services:

```kotlin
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
```

**Kodein:**

Import the shared module in both:

```kotlin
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
```

**Koin:**

Include the shared modules in both:

```kotlin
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
```

**Metro:**

Name the command’s bindings, rather than discovering them: without `additionalScopes = [BootScope::class]`, no `-metro` module joins the graph on its own, such as the leader election the server depends on. A container is named in `bindingContainers`, and a bindings interface is a supertype of the graph:

```kotlin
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
```

**Inara:**

Compose a second module of the same parts:

```kotlin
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
```

### Services of the application’s own graph

Or take the services from the application’s own graph, and make a `Bootable` of those alone. The graph builds its instances lazily, so only these services, and what they use, are built, and config that only the server needs isn’t read. But nothing checks that the list is complete: a service the command uses, and the list leaves out, never starts. This suits a command with few services, such as migrations, whose service migrates as it starts, so the command’s function has nothing left to do:

**Vanilla:**

```kotlin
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
```

**Kodein:**

```kotlin
fun migrate(): BootableCommand {
  val di = serverDI().direct
  // builds, and starts, only these two, and what they use
  return Bootable(setOf(di.instance<JdbcDataSourceService>(), di.instance<FlywayMigrationService>())).command { 0 }
}
```

**Koin:**

```kotlin
fun migrate(): BootableCommand {
  val koin = serverKoin()
  // builds, and starts, only these two, and what they use
  return Bootable(setOf(koin.get<JdbcDataSourceService>(), koin.get<FlywayMigrationService>())).command { 0 }
}
```

**Metro:**

```kotlin
fun migrate(): BootableCommand {
  val graph = createGraph<ServerGraph>()
  // builds, and starts, only these two, and what they use
  return Bootable(setOf(graph.database, graph.migrations)).command { 0 }
}
```

**Inara:**

```kotlin
fun migrate(): BootableCommand {
  val module = serverModule()
  // builds, and starts, only these two, and what they use
  return Bootable(setOf(module.jdbcDataSourceService, module.flywayMigrationService)).command { 0 }
}
```

A `Bootable` built this way has the default lifecycle controllers, the default start order, and ties broken by name; pass it the graph’s own if the command needs them.

## Exit codes

| What happens | Exit code |
| --- | --- |
| The command’s function returns | the code it returns |
| The command’s function throws | 1 |
| A signal interrupts the command: `HUP`, `INT`, or `TERM` | 128 plus the signal’s number: 129, 130, or 143 |
| A service fails while the command runs | 1, or that of the service’s [`scopeFailurePolicy`](https://rocketraman.github.io/bootable/bootable/next/concepts/lifecycle.html.md#failure) |
| Code calls `Bootable`'s `stop` before the command has finished | the code it gives |
| The wiring or a service’s start fails, so the command doesn’t run | \-1, which the process reports as 255 |
| The services don’t stop within `maxShutdownTime` | 1, whatever the command’s own |

An application that runs until it is stopped exits with 0 on a signal, as that is how it normally stops. A command that a signal interrupts hasn’t finished, so its exit code isn’t 0: a Kubernetes `Job` whose pod is evicted, for example, is retried, rather than taken for complete.

The last row means a command that succeeded can exit with 1, and so be run again: make a command that is retried safe to run twice.

## Stopping

When the command’s function has returned or thrown, the services stop, in the reverse of the start order, so telemetry is exported last, and its last spans and measurements with it. The [drain delay](https://rocketraman.github.io/bootable/bootable/next/http/health.html.md#drain) doesn’t apply to a command, since nothing routes to it.

A stop meanwhile, such as by a signal, cancels the command’s function, and waits for it before the services stop, so it can clean up with them still running. Cancellation is cooperative: a function that blocks, or swallows its `CancellationException`, carries on. It has `maxShutdownTime` to finish, 30 seconds by default, after which the services stop without it. The services then have `maxShutdownTime` of their own, so a platform’s grace period, such as Kubernetes’s `terminationGracePeriodSeconds`, must cover both.

## Output and arguments

`bootCommand` leaves standard output and error alone, so a command can print its output, where `boot` redirects them to the log. Pass `redirectStandardOutErr = true` to redirect them. The log’s console output is on standard output too, by default.

Parsing arguments is the application’s own, with a library such as [Clikt](https://ajalt.github.io/clikt/), whose command calls `bootCommand` from its `run`, or by hand. One program can be both the server and its commands:

```kotlin
fun main(args: Array<String>) = when (val command = args.firstOrNull()) {
  null -> boot { server() }
  "migrate" -> bootCommand { migrate() }
  "backfill" -> bootCommand { backfill() }
  else -> {
    System.err.println("Unknown command: $command")
    exitProcess(2)
  }
}
```

## Testing and embedding

`BootableCommand`'s `run` is a suspending function that runs the command, and returns the exit code, without exiting the process:

```kotlin
val exitCode = backfill().run()
```

## Reference

- [`bootCommand`](https://rocketraman.github.io/bootable/bootable/next/api/boot/com.github.rocketraman.bootable.boot/boot-command.html): the entry point
- [`BootableCommand`](https://rocketraman.github.io/bootable/bootable/next/api/boot/com.github.rocketraman.bootable.boot/-bootable-command/index.html): a command
- [`Bootable`](https://rocketraman.github.io/bootable/bootable/next/api/boot/com.github.rocketraman.bootable.boot/-bootable/index.html): the runtime
