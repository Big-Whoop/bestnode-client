package ch.fahsel.bestnode.client.engine;

import ch.fahsel.bestnode.client.process.RunningProcess;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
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
		return process.output()
			.doOnNext(line -> lines.tryEmitNext(line.strip()))
			.doOnComplete(() -> lines.tryEmitError(new EngineExitedException(name)))
			.doOnError(ex -> lines.tryEmitError(new EngineExitedException(name)))
			.then();
	}

	/**
	 * The handshake: {@code uci} up to {@code uciok}, then the wanted options, then {@code isready} up to
	 * {@code readyok}. Fails with an {@link EngineException} when an answer does not come within the handshake
	 * timeout or an option is unknown or does not take its value; nothing is sent for the options then.
	 */
	public Mono<EngineInfo> start(Map<String, String> options) {
		return ask(List.of("uci"), answers().takeUntil("uciok"::equals).collectList())
			.timeout(limits.handshakeTimeout(), Mono.error(() -> new EngineException(
					name + " did not answer uci with uciok within " + limits.handshakeTimeout())))
			.map(EngineInfo::parse)
			.doOnNext(info -> LOG.info("{} is {} by {}, {} options", name, info.name(), info.author(), info.options().size()))
			.flatMap(info -> Mono.fromCallable(() -> setOptions(info, options))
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
		return Mono.defer(() -> {
			AtomicLong sent = new AtomicLong();
			Mono<String> answer = answers().filter(line -> line.equals("bestmove") || line.startsWith("bestmove "))
				.next();
			return answer.mergeWith(Mono.fromRunnable(() -> {
				send(position);
				sent.set(System.nanoTime());
				send(go);
			})).next().map(line -> new BestMove(move(line), Duration.ofNanos(System.nanoTime() - sent.get())));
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

	/** Completes when the process has exited, however it ended. */
	public Mono<Void> exited() {
		return process.exit().then().onErrorComplete();
	}

	/**
	 * What the engine answered: the text after {@code bestmove}, not yet checked, and the time it took.
	 *
	 * @param move the move as the engine wrote it, empty if it wrote none
	 * @param took from writing {@code go} to reading {@code bestmove}
	 */
	public record BestMove(String move, Duration took) {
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

	private static String move(String line) {
		String[] tokens = line.split("\\s+");
		return tokens.length > 1 ? tokens[1] : "";
	}
}
