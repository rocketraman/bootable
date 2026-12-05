package com.github.rocketraman.bootable.boot

import de.infix.testBalloon.framework.core.testSuite
import java.util.Collections
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import sun.misc.Signal
import sun.misc.SignalHandler

/** Records its start and stop, and fails in the background once [failure] completes. */
private class CommandTestService(
  override val name: String,
  private val phase: Phase,
  private val events: MutableList<String>,
  private val failStart: Boolean = false,
  private val blockStop: Boolean = false,
) : AppService {
  val failure = CompletableDeferred<Unit>()

  override fun ordering() = Ordering(phase)

  override suspend fun start(scope: CoroutineScope) {
    events += "start $name"
    check(!failStart) { "$name failed to start" }
    scope.launch {
      failure.await()
      error("$name's background work failed")
    }
  }

  override suspend fun shutdown() {
    events += "stop $name"
    if (blockStop) awaitCancellation()
  }
}

private fun events(): MutableList<String> = Collections.synchronizedList(mutableListOf())

/** The command runs on a real dispatcher, so these tests run in real time. */
val BootableCommandTest by testSuite {
  fun pool(events: MutableList<String>) = CommandTestService("pool", DefaultPhase.Infrastructure, events)

  fun bootable(vararg services: AppService, controllers: Set<LifecycleController> = emptySet()) =
    Bootable(services.toSet(), setOf(AppStartStopLifecycleController()) + controllers)

  test("a command runs once the services have started, which then stop, with its exit code") {
    val events = events()
    val command = bootable(
      pool(events),
      CommandTestService("migrate", DefaultPhase.Initialization, events),
    ).command {
      events += "command"
      7
    }

    assert(runBlocking { command.run() } == 7)
    assert(events == listOf("start pool", "start migrate", "command", "stop migrate", "stop pool"))
  }

  test("a command that throws exits with 1, once the services have stopped") {
    val events = events()
    val command = bootable(pool(events)).command { error("failed") }

    assert(runBlocking { command.run() } == 1)
    assert(events == listOf("start pool", "stop pool"))
  }

  test("a command whose own timeout passes has failed, rather than been cancelled") {
    val events = events()
    val command = bootable(pool(events)).command { withTimeout(1.milliseconds) { awaitCancellation() } }

    assert(runBlocking { command.run() } == 1)
    assert(events == listOf("start pool", "stop pool"))
  }

  test("a command doesn't run if a service fails to start") {
    val events = events()
    val command = bootable(
      pool(events),
      CommandTestService("migrate", DefaultPhase.Initialization, events, failStart = true),
    ).command {
      events += "command"
      0
    }

    assert(runBlocking { command.run() } == -1)
    assert(events == listOf("start pool", "start migrate", "stop pool"))
  }

  test("a command doesn't run if a stop was asked for before it") {
    val events = events()
    val bootable = bootable(pool(events))
    bootable.stop(5)

    val exitCode = runBlocking {
      bootable.command {
        events += "command"
        0
      }.run()
    }
    assert(exitCode == 5)
    assert("command" !in events)
  }

  test("a stop cancels the command, and waits for it, before the services stop, and its exit code counts") {
    val events = events()
    val bootable = bootable(pool(events))
    val started = CompletableDeferred<Unit>()
    val command = bootable.command {
      started.complete(Unit)
      try {
        awaitCancellation()
      } finally {
        withContext(NonCancellable) { delay(50.milliseconds) }
        events += "command cleaned up"
      }
    }

    runBlocking {
      val run = async { command.run() }
      started.await()
      bootable.stop(3)
      assert(run.await() == 3)
    }
    assert(events == listOf("start pool", "command cleaned up", "stop pool"))
  }

  test("a service that fails while the command runs cancels it, and exits with 1") {
    val events = events()
    val pool = pool(events)
    val started = CompletableDeferred<Unit>()
    val command = bootable(pool).command {
      started.complete(Unit)
      try {
        awaitCancellation()
      } finally {
        events += "command cancelled"
      }
    }

    runBlocking {
      val run = async { command.run() }
      started.await()
      pool.failure.complete(Unit)
      assert(run.await() == 1)
    }
    assert(events == listOf("start pool", "command cancelled", "stop pool"))
  }

  test("a command that blocks, ignoring its cancellation, doesn't keep the services from stopping") {
    val events = events()
    val bootable = bootable(pool(events))
    val started = CompletableDeferred<Unit>()
    val command = bootable.command {
      started.complete(Unit)
      Thread.sleep(1_000)
      events += "command returned"
      0
    }

    runBlocking {
      val run = async { command.run(maxShutdownTime = 100.milliseconds) }
      started.await()
      bootable.stop(3)
      assert(run.await() == 3)
    }
    assert(events.take(2) == listOf("start pool", "stop pool"))
  }

  test("a stop that outlasts the shutdown timeout exits with 1, whatever the command's exit code") {
    val events = events()
    val stuck = CommandTestService("stuck", DefaultPhase.Infrastructure, events, blockStop = true)
    val command = bootable(stuck).command { 0 }

    assert(runBlocking { command.run(maxShutdownTime = 100.milliseconds) } == 1)
  }

  test("cancelling the run cancels the command, stops the services, then rethrows") {
    val events = events()
    val started = CompletableDeferred<Unit>()
    val command = bootable(pool(events)).command {
      started.complete(Unit)
      try {
        awaitCancellation()
      } finally {
        events += "command cancelled"
      }
    }

    runBlocking {
      val run = launch { command.run() }
      started.await()
      run.cancelAndJoin()
      assert(run.isCancelled)
    }
    assert(events == listOf("start pool", "command cancelled", "stop pool"))
  }

  test("a command runs once") {
    val command = bootable().command { 0 }
    runBlocking {
      assert(command.run() == 0)
      assert(runCatching { command.run() }.exceptionOrNull() is IllegalStateException)
    }
  }

  test("a signal interrupts a command with 128 plus its number, and stops an application without one with 0") {
    val hup = Signal("HUP")
    try {
      val started = CompletableDeferred<Unit>()
      val command = bootable(controllers = setOf(StopSignalHandlerLifecycleController())).command {
        started.complete(Unit)
        awaitCancellation()
      }
      runBlocking {
        val run = async { command.run() }
        started.await()
        Signal.raise(hup)
        assert(run.await() == 128 + hup.number)
      }

      val running = CompletableDeferred<Unit>()
      val observer = object : LifecycleController {
        override suspend fun appRunning() {
          running.complete(Unit)
        }
      }
      val application = bootable(controllers = setOf(StopSignalHandlerLifecycleController(), observer))
      runBlocking {
        val run = async { application.run() }
        running.await()
        Signal.raise(hup)
        assert(run.await() == 0)
      }
    } finally {
      listOf("HUP", "INT", "TERM").forEach { Signal.handle(Signal(it), SignalHandler.SIG_DFL) }
    }
  }

  test("a command's end doesn't wait for the drain delay") {
    val health = HealthLifecycleController(config = ReadinessConfig(drainDelay = 1.hours))
    val states = Collections.synchronizedList(mutableListOf<LifecycleState>())
    val command = bootable(controllers = setOf(health)).command {
      states += health.state
      0
    }

    val began = TimeSource.Monotonic.markNow()
    assert(runBlocking { command.run() } == 0)
    assert(began.elapsedNow() < 30.seconds)
    assert(states == listOf(LifecycleState.Running))
    assert(health.state == LifecycleState.Stopped)
  }
}
