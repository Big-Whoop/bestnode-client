package ch.fahsel.bestnode.client.settings;

import ch.fahsel.bestnode.client.engine.EngineCatalog;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.FootprintProperties;
import ch.fahsel.bestnode.client.play.LimitsProperties;
import ch.fahsel.bestnode.client.play.MachineLimits;
import ch.fahsel.bestnode.client.reactive.LocalMachine;
import ch.fahsel.bestnode.protocol.Footprint;
import ch.fahsel.bestnode.protocol.Limits;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * The client's current settings. They start as the configuration read at startup, which includes the settings
 * file, and change when the web UI saves; every change is checked, takes effect at once and is written to the
 * settings file. The rest of the client asks for them each time it needs them.
 */
@Component
public class Settings implements EngineCatalog, MachineLimits {

	private static final Logger LOG = LoggerFactory.getLogger(Settings.class);

	private final Path file;

	private final EngineProperties.Uci uci;

	private final LocalMachine machine;

	private final HardwareSource hardware;

	private final boolean container;

	private final AtomicReference<ClientSettings> current;

	private final Sinks.Many<ClientSettings> changes = Sinks.many().replay().latest();

	/** The stamps of the engines' command files, by engine, as last checked (F22). */
	private final Map<String, String> binaries = new ConcurrentHashMap<>();

	/**
	 * @throws IllegalArgumentException naming the property when a limit exceeds the machine (F22), so that the client
	 *         does not start
	 */
	public Settings(SettingsProperties properties, EngineProperties engines, LimitsProperties limits,
			ServersProperties servers, StartProperties start, TrayProperties tray, LocalMachine machine, HardwareSource hardware,
			Environment environment) {
		this.file = properties.settingsFile().toAbsolutePath().normalize();
		this.uci = engines.uci();
		this.machine = machine;
		this.hardware = hardware;
		warnAboutLegacy(environment, engines.engines().size());
		ClientSettings initial = new ClientSettings(engines.engines(), limits, servers.servers(), start.connectAtStart(),
				tray.enabled());
		this.container = start.container();
		checkLimits(initial, hardware.hardware(), container);
		this.current = new AtomicReference<>(initial);
		changes.tryEmitNext(initial);
	}

	/** The settings file. */
	public Path file() {
		return file;
	}

	public ClientSettings current() {
		return current.get();
	}

	@Override
	public EngineProperties engines() {
		return new EngineProperties(current().engines(), uci);
	}

	@Override
	public Limits limits() {
		Hardware known = hardware.hardware();
		return current().limits().limits(known.cores(), known.memoryMb());
	}

	@Override
	public Optional<Footprint> footprint(String engine) {
		return current().engine(engine).filter(this::measured).map(configured -> configured.footprint().footprint());
	}

	/**
	 * Whether the engine's footprint was measured for its configuration as it is now and its command's file as last
	 * checked; before the first check the file counts as unchanged.
	 */
	public boolean measured(EngineProperties.Engine engine) {
		FootprintProperties footprint = engine.footprint();
		return footprint != null
				&& footprint.currentFor(engine, binaries.getOrDefault(engine.name(), footprint.binary()));
	}

	/** The stamp of the engine's command file as last checked, {@code null} before. */
	public String binary(EngineProperties.Engine engine) {
		return binaries.get(engine.name());
	}

	/** Checks the command files of all engines again; completes once their stamps are known (F22). */
	public Mono<Void> checkBinaries() {
		return Flux.fromStream(() -> current().engines().stream()).concatMap(this::checkBinary).then();
	}

	/** The stamp of the engine's command file now; remembered. */
	public Mono<String> checkBinary(EngineProperties.Engine engine) {
		return machine.stamp(engine.command(), engine.workingDirectory())
			.doOnNext(stamp -> binaries.put(engine.name(), stamp));
	}

	/** Whether the client runs in a container (F31). */
	public boolean container() {
		return container;
	}

	/** The machine's cores, threads and memory (F20). */
	public Hardware hardware() {
		return hardware.hardware();
	}

	/** The machine's processor and system (F25). */
	public Processor processor() {
		return hardware.processor();
	}

	/**
	 * Refuses limits beyond the machine (F22): more threads than its logical CPUs, more memory than it has (where
	 * that is known). In a container the machine is what the container may use (F31).
	 *
	 * @throws IllegalArgumentException naming the property
	 */
	static void checkLimits(ClientSettings settings, Hardware machine, boolean container) {
		LimitsProperties limits = settings.limits();
		String memory = String.format(Locale.ROOT, "%.1f", machine.memoryMb() / 1024.0);
		boolean threads = limits.threads() != null && limits.threads() > machine.logicalCpus();
		boolean memoryGb = limits.memoryGb() != null && machine.memoryMb() > 0
				&& Math.round(limits.memoryGb() * 1024) > machine.memoryMb();
		if (container && (threads || memoryGb)) {
			throw new IllegalArgumentException("The container allows " + machine.logicalCpus() + " CPUs"
					+ (machine.memoryMb() > 0 ? " and " + memory + " GB" : "") + "; bestnode.limits."
					+ (threads ? "threads: " + limits.threads() : "memory-gb: " + limits.memoryGb()));
		}
		if (threads) {
			throw new IllegalArgumentException("bestnode.limits.threads must be at most this machine's "
					+ machine.logicalCpus() + " threads: " + limits.threads());
		}
		if (memoryGb) {
			throw new IllegalArgumentException("bestnode.limits.memory-gb must be at most this machine's " + memory
					+ " GB: " + limits.memoryGb());
		}
	}

	/** Settings of F09 and F20 that F22 replaced are read once and ignored, with a warning naming them. */
	private static void warnAboutLegacy(Environment environment, int engines) {
		List<String> ignored = new ArrayList<>();
		for (String key : List.of("bestnode.limits.loaded", "bestnode.limits.busy")) {
			if (environment.containsProperty(key)) {
				ignored.add(key);
			}
		}
		for (int i = 0; i < engines; i++) {
			for (String key : List.of("bestnode.engines[" + i + "].parallel",
					"bestnode.engines[" + i + "].auto-join.max-tournaments")) {
				if (environment.containsProperty(key)) {
					ignored.add(key);
				}
			}
		}
		if (!ignored.isEmpty()) {
			LOG.warn("Ignoring {}: the hard limits bestnode.limits.threads, memory-gb and auto-join-percent replace them"
					+ " (F22); they are dropped from the settings file at the next save", ignored);
		}
	}

	/** The current settings, then every change. */
	public Flux<ClientSettings> changes() {
		return changes.asFlux();
	}

	/**
	 * Applies the change and writes the settings file. Fails with an {@link IllegalArgumentException} naming the
	 * property when the changed settings break a rule, a {@link SettingsNotFoundException} or a
	 * {@link SettingsConflictException}; then nothing changes. When the file cannot be written, the change is
	 * taken back unless a later change came first (whose write then carries both).
	 */
	public Mono<ClientSettings> update(UnaryOperator<ClientSettings> change) {
		return Mono.defer(() -> {
			ClientSettings before;
			ClientSettings changed;
			synchronized (this) {
				before = current.get();
				changed = change.apply(before);
				checkLimits(changed, hardware.hardware(), container);
				current.set(changed);
				changes.tryEmitNext(changed);
			}
			return machine.replace(file, () -> SettingsYaml.write(current.get()))
				.doOnNext(written -> LOG.debug("Settings written to {}", written))
				.doOnError(error -> takeBack(changed, before))
				.thenReturn(changed);
		});
	}

	private synchronized void takeBack(ClientSettings changed, ClientSettings before) {
		if (current.compareAndSet(changed, before)) {
			LOG.warn("The settings could not be written to {}; the change is taken back", file);
			changes.tryEmitNext(before);
		}
	}
}
