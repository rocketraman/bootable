package com.github.rocketraman.bootable.boot

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** A command that runs on a [Bootable], from [Bootable.command]. Return it to [bootCommand]. */
class BootableCommand internal constructor(
  internal val bootable: Bootable,
  internal val block: suspend () -> Int,
) {
  /**
   * Starts the services, runs the command, stops the services, and returns the exit code:
   *
   * - the command's own, once it has run;
   * - `1` if the command throws;
   * - that of the [Bootable.stop] that interrupts it, such as a signal's, which is 128 plus the signal's number, or that
   *   of a service that fails meanwhile (see [AppService.scopeFailurePolicy]);
   * - `-1` if a service fails to start, and the command doesn't run;
   * - `1` if the services don't stop within [maxShutdownTime], whatever the command's own.
   *
   * A stop cancels the command, and waits for it, for up to [maxShutdownTime], before the services stop. So does
   * cancelling the coroutine that runs this, which then rethrows.
   *
   * It neither exits nor halts the process, nor installs a shutdown hook: [bootCommand] does those. Like its
   * [Bootable], a command runs once.
   */
  suspend fun run(maxShutdownTime: Duration = 30.seconds): Int =
    bootable.run(StartupTimeline(TimeSource.Monotonic.markNow()), maxShutdownTime, command = block)
}
