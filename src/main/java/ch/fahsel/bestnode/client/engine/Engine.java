package ch.fahsel.bestnode.client.engine;

import ch.fahsel.bestnode.client.process.ProcessResult;
import ch.fahsel.bestnode.client.process.RunningProcess;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.SignalType;
import reactor.core.publisher.Sinks;

/**
 * The UCI conversation with one running engine.
 *
 * <p>Nothing runs until {@link #run()} is subscribed to: that starts the process and carries its output to
 * whoever waits for an answer. It completes when the process exits, and cancelling it ends the process and
 * its children. Every question ({@link #start}, {@link #newGame}, {@link #go}) is a {@code Mono} that sends
 * its lines once it listens for the answer, so no answer is missed, and fails with
 * {@link EngineExitedException} when the process ends first. Lines nobody waits for, such as {@code info},
 * are only logged by the process executor, at DEBUG.
 *
 * <p>Single use, like its process. It belongs to the subscription that made it.
 */
public final class Engine {

	private static final Logger LOG = LoggerFactory.getLogger(Engine.class);

	private final String name;

	private final RunningProcess process;

	private final EngineProperties.Uci limits;

	private final Sinks.Many<String> lines = Sinks.many().multicast().directBestEffort();

	/**
	 * @param name the configured name, for messages
	 * @param process the engine's process, not yet started
	 * @param limits how long answers may take
	 */
	public Engine(String name, RunningProcess process, EngineProperties.Uci limits) {
		this.name = name;
		this.process = process;
		this.limits = limits;
	}

	public String name() {
		return name;
	}

	/**
	 * Runs the process and hands its lines to the questions waiting for them. Completes when the process
	 * has exited; a question still waiting then fails with {@link EngineExitedException}.
	 */
	public Mono<Void> run() {
		// The questions learn of the end only after the end itself has gone downstream, so that a process that
		// cannot start fails run() with its own error first. A cancel tells them nothing: whoever cancels run()
		// cancels its questions too, and an error sent now would be dropped by them.
		return process.output()
			.doOnNext(line -> lines.tryEmitNext(line.strip()))
			.then()
			.doFinally(signal -> {
				if (signal != SignalType.CANCEL) {
					lines.tryEmitError(new EngineExitedException(name));
				}
			});
	}

	/**
	 * The handshake: {@code uci} up to {@code uciok}, then the wanted options, then {@code isready} up to
	 * {@code readyok}. Fails with an {@link EngineException} when an answer does not come within the handshake
	 * timeout or an option is unknown or does not take its value; nothing is sent for the options then.
	 */
	public Mono<EngineInfo> start(Map<String, String> options) {
		return start(info -> options);
	}

	/**
	 * The handshake, with options that depend on what the engine reported, such as {@code MultiPV} only when it
	 * has the option.
	 */
	public Mono<EngineInfo> start(Function<EngineInfo, Map<String, String>> options) {
		return ask(List.of("uci"), answers().takeUntil("uciok"::equals).collectList())
			.timeout(limits.handshakeTimeout(), Mono.error(() -> new EngineException(
					name + " did not answer uci with uciok within " + limits.handshakeTimeout())))
			.map(EngineInfo::parse)
			.doOnNext(info -> LOG.info("{} is {} by {}, {} options", name, info.name(), info.author(), info.options().size()))
			.flatMap(info -> Mono.fromCallable(() -> setOptions(info, options.apply(info)))
				.flatMap(commands -> {
					commands.forEach(this::send);
					commands.forEach(command -> LOG.info("{}: {}", name, command));
					return ready();
				})
				.thenReturn(info));
	}

	/** {@code ucinewgame}, then {@code isready} up to {@code readyok}. */
	public Mono<Void> newGame() {
		return Mono.fromRunnable(() -> send("ucinewgame")).then(ready());
	}

	/**
	 * Sends the position and {@code go}, and waits for {@code bestmove}. The time it took is measured from
	 * writing {@code go} to reading {@code bestmove}.
	 *
	 * @param position the {@code position} line, from {@link UciCommands#position}
	 * @param go the {@code go} line, from {@link UciCommands#go}
	 * @param limit how long to wait; fails with a {@link java.util.concurrent.TimeoutException} after it
	 */
	public Mono<BestMove> go(String position, String go, Duration limit) {
		return search(position, go, limit);
	}

	/**
	 * Sends the position and {@code go ponder}: the engine thinks on the opponent's time, until
	 * {@link #ponderhit} or {@link #stopPondering}. Nothing is waited for; its {@code info} comes in
	 * {@link #lines()}.
	 *
	 * @param position the {@code position} line with the ponder move, from {@link UciCommands#position}
	 * @param goPonder the {@code go ponder} line, from {@link UciCommands#goPonder}
	 */
	public void ponder(String position, String goPonder) {
		send(position);
		send(goPonder);
	}

	/**
	 * Sends {@code ponderhit}, so that the engine plays on in the position it ponders, and waits for
	 * {@code bestmove}. The time it took is measured from writing {@code ponderhit}.
	 *
	 * @param limit how long to wait; fails with a {@link java.util.concurrent.TimeoutException} after it
	 */
	public Mono<BestMove> ponderhit(Duration limit) {
		return search(null, "ponderhit", limit);
	}

	/**
	 * Sends {@code stop} to a pondering engine and waits for the {@code bestmove} that ends its search, which is
	 * dropped. Fails with an {@link EngineException} when it does not come within the quit timeout.
	 */
	public Mono<Void> stopPondering() {
		return ask(List.of("stop"), answers().filter(Engine::isBestMove).next())
			.timeout(limits.quitTimeout(), Mono.error(() -> new EngineException(
					name + " did not answer bestmove after stop within " + limits.quitTimeout())))
			.then();
	}

	/** Listens for {@code bestmove}, then sends the lines; the time is measured from writing {@code start}. */
	private Mono<BestMove> search(String position, String start, Duration limit) {
		return Mono.defer(() -> {
			AtomicLong sent = new AtomicLong();
			Mono<String> answer = answers().filter(Engine::isBestMove).next();
			return answer.mergeWith(Mono.fromRunnable(() -> {
				if (position != null) {
					send(position);
				}
				sent.set(System.nanoTime());
				send(start);
			})).next().map(line -> bestMove(line, Duration.ofNanos(System.nanoTime() - sent.get())));
		}).timeout(limit);
	}

	/** Every line the engine writes from now on, stripped; for {@code info} while it searches. Hot. */
	public Flux<String> lines() {
		return answers();
	}

	/** Sends {@code stop}: the engine ends its search and answers {@code bestmove}. */
	public void stop() {
		send("stop");
	}

	/** Sends {@code quit} and closes the engine's input. */
	public void quit() {
		send("quit");
		process.closeInput();
	}

	/** The engine process's id, once it has started (F22). */
	public Mono<Long> pid() {
		return process.pid();
	}

	/** The process's exit code once it has exited by itself; empty when it was ended or never started (F25). */
	public Mono<Integer> exitCode() {
		return process.exit().map(ProcessResult::exitCode).onErrorComplete();
	}

	/** Completes when the process has exited, however it ended. */
	public Mono<Void> exited() {
		return process.exit().then().onErrorComplete();
	}

	/**
	 * What the engine answered: the text after {@code bestmove}, not yet checked, and the time it took.
	 *
	 * @param move the move as the engine wrote it, empty if it wrote none
	 * @param took from writing {@code go} (or {@code ponderhit}) to reading {@code bestmove}
	 * @param ponder the reply the engine expects, as it wrote it after {@code ponder}, or {@code null}
	 */
	public record BestMove(String move, Duration took, String ponder) {

		public BestMove(String move, Duration took) {
			this(move, took, null);
		}
	}

	private Mono<Void> ready() {
		return ask(List.of("isready"), answers().filter("readyok"::equals).next())
			.timeout(limits.handshakeTimeout(), Mono.error(() -> new EngineException(
					name + " did not answer isready with readyok within " + limits.handshakeTimeout())))
			.then();
	}

	/** Listens for the answer first, then sends the lines, so that an answer cannot come before anyone listens. */
	private <T> Mono<T> ask(List<String> question, Mono<T> answer) {
		return answer.mergeWith(Mono.fromRunnable(() -> question.forEach(this::send))).next();
	}

	private Flux<String> answers() {
		return lines.asFlux();
	}

	private List<String> setOptions(EngineInfo info, Map<String, String> options) {
		try {
			return UciCommands.setOptions(info, options);
		}
		catch (IllegalArgumentException ex) {
			throw new EngineException(name + ": " + ex.getMessage(), ex);
		}
	}

	private void send(String line) {
		process.send(line);
	}

	private static boolean isBestMove(String line) {
		return line.equals("bestmove") || line.startsWith("bestmove ");
	}

	private static BestMove bestMove(String line, Duration took) {
		String[] tokens = line.split("\\s+");
		String ponder = tokens.length > 3 && tokens[2].equals("ponder") ? tokens[3] : null;
		return new BestMove(tokens.length > 1 ? tokens[1] : "", took, ponder);
	}
}
