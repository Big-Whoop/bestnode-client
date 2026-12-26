package ch.fahsel.bestnode.client.process.reactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ch.fahsel.bestnode.client.process.ProcessRequest;
import ch.fahsel.bestnode.client.process.ProcessTimeoutException;
import ch.fahsel.bestnode.client.process.ProcessResult;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.slf4j.LoggerFactory;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

class ReactiveProcessTests {

	private static final Duration WAIT = Duration.ofSeconds(60);

	private final ReactiveProcessRunner runner = new ReactiveProcessRunner();

	@AfterEach
	void closeRunner() {
		runner.close();
	}

	@Test
	void runReturnsTheExitCodeAndTheOutputTail() {
		ProcessResult result = runner.run(helper("exit", "3")).block(WAIT);

		assertThat(result.exitCode()).isEqualTo(3);
		assertThat(result.outputTail()).containsExactly("one", "two", "three");
	}

	/** A prefix and an exact name, both without regard to case. */
	@Test
	void theWithheldEnvironmentMatchesByPrefixAndByName() {
		Map<String, String> inherited = new HashMap<>(Map.of("BESTNODE_TOKEN", "s3cr3t", "bestnode_server_url", "https://server",
				"BESTNODE_CLIENT_NAME", "ryzen", "PATH", "/usr/bin", "HOME", "/home/user", "LANG", "C",
				"SECRET_TOKEN", "jwt", "secret_token", "jwt"));

		inherited.keySet().removeIf(new WithheldEnvironment(List.of("BESTNODE_*", "SECRET_TOKEN")));

		assertThat(inherited).containsOnlyKeys("PATH", "HOME", "LANG");
		assertThat(WithheldEnvironment.NONE.test("BESTNODE_TOKEN")).isFalse();
	}

	/** An inherited variable the runner withholds does not reach the process; one the request sets does. */
	@Test
	void aProcessDoesNotInheritWhatTheRunnerWithholds() {
		var withholding = new ReactiveProcessRunner(new WithheldEnvironment(List.of("PATH", "BESTNODE_*")));

		ProcessResult result = withholding.run(helper("env", "PATH", "BESTNODE_SET_BY_REQUEST").withEnvironment("BESTNODE_SET_BY_REQUEST", "kept"))
				.block(WAIT);

		assertThat(result.outputTail()).containsExactly("PATH=null", "BESTNODE_SET_BY_REQUEST=kept");
		assertThat(runner.run(helper("env", "PATH")).block(WAIT).outputTail()).singleElement().asString().doesNotEndWith("=null");
	}

	/** F31: Linux ends an engine before the client when memory runs out, in a container above all. */
	@Test
	@EnabledOnOs(OS.LINUX)
	void aStartedProcessIsTheFirstToGoWhenMemoryRunsOut() throws IOException {
		ReactiveProcess process = runner.start(helper("echo"));
		Disposable running = process.output().subscribe();
		try {
			long pid = process.pid().block(WAIT);
			assertThat(Files.readString(Path.of("/proc", Long.toString(pid), "oom_score_adj")).strip()).isEqualTo("1000");
			// the client itself keeps its own
			assertThat(Files.readString(Path.of("/proc/self/oom_score_adj")).strip()).isNotEqualTo("1000");
		}
		finally {
			process.send("quit");
			running.dispose();
		}
	}

	/**
	 * ADR 1011: as many silent processes as the machine has CPUs would stop every virtual thread of the client after 30 s
	 * if virtual threads read their output.
	 */
	@Test
	void readsTheOutputOnPlatformThreads() {
		ReactiveProcess process = runner.start(helper("echo"));
		process.send("quit");

		List<Boolean> virtual = process.output().map(line -> Thread.currentThread().isVirtual()).collectList().block(WAIT);

		assertThat(virtual).containsExactly(false);
	}

	@Test
	void conversesOverStdinInOrder() {
		ReactiveProcess process = runner.start(helper("echo"));
		process.send("a");
		process.send("b");
		process.send("quit");

		List<String> lines = process.output().collectList().block(WAIT);

		assertThat(lines).containsExactly("ready", "got: a", "got: b");
		assertThat(process.exit().block(WAIT).exitCode()).isZero();
	}

	@Test
	void closingStdinLetsAReaderUntilTheEndFinish() {
		ProcessResult result = runner.run(helper("count").withInput("x", "y", "z")).block(WAIT);

		assertThat(result.outputTail()).containsExactly("3 lines");
	}

	@Test
	void masksSecretsInTheOutput() {
		ReactiveProcess process = runner.start(helper("echo").withSecret("s3cr3t"));
		process.send("password s3cr3t");
		process.send("quit");

		List<String> lines = process.output().collectList().block(WAIT);

		assertThat(lines).containsExactly("ready", "got: password ********");
		assertThat(process.exit().block(WAIT).tail()).doesNotContain("s3cr3t");
	}

	@Test
	void cancellingEndsTheProcessAndItsChildren() throws Exception {
		ReactiveProcess process = runner.start(helper("tree", helperSource().toString()));

		List<Long> pids = process.output().take(2).map(line -> Long.parseLong(line.split(" ")[1])).collectList().block(WAIT);

		assertThat(pids).hasSize(2);
		for (long pid : pids) {
			Optional<ProcessHandle> handle = ProcessHandle.of(pid);
			if (handle.isPresent()) {
				handle.get().onExit().get(30, TimeUnit.SECONDS);
			}
		}
		var exit = process.exit();
		assertThatThrownBy(() -> exit.block(WAIT)).isInstanceOf(CancellationException.class);
	}

	@Test
	void endsAProcessThatRunsPastItsTimeout() {
		ProcessRequest request = helper("sleep").withTimeout(Duration.ofSeconds(5));
		var run = runner.run(request);

		assertThatThrownBy(() -> run.block(WAIT)).isInstanceOf(ProcessTimeoutException.class)
				.hasMessageContaining("sleeping");
	}

	/**
	 * A detached child keeps the pipe open after the exit; the result must not wait for it. What becomes of
	 * the child is not part of the contract: a process may leave children behind on purpose, so a normal
	 * exit ends none, and the test only cleans up after itself.
	 */
	@Test
	void theExitIsReportedEvenWhileAnotherProcessKeepsThePipeOpen() {
		ProcessResult result = runner.run(helper("orphan", helperSource().toString())).block(WAIT);
		// the orphan writes "sleeping" into the same pipe, so its pid is looked for, not taken from the last line
		long orphan = result.outputTail().stream().filter(line -> line.startsWith("orphan "))
				.map(line -> Long.parseLong(line.substring("orphan ".length()))).findFirst().orElseThrow();
		try {
			assertThat(result.exitCode()).isZero();
		}
		finally {
			ProcessHandle.of(orphan).ifPresent(ProcessHandle::destroyForcibly);
		}
	}

	/**
	 * Cancelled after the process ended and before its exit was told, while the pipe's grace still runs: the
	 * exit ends as cancelled instead of never.
	 *
	 * <p>On Windows only. The state the test needs, a process that has
	 * ended while a child keeps its pipe open, does not hold elsewhere: on Linux the JDK closes a process's
	 * output stream itself once the process has exited, as soon as it gets the stream's lock, which a blocked
	 * read holds. The child writes {@code sleeping} a moment after the exit, the read returns, and whether the
	 * reader or the JDK takes the lock next decides between a pipe that stays open and an end of stream,
	 * which reports the exit with its code before the cancel. Both are right; the test measured that race
	 * and failed on a Linux build agent in two of three runs, never on Windows. So the pipeline does not run it, a local build on Windows does.
	 */
	@Test
	@EnabledOnOs(OS.WINDOWS)
	void aCancelBetweenTheExitAndItsReportEndsTheExit() {
		ReactiveProcess process = runner.start(helper("orphan", helperSource().toString()));
		String line = process.output().filter(output -> output.startsWith("orphan "))
				// the parent is gone two seconds after its last line, the child holds the pipe, the grace is five
				.concatMap(output -> Mono.delay(Duration.ofSeconds(2)).thenReturn(output)).next().block(WAIT);
		try {
			var exit = process.exit();
			Duration patience = Duration.ofSeconds(20);
			assertThatThrownBy(() -> exit.block(patience)).isInstanceOf(CancellationException.class);
		}
		finally {
			ProcessHandle.of(Long.parseLong(line.substring("orphan ".length()))).ifPresent(ProcessHandle::destroyForcibly);
		}
	}

	/**
	 * The deadline is a branch of the output, so a cancel takes it away with the process: the timer that was
	 * set for it is disposed, and nothing is logged as having run past it.
	 *
	 * <p>The test asks the timer itself and measures no time. The deadline is an hour, so that it bounds
	 * nothing here: how long the JVM of the helper takes to start and to write its first line is its own
	 * matter, bounded by {@code WAIT}. The cancel comes with that line and is finished by the thread that
	 * brought it, a moment after the line has arrived, so the timer is waited for and not looked at once.
	 */
	@Test
	void aCancelledProcessLeavesNoDeadlineBehind() {
		Duration timeout = Duration.ofHours(1);
		Logger logger = (Logger) LoggerFactory.getLogger(ReactiveProcess.class);
		ListAppender<ILoggingEvent> logged = new ListAppender<>();
		logged.start();
		logger.addAppender(logged);
		Timers timers = new Timers();
		Schedulers.setFactory(new Schedulers.Factory() {
			@Override
			public Scheduler newParallel(int parallelism, ThreadFactory threadFactory) {
				return timers;
			}
		});
		try {
			ReactiveProcess process = runner.start(helper("sleep").withTimeout(timeout));

			assertThat(process.output().take(1).collectList().block(WAIT)).containsExactly("sleeping");

			await().atMost(WAIT).untilAsserted(() -> assertThat(timers.setFor(timeout)).singleElement()
					.matches(Disposable::isDisposed, "is disposed"));
			assertThat(logged.list).extracting(ILoggingEvent::getFormattedMessage).noneMatch(message -> message.contains("ran past"));
		}
		finally {
			Schedulers.resetFactory();
			timers.dispose();
			logger.detachAppender(logged);
		}
	}

	/** An engine runs as long as its games: a process without a timeout runs until it exits, or is cancelled. */
	@Test
	void aProcessWithoutATimeoutRunsUntilItExitsOrIsCancelled() {
		assertThat(helper("exit", "4").withoutTimeout().timeout()).isNull();
		assertThat(runner.run(helper("exit", "4").withoutTimeout()).block(WAIT).exitCode()).isEqualTo(4);

		ReactiveProcess process = runner.start(helper("sleep").withoutTimeout());
		assertThat(process.output().take(1).collectList().block(WAIT)).containsExactly("sleeping");
		var exit = process.exit();
		assertThatThrownBy(() -> exit.block(WAIT)).isInstanceOf(CancellationException.class);
	}

	/** The conversation goes to the executable's logger at DEBUG: what it wrote as it is, what it got with "> ". */
	@Test
	void logsTheConversationAtDebug() {
		Logger logger = (Logger) LoggerFactory.getLogger("ch.fahsel.bestnode.client.process.output.java");
		ListAppender<ILoggingEvent> logged = new ListAppender<>();
		logged.start();
		logger.addAppender(logged);
		Level level = logger.getLevel();
		logger.setLevel(Level.DEBUG);
		try {
			ReactiveProcess process = runner.start(helper("echo"));
			process.send("a");
			process.send("quit");
			process.output().blockLast(WAIT);

			assertThat(logged.list).allMatch(event -> event.getLevel() == Level.DEBUG)
				.extracting(ILoggingEvent::getFormattedMessage)
				.contains("ready", "> a", "got: a", "> quit");
		}
		finally {
			logger.setLevel(level);
			logger.detachAppender(logged);
		}
	}

	/** Children the process starts while it is being ended are ended too. */
	@Test
	void endingAProcessAlsoEndsTheChildrenItStartsMeanwhile() throws IOException {
		Path pids = Files.createTempFile("bestnode-spawner", ".pids");
		try {
			ReactiveProcess process = runner.start(helper("spawner", helperSource().toString(), pids.toString()));

			process.output().take(3).blockLast(WAIT);

			// the spawner is gone once the exit is told; what it started up to then is in the file
			var exit = process.exit();
			assertThatThrownBy(() -> exit.block(WAIT)).isInstanceOf(CancellationException.class);
			List<Long> children = Files.readAllLines(pids).stream().filter(line -> !line.isBlank()).map(Long::parseLong).toList();
			assertThat(children).hasSizeGreaterThanOrEqualTo(3);
			await().atMost(WAIT).untilAsserted(() -> assertThat(children).allSatisfy(pid ->
					assertThat(ProcessHandle.of(pid).map(ProcessHandle::isAlive)).isIn(Optional.empty(), Optional.of(false))));
		}
		finally {
			Files.readAllLines(pids).stream().filter(line -> !line.isBlank())
				.forEach(pid -> ProcessHandle.of(Long.parseLong(pid)).ifPresent(ProcessHandle::destroyForcibly));
			Files.delete(pids);
		}
	}

	/** Closing the runner, as Spring does when the context closes, disposes the scheduler it made, not one handed in. */
	@Test
	void closingTheRunnerDisposesItsOwnScheduler() {
		ReactiveProcessRunner own = new ReactiveProcessRunner();
		Scheduler handedIn = Schedulers.newSingle("handed-in");
		ReactiveProcessRunner borrowing = new ReactiveProcessRunner(handedIn, WithheldEnvironment.NONE);
		try {
			own.close();
			borrowing.close();

			assertThat(own.isClosed()).isTrue();
			assertThat(borrowing.isClosed()).isFalse();
		}
		finally {
			handedIn.dispose();
		}
	}

	@Test
	void runsOnlyOnce() {
		ReactiveProcess process = runner.start(helper("exit", "0"));
		process.output().blockLast(WAIT);
		var again = process.output();

		assertThatThrownBy(() -> again.blockLast(WAIT)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void failsWhenTheCommandDoesNotExist() {
		ReactiveProcess process = runner.start(ProcessRequest.of("bestnode-no-such-command"));

		var output = process.output();
		var exit = process.exit();
		assertThatThrownBy(() -> output.blockLast(WAIT)).hasRootCauseInstanceOf(IOException.class);
		assertThatThrownBy(() -> exit.block(WAIT)).hasRootCauseInstanceOf(IOException.class);
	}

	/**
	 * Reactor's clock for {@code Mono.delay}, the parallel scheduler, which keeps every timer it is asked for.
	 */
	private static final class Timers implements Scheduler {

		private record Timer(Duration delay, Disposable task) {
		}

		private final Scheduler parallel = Schedulers.newParallel("timers", 1);

		private final List<Timer> timers = new CopyOnWriteArrayList<>();

		/** The timers that were set for this delay, run, disposed or neither. */
		List<Disposable> setFor(Duration delay) {
			return timers.stream().filter(timer -> timer.delay().equals(delay)).map(Timer::task).toList();
		}

		@Override
		public Disposable schedule(Runnable task) {
			return parallel.schedule(task);
		}

		@Override
		public Disposable schedule(Runnable task, long delay, TimeUnit unit) {
			Disposable timer = parallel.schedule(task, delay, unit);
			timers.add(new Timer(Duration.of(delay, unit.toChronoUnit()), timer));
			return timer;
		}

		@Override
		public Worker createWorker() {
			return parallel.createWorker();
		}

		@Override
		public void dispose() {
			parallel.dispose();
		}
	}

	private static ProcessRequest helper(String... args) {
		String java = ProcessHandle.current().info().command().orElse("java");
		String[] command = new String[args.length + 2];
		command[0] = java;
		command[1] = helperSource().toString();
		System.arraycopy(args, 0, command, 2, args.length);
		return ProcessRequest.of(command);
	}

	private static Path helperSource() {
		try {
			return Path.of(ReactiveProcessTests.class.getResource("/process/Helper.java").toURI());
		}
		catch (URISyntaxException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
