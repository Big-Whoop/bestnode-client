package ch.fahsel.bestnode.client.settings;

import ch.fahsel.bestnode.client.engine.EngineException;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.FootprintProperties;
import ch.fahsel.bestnode.client.play.Games;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * Measures the engines' footprints (F22, ADR 0035 of bestnode-server): one engine after another, never two at once,
 * each stored with the engine in the settings file. A measurement that fails keeps the engine unmeasured and marks it
 * with the reason until it is measured again. An engine whose footprint is current (same command, arguments, folder,
 * options and command file as when it was measured) keeps it and is not measured again, unless asked for explicitly.
 * Engines are measured when one is added or enabled and when its command or options change, and all of them on
 * request; the client starts no engine by itself at start, and saving the Play tab measures nothing.
 * Also checks the engines' command files after every change of the
 * settings, so that a footprint of a changed file counts as stale.
 */
@Component
public class Measurements implements SmartLifecycle {

	private static final Logger LOG = LoggerFactory.getLogger(Measurements.class);

	private final Settings settings;

	private final Games games;

	private final Clock clock;

	private final Sinks.Many<Request> requests = Sinks.many().unicast().onBackpressureBuffer();

	private final Sinks.Many<Instant> changed = Sinks.many().multicast().directBestEffort();

	/** Why the engine's last measurement failed, by engine. */
	private final Map<String, String> failures = new ConcurrentHashMap<>();

	/** The measurement that runs, {@code null} while none does. */
	private final AtomicReference<Progress> progress = new AtomicReference<>();

	/** The measurements asked for that have not ended. */
	private final AtomicInteger pending = new AtomicInteger();

	private volatile Disposable running;

	public Measurements(Settings settings, Games games) {
		this.settings = settings;
		this.games = games;
		this.clock = Clock.systemUTC();
	}

	/**
	 * Measures those of the engines whose footprint is stale or missing, one after another, after those asked for
	 * before; the measurement runs on after this returns.
	 */
	public void measure(List<String> engines) {
		ask(engines, false);
	}

	/** Measures the engines again even where their footprint is current, one after another. */
	public void measureAgain(List<String> engines) {
		ask(engines, true);
	}

	/** Measures every enabled engine again, in the configured order, even where its footprint is current. */
	public void measureEnabledAgain() {
		measureAgain(enabled());
	}

	private List<String> enabled() {
		return settings.current()
			.engines()
			.stream()
			.filter(EngineProperties.Engine::enabled)
			.map(EngineProperties.Engine::name)
			.toList();
	}

	private void ask(List<String> engines, boolean again) {
		if (engines.isEmpty()) {
			return;
		}
		ask(new Request(List.copyOf(engines), again, null));
	}

	/**
	 * Measures one engine after those asked for before, also when its footprint is current, and tells how it ended: fails
	 * with the measurement's own error, an {@link ch.fahsel.bestnode.client.engine.EngineExitedException} with the
	 * exit code among them (F25).
	 */
	public Mono<Void> measureNow(String engine) {
		return Mono.defer(() -> {
			Sinks.One<Void> done = Sinks.one();
			ask(new Request(List.of(engine), true, done));
			return done.asMono();
		});
	}

	private void ask(Request request) {
		pending.incrementAndGet();
		synchronized (requests) {
			requests.tryEmitNext(request);
		}
	}

	/** The measurement that runs, {@code null} while none does. */
	public Progress progress() {
		return progress.get();
	}

	/** Whether a measurement runs or is asked for. */
	public boolean measuring() {
		return pending.get() > 0;
	}

	/** Where the engine's footprint stands, as the web UI shows it. */
	public FootprintView view(EngineProperties.Engine engine) {
		FootprintProperties footprint = engine.footprint();
		Progress now = progress.get();
		if (now != null && now.engine().equals(engine.name())) {
			return FootprintView.of(FootprintView.State.MEASURING, footprint, null);
		}
		String failure = failures.get(engine.name());
		if (failure != null) {
			return FootprintView.of(FootprintView.State.FAILED, null, failure);
		}
		if (footprint == null) {
			return FootprintView.of(FootprintView.State.MISSING, null, null);
		}
		return FootprintView.of(settings.measured(engine) ? FootprintView.State.MEASURED : FootprintView.State.STALE,
				footprint, null);
	}

	/** A tick whenever a measurement starts, ends, or the command files were checked. */
	public Flux<Instant> changes() {
		return changed.asFlux();
	}

	@Override
	public void start() {
		Flux<Void> measuring = requests.asFlux().concatMap(this::measureAll);
		Flux<Void> checking = settings.changes()
			.concatMap(ignored -> settings.checkBinaries()
				.doOnSuccess(done -> changed())
				.onErrorResume(error -> {
					LOG.warn("The engines' files could not be checked: {}", error.toString());
					return Mono.empty();
				}));
		running = Flux.merge(measuring, checking)
			.subscribe(ignored -> {
			}, error -> LOG.error("Measuring the engines failed: {}", error.getMessage(), error));
	}

	@Override
	public void stop() {
		Disposable subscription = running;
		if (subscription != null) {
			subscription.dispose();
		}
		running = null;
	}

	@Override
	public boolean isRunning() {
		return running != null;
	}

	@Override
	public int getPhase() {
		// after the settings and the hardware, before the web UI
		return Integer.MIN_VALUE + 2000;
	}

	private Mono<Void> measureAll(Request request) {
		return Flux.fromIterable(request.engines())
			.concatMap(name -> due(name, request.again()))
			.collectList()
			.flatMapMany(engines -> Flux.range(0, engines.size())
				.concatMap(index -> measureOne(engines.get(index), index + 1, engines.size(), request.done())))
			.onErrorResume(error -> {
				LOG.error("Measuring the engines failed: {}", error.getMessage(), error);
				return Mono.empty();
			})
			.then()
			.doFinally(signal -> {
				if (request.done() != null) {
					// does nothing when it was told already
					request.done()
						.tryEmitError(new EngineException("the measurement of " + request.engines() + " ended without a result"));
				}
				progress.set(null);
				pending.decrementAndGet();
				changed();
			});
	}

	/**
	 * The engine's name if it is to be measured: always when asked again, otherwise only when its footprint is missing,
	 * failed or no longer fits its configuration or its command's file as it is now.
	 */
	private Mono<String> due(String name, boolean again) {
		return Mono.defer(() -> {
			EngineProperties.Engine engine = settings.current().engine(name).orElse(null);
			if (engine == null) {
				return Mono.empty();
			}
			if (again || engine.footprint() == null || failures.containsKey(name)) {
				return Mono.just(name);
			}
			return settings.checkBinary(engine)
				.map(binary -> engine.footprint().currentFor(engine, binary))
				.onErrorReturn(false)
				.defaultIfEmpty(false)
				.flatMap(current -> {
					if (current) {
						LOG.info("{} is unchanged since it was measured; it keeps its footprint", name);
						return Mono.empty();
					}
					return Mono.just(name);
				});
		});
	}

	private Mono<Void> measureOne(String name, int number, int total, Sinks.One<Void> done) {
		return Mono.defer(() -> {
			EngineProperties.Engine engine = settings.current().engine(name).orElse(null);
			if (engine == null) {
				if (done != null) {
					done.tryEmitError(new SettingsNotFoundException("client.noEngine", "name", name));
				}
				return Mono.empty();
			}
			String setup = FootprintProperties.setup(engine);
			progress.set(new Progress(name, number, total));
			failures.remove(name);
			changed();
			LOG.info("Measuring {} ({} of {})", name, number, total);
			return settings.checkBinary(engine)
				.flatMap(binary -> games.measure(name).flatMap(measured -> {
					LOG.info("{} uses {} threads and {} MB{}", name, measured.threads(), measured.memoryMb(),
							measured.estimated() ? " (memory estimated)" : "");
					return settings.update(current -> current.withEngine(name,
							configured -> configured.withFootprint(new FootprintProperties(measured.threads(),
									measured.memoryMb(), clock.instant(), measured.estimated(), binary, setup))));
				}))
				.then()
				.doOnSuccess(measured -> {
					if (done != null) {
						done.tryEmitEmpty();
					}
				})
				.onErrorResume(error -> {
					LOG.warn("Measuring {} failed: {}", name, error.getMessage());
					failures.put(name, error.getMessage());
					if (done != null) {
						done.tryEmitError(error);
					}
					return settings.update(current -> current.withEngine(name, configured -> configured.withFootprint(null)))
						.then()
						.onErrorResume(gone -> Mono.empty());
				});
		});
	}

	private void changed() {
		changed.tryEmitNext(clock.instant());
	}

	/**
	 * Engines to measure, one after another.
	 *
	 * @param engines the engines
	 * @param again whether also those whose footprint is current
	 * @param done told how the measurement of the one engine ended, {@code null} when nobody waits for it
	 */
	private record Request(List<String> engines, boolean again, Sinks.One<Void> done) {
	}

	/**
	 * The measurement that runs.
	 *
	 * @param engine the engine being measured
	 * @param number its number among those measured, from 1
	 * @param total how many are measured
	 */
	public record Progress(String engine, int number, int total) {
	}

	/**
	 * Where an engine's footprint stands.
	 *
	 * @param state measured, measuring, stale (measured for another configuration or file), missing or failed
	 * @param threads the measured threads, {@code null} without a footprint
	 * @param memoryMb the measured memory, {@code null} without a footprint
	 * @param measuredAt when it was measured
	 * @param estimated whether the memory is estimated from {@code Hash}
	 * @param failure why the last measurement failed
	 */
	public record FootprintView(State state, Integer threads, Long memoryMb, Instant measuredAt, boolean estimated,
			String failure) {

		static FootprintView of(State state, FootprintProperties footprint, String failure) {
			return footprint == null ? new FootprintView(state, null, null, null, false, failure)
					: new FootprintView(state, footprint.threads(), footprint.memoryMb(), footprint.measuredAt(),
							footprint.estimated(), failure);
		}

		/** The states, written in lower case in JSON. */
		public enum State {

			@JsonProperty("measured")
			MEASURED,

			@JsonProperty("measuring")
			MEASURING,

			@JsonProperty("stale")
			STALE,

			@JsonProperty("missing")
			MISSING,

			@JsonProperty("failed")
			FAILED
		}
	}
}
