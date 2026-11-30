package snippets.commands

import com.github.rocketraman.bootable.boot.AppService
import snippets.database.NoteRepository

// tag::backfill[]
class Backfill(private val notes: NoteRepository) {
  /** Adds the missing notes, and returns the exit code. */
  suspend fun run(): Int {
    repeat(3) { notes.add("note $it") }
    println("${notes.count()} notes")
    return 0
  }
}
// end::backfill[]

/** Consumes a queue, in the default phase, as a service that declares no ordering does. Only the server runs it. */
class NoteConsumer(private val notes: NoteRepository) : AppService
