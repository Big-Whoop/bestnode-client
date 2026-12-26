package ch.fahsel.bestnode.client.process.reactive;

import ch.fahsel.bestnode.client.process.ProcessRequest;
import ch.fahsel.bestnode.client.process.ProcessTimeoutException;
import ch.fahsel.bestnode.client.process.ProcessResult;
import ch.fahsel.bestnode.client.process.RunningProcess;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import ch.fahsel.bestnode.client.reactive.SchedulerWrapper;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Scheduler;

/**
 * A process as a reactive conversation: its output is a {@link Flux} of lines, its input is sent
 * line by line, its end is {@link Process#onExit()}. Single use, one subscriber, one process.
 *
 * <p>Nothing here waits. Reading and writing a pipe are blocking calls in Java, the one kind of
 * blocking allowed, and run on the scheduler handed in, which is backed by virtual threads. Lines
 * sent before the process has started are kept and written in order once it has. Cancelling the
 * subscription or reaching the timeout ends the process and everything it started.
 */
@SchedulerWrapper
public final class ReactiveProcess implements RunningProcess {

	private static final Logger LOG = LoggerFactory.getLogger(ReactiveProcess.class);

	private static final int TAIL_LINES = 50;

	/** The out-of-memory score of the processes the client starts: Linux's highest, they go first (F31). */
	private static final String OOM_SCORE_FIRST = "1000";

	/** The exit code of a process ended by SIGKILL on Linux and macOS (128 + 9). */
	private static final int KILLED = 137;

	/** How often the descendants of a process are looked for and ended before the process itself, see {@link #endTree}. */
	private static final int END_ROUNDS = 5;

	/** How long the lines are read on after the process exited, for what the pipe still holds. */
	private static final Duration PIPE_GRACE = Duration.ofSeconds(5);

	/**
	 * Parent of the loggers that carry the conversation with every process, one logger per executable below it.
	 * What the process wrote goes out as it wrote it, what was sent to it with {@code > } in front, both at DEBUG:
	 * an engine's {@code info} lines would flood the log otherwise. Configuring this one name sets the level for
	 * all processes.
	 */
	private static final String OUTPUT_LOGGER = "ch.fahsel.bestnode.client.process.output.";

	private final ProcessRequest request;

	private final Scheduler scheduler;

	private final Scheduler pipes;

	private final Predicate<String> withheld;

	private final AtomicBoolean subscribed = new AtomicBoolean();

	private final Sinks.One<ProcessResult> outcome = Sinks.one();

	private final Sinks.One<Long> pid = Sinks.one();

	private final Sinks.Many<String> input = Sinks.many().unicast().onBackpressureBuffer();

	private final Deque<String> tail = new ArrayDeque<>();

	/**
	 * Where the conversation goes, what the process wrote and what it was sent: a logger named after the
	 * executable, so it can be filtered on its own.
	 */
	private final Consumer<String> outputLine;

	private final Consumer<String> inputLine;

	private final AtomicBoolean timedOut = new AtomicBoolean();

	/**
	 * @param request what to start
	 * @param scheduler where the process is started and written to, backed by virtual threads
	 * @param pipes where its output is read, backed by platform threads: such a read holds its thread for as long as
	 *        the process is silent (ADR 1011)
	 * @param withheld the inherited environment variables, by name, that the process does not get; what the request
	 *        sets itself is put in afterwards and stays, whatever its name
	 */
	public ReactiveProcess(ProcessRequest request, Scheduler scheduler, Scheduler pipes, Predicate<String> withheld) {
		this.request = request;
		this.scheduler = scheduler;
		this.pipes = pipes;
		this.withheld = withheld;
		// the executable's name without its extension, so the logger is a plain dotted name that a
		// logging.level key can address: ch.fahsel.bestnode.client.process.output.stockfish, not stockfish.exe
		Logger conversation = LoggerFactory.getLogger(OUTPUT_LOGGER + Path.of(request.command().getFirst()).getFileName()
				.toString().replaceFirst("(?i)\\.(exe|cmd|bat|ps1|sh)$", ""));
		this.outputLine = line -> conversation.debug("{}", line);
		this.inputLine = line -> conversation.debug("> {}", line);
	}

	/** The output, line by line. Subscribing starts the process. Completes once it has exited. */
	@Override
	public Flux<String> output() {
		return Flux.defer(() -> subscribed.compareAndSet(false, true) ? Flux.using(this::startProcess, this::read, this::end)
				: Flux.error(new IllegalStateException("a process runs once: " + request)))
				.subscribeOn(scheduler);
	}

	/** The end of the process, available once {@link #output()} has been subscribed to. */
	@Override
	public Mono<ProcessResult> exit() {
		return outcome.asMono();
	}

	/** The process's id, once it has started. */
	@Override
	public Mono<Long> pid() {
		return pid.asMono();
	}

	@Override
	public synchronized void send(String line) {
		input.tryEmitNext(line + System.lineSeparator());
	}

	@Override
	public synchronized void closeInput() {
		input.tryEmitComplete();
	}

	private Process startProcess() throws IOException {
		ProcessBuilder builder = new ProcessBuilder(request.command()).redirectErrorStream(true);
		builder.environment().keySet().removeIf(withheld);
		builder.environment().putAll(request.environment());
		if (request.workingDirectory() != null) {
			builder.directory(request.workingDirectory().toFile());
		}
		LOG.info("Starting {}", request);
		try {
			Process started = builder.start();
			firstToGoWhenMemoryRunsOut(started);
			pid.tryEmitValue(started.pid());
			return started;
		}
		catch (IOException ex) {
			outcome.tryEmitError(ex);
			throw ex;
		}
	}

	/**
	 * Tells Linux to end this process before the client when memory runs out (F31, ADR 1009): in a container the
	 * engines and the client share one memory limit, and an engine with too large a hash table must not take the
	 * client, and with it every other game, along. Raising the score needs no privilege; where the file is not
	 * there (no Linux) or cannot be written, nothing changes.
	 */
	private void firstToGoWhenMemoryRunsOut(Process started) {
		Path score = Path.of("/proc", Long.toString(started.pid()), "oom_score_adj");
		if (!Files.isWritable(score)) {
			return;
		}
		try {
			Files.writeString(score, OOM_SCORE_FIRST);
		}
		catch (IOException | RuntimeException ex) {
			LOG.debug("The out-of-memory score of {} could not be raised", request, ex);
		}
	}

	/**
	 * The output, with the deadline and the writing of stdin as branches of the same stream: they end
	 * when the process exits, and a cancel or a failed read ends them too. The lines come last, since
	 * reading the pipe blocks the thread that subscribes to them.
	 */
	private Flux<String> read(Process process) {
		// a future of its own per branch, and not cancelled: a branch that ends first must not end the others' wait
		Mono<Process> exited = Mono.fromFuture(process::onExit, true);
		// the lines on a thread of their own: the read blocks the thread that subscribes to them, and
		// the merge can only complete once its subscription to every branch has returned
		return Flux.merge(deadline(process).takeUntilOther(exited).then(Mono.<String>empty()),
				writer(process).takeUntilOther(exited).then(Mono.<String>empty()),
				lines(process, exited).subscribeOn(pipes));
	}

	/** The end of a process that runs past its timeout; none for a process without one. */
	private Mono<Long> deadline(Process process) {
		if (request.timeout() == null) {
			return Mono.empty();
		}
		return Mono.delay(request.timeout()).doOnNext(ignored -> {
			timedOut.set(true);
			LOG.warn("{} ran past {}, ending it", request, request.timeout());
			endTree(process);
		});
	}

	/** What was sent, one line after the other, also what was sent before the process ran; then the end of stdin. */
	private Flux<Void> writer(Process process) {
		return input.asFlux()
				.concatMap(line -> Mono.<Void>fromRunnable(() -> write(process, line)).subscribeOn(scheduler))
				.concatWith(Mono.<Void>fromRunnable(() -> closeStdin(process)).subscribeOn(scheduler))
				.onErrorResume(ex -> {
					LOG.debug("stdin of {} ended", request, ex);
					return Mono.empty();
				});
	}

	/**
	 * The lines until the pipe ends, or until a moment after the process did: a process the child
	 * started detached, or one the kill after the deadline did not reach, may keep the pipe open
	 * after the exit, and the end must not wait for it. The exit is the end, the pipe is not; the
	 * thread reading the pipe stays blocked until whoever holds it lets go, and is a daemon.
	 */
	private Flux<String> lines(Process process, Mono<Process> exited) {
		BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), request.charset()));
		return Flux.fromStream(reader.lines())
				.map(request::mask)
				.doOnNext(this::remember)
				.takeUntilOther(exited.delayElement(PIPE_GRACE))
				// onExit completes on a JDK pool; continue on our own scheduler so callers' work does not run there
				.concatWith(Mono.fromFuture(process.onExit()).publishOn(scheduler).flatMap(this::finish));
	}

	private Mono<String> finish(Process process) {
		if (timedOut.get()) {
			ProcessTimeoutException timeout = new ProcessTimeoutException(request, tail());
			outcome.tryEmitError(timeout);
			return Mono.error(timeout);
		}
		int exitCode = process.exitValue();
		ProcessResult result = new ProcessResult(exitCode, tail());
		LOG.info("{} exited with {}", request, exitCode);
		if (exitCode == KILLED && Files.exists(Path.of("/proc/self/oom_score_adj"))) {
			// nobody here ended it: an end by the client goes through end(), which tells the outcome first
			LOG.warn("{} was killed from outside (SIGKILL), most likely by the system because memory ran out: lower the "
					+ "engine's Hash, the client's memory limit, or give the container more memory", request);
		}
		outcome.tryEmitValue(result);
		return Mono.empty();
	}

	/**
	 * The end of the stream, whatever ended it. A stream that ends without the exit having been told,
	 * cancelled or failed while reading, tells it here: also when the process is over already, as it is
	 * between its exit and the end of the pipe's grace, or {@link #exit()} would never end. After a result or a timeout this changes nothing, the first signal stays.
	 */
	private void end(Process process) {
		if (process.isAlive()) {
			LOG.info("Ending {} and its children", request);
			endTree(process);
		}
		outcome.tryEmitError(new CancellationException("cancelled: " + request));
	}

	/**
	 * Ends the process and everything it started, also what it starts while it is being ended. A process that
	 * has been ended has no children any more: they belong to the system then and cannot be found. So the
	 * descendants are ended in rounds while the process still runs, until a round finds none or the rounds run
	 * out, then the process itself, then once more whatever is still found below it. What each round finds is
	 * remembered, and their own descendants are ended too, also after the process is gone.
	 */
	static void endTree(Process process) {
		Set<ProcessHandle> seen = new LinkedHashSet<>();
		for (int round = 0; round < END_ROUNDS; round++) {
			List<ProcessHandle> found = process.descendants().toList();
			if (found.isEmpty()) {
				break;
			}
			found.forEach(child -> endWithDescendants(child, seen));
		}
		process.destroyForcibly();
		process.descendants().forEach(child -> endWithDescendants(child, seen));
		List.copyOf(seen).forEach(handle -> handle.descendants().forEach(child -> endWithDescendants(child, seen)));
	}

	private static void endWithDescendants(ProcessHandle handle, Set<ProcessHandle> seen) {
		seen.add(handle);
		List<ProcessHandle> below = handle.descendants().toList();
		handle.destroyForcibly();
		below.forEach(child -> {
			seen.add(child);
			child.destroyForcibly();
		});
	}

	private void write(Process process, String data) {
		try {
			OutputStream out = process.getOutputStream();
			out.write(data.getBytes(request.charset()));
			out.flush();
			inputLine.accept(request.mask(data.strip()));
		}
		catch (IOException ex) {
			LOG.debug("stdin of {} not written, the process is gone", request, ex);
		}
	}

	private void closeStdin(Process process) {
		try {
			process.getOutputStream().close();
		}
		catch (IOException ex) {
			LOG.debug("stdin of {} already closed", request, ex);
		}
	}

	private void remember(String line) {
		outputLine.accept(line);
		synchronized (tail) {
			if (tail.size() == TAIL_LINES) {
				tail.removeFirst();
			}
			tail.addLast(line);
		}
	}

	private List<String> tail() {
		synchronized (tail) {
			return List.copyOf(tail);
		}
	}
}
