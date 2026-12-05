package snippets.commands.main

import com.github.rocketraman.bootable.boot.Bootable
import com.github.rocketraman.bootable.boot.boot
import com.github.rocketraman.bootable.boot.bootCommand
import kotlin.system.exitProcess
import snippets.commands.backfill
import snippets.commands.migrate

private fun server() = Bootable(emptySet())

// tag::main[]
fun main(args: Array<String>) = when (val command = args.firstOrNull()) {
  null -> boot { server() }
  "migrate" -> bootCommand { migrate() }
  "backfill" -> bootCommand { backfill() }
  else -> {
    System.err.println("Unknown command: $command")
    exitProcess(2)
  }
}
// end::main[]
