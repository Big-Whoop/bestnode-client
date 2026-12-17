package ch.fahsel.bestnode.client.settings;

import ch.fahsel.bestnode.client.engine.EngineCatalog;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.FootprintProperties;
import ch.fahsel.bestnode.client.play.LimitsProperties;
import ch.fahsel.bestnode.client.play.MachineLimits;
import ch.fahsel.bestnode.client.reactive.LocalMachine;
import ch.fahsel.bestnode.protocol.Footprint;
import ch.fahsel.bestnode.protocol.Limits;
import ch.fahsel.bestnode.protocol.LimitsState;
import ch.fahsel.bestnode.protocol.Lowering;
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

	/** The limits in force on the server the client is connected to, as it last said (F44); empty while offline. */
	private final AtomicReference<Optional<InForce>> inForce = new AtomicReference<>(Optional.empty());

	/**
	 * The limits of a change sent to the server and not answered yet (F44): the server may assign the games a raise
	 * makes room for before its answer arrives, so the guard admits up to them meanwhile.
	 */
	private final AtomicReference<Optional<Limits>> asked = new AtomicReference<>(Optional.empty());

	/** The stamps of the engines' command files, by engine, as last checked (F22). */
	private final Map<String, String> binaries = new ConcurrentHashMap<>();

	/**
	 * @throws IllegalArgumentException naming the property when a limit exceeds the machine (F22), so that the client
	 *         does not start
	 */
	public Settings(SettingsProperties properties, EngineProperties engines, LimitsProperties limits,
			ServersProperties servers, StartProperties start, TrayProperties tray, ServerLimitsProperties serverLimits,
			LanguageProperties language, LocalMachine machine, HardwareSource hardware, Environment environment) {
		this.file = properties.settingsFile().toAbsolutePath().normalize();
		this.uci = engines.uci();
		this.machine = machine;
		this.hardware = hardware;
		warnAboutLegacy(environment, engines.engines().size());
		ClientSettings initial = new ClientSettings(engines.engines(), limits, servers.servers(), start.connectAtStart(),
				tray.enabled(), serverLimits, language.language());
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

	/**
	 * The limits the guard checks every assign against (F22): while connected those in force on the server, which
	 * during a lowering after the running tournaments are still the limits before it (F44); else those set.
	 */
	@Override
	public Limits limits() {
		Optional<InForce> live = inForce.get();
		if (live.isEmpty()) {
			return configuredLimits();
		}
		Limits limits = live.get().current();
		Lowering lowering = live.get().lowering();
		if (lowering != null && lowering.when() == Lowering.When.AFTER_GAMES) {
			// the running games exceed the new limits by design until they end; the server starts none beyond them
			Optional<ServerLimitsProperties.ServerLimits> before = current().serverLimits()
				.of(live.get().server())
				.filter(known -> known.lowering() != null);
			if (before.isPresent()) {
				limits = atLeast(limits, before.get().limits(limits.autoJoinPick()));
			}
		}
		Optional<Limits> change = asked.get();
		return change.isPresent() ? atLeast(limits, change.get()) : limits;
	}

	/**
	 * Lets the guard admit up to these limits while the server has not answered the change that asks for them (F44).
	 */
	public <T> Mono<T> asking(Limits limits, Mono<T> change) {
		return Mono.defer(() -> {
			asked.set(Optional.of(limits));
			return change.doFinally(signal -> asked.set(Optional.empty()));
		});
	}

	/** The larger of both in threads, memory and the auto-join share. */
	private static Limits atLeast(Limits limits, Limits other) {
		return new Limits(Math.max(limits.threads(), other.threads()), Math.max(limits.memoryMb(), other.memoryMb()),
				Math.max(limits.autoJoinPercent(), other.autoJoinPercent()), limits.autoJoinPick());
	}

	/** The limits as set, automatic values resolved on this machine. */
	public Limits configuredLimits() {
		Hardware known = hardware.hardware();
		return current().limits().limits(known.cores(), known.memoryMb());
	}

	/**
	 * These limits as set, automatic values resolved on this machine (F44).
	 *
	 * @throws IllegalArgumentException naming the property when they exceed the machine
	 */
	public Limits resolved(LimitsProperties limits) {
		checkLimits(current().withLimits(limits), hardware.hardware(), container);
		Hardware known = hardware.hardware();
		return limits.limits(known.cores(), known.memoryMb());
	}

	/**
	 * The limits as set that give these on this machine (F44), automatic where the automatic value is the same, with
	 * the number of announced engines and the pick as set now.
	 */
	public LimitsProperties settable(Limits limits) {
		Hardware known = hardware.hardware();
		LimitsProperties automatic = LimitsProperties.automatic();
		LimitsProperties now = current().limits();
		double memoryGb = Math.round(limits.memoryMb() / 1024.0 * 10) / 10.0;
		return new LimitsProperties(now.announced(),
				automatic.threads(known.cores()) == limits.threads() ? null : limits.threads(),
				automatic.memoryMb(known.memoryMb()) == limits.memoryMb() ? null : memoryGb,
				automatic.percent() == limits.autoJoinPercent() ? null : limits.autoJoinPercent(), now.autoJoinPick());
	}

	/** The limits in force on the server the client is connected to, and a pending lowering there (F44). */
	public Optional<InForce> inForce() {
		return inForce.get();
	}

	/**
	 * What the client announces to this server with its engines (F44): the limits set; but when they are lower than
	 * those in force there before, those as current and the ones set as a lowering, the one pending or else after the
	 * running tournaments, so that limits lowered offline cost nothing.
	 */
	public Announcement announcement(String server) {
		Limits configured = configuredLimits();
		Optional<ServerLimitsProperties.ServerLimits> known = current().serverLimits().of(server);
		if (known.isEmpty()) {
			return new Announcement(configured, null);
		}
		Limits before = known.get().limits(configured.autoJoinPick());
		if (!lowers(before, configured)) {
			return new Announcement(configured, null);
		}
		return new Announcement(before,
				new Lowering(configured, known.get().when().orElse(Lowering.When.AFTER_TOURNAMENTS)));
	}

	/** Whether {@code to} is lower than {@code from} in threads, memory or the auto-join share. */
	public static boolean lowers(Limits from, Limits to) {
		return to.threads() < from.threads() || to.memoryMb() < from.memoryMb()
				|| to.autoJoined().threads() < from.autoJoined().threads()
				|| to.autoJoined().memoryMb() < from.autoJoined().memoryMb();
	}

	/**
	 * The client signed in to this server and announced these limits (F44); remembered for the server unless a
	 * lowering is pending, whose limits before it stay.
	 *
	 * @param changeable whether the server takes changes of the limits while connected (protocol 0.17)
	 */
	public Mono<Void> connected(String server, Announcement announced, boolean changeable) {
		return Mono.defer(() -> {
			synchronized (this) {
				inForce.set(Optional.of(new InForce(server, announced.limits(), announced.lowering(), changeable)));
				changes.tryEmitNext(current.get());
			}
			if (announced.lowering() != null) {
				return Mono.empty();
			}
			return remember(ServerLimitsProperties.ServerLimits.inForce(server, announced.limits()));
		});
	}

	/**
	 * The server said which limits are in force and which lowering is pending (F44): the guard uses them, and they
	 * are remembered for the server. A lowering that just began is remembered with the limits before it.
	 */
	public Mono<Void> inForce(String server, LimitsState state) {
		return Mono.defer(() -> {
			Limits before;
			synchronized (this) {
				Optional<InForce> was = inForce.get().filter(live -> live.server().equals(server));
				if (was.isEmpty() || state.current() == null) {
					return Mono.empty();
				}
				before = was.get().current();
				inForce.set(Optional.of(new InForce(server, state.current(), state.lowering(), was.get().changeable())));
				changes.tryEmitNext(current.get());
			}
			if (state.lowering() == null) {
				return remember(ServerLimitsProperties.ServerLimits.inForce(server, state.current()));
			}
			Limits from = current().serverLimits()
				.of(server)
				.filter(known -> known.lowering() != null)
				.map(known -> known.limits(before.autoJoinPick()))
				.orElse(before);
			return remember(ServerLimitsProperties.ServerLimits.lowering(server, from, state.lowering()));
		});
	}

	/** The connection to this server ended: the limits set apply again (F44). */
	public void disconnected(String server) {
		synchronized (this) {
			if (inForce.get().filter(live -> live.server().equals(server)).isPresent()) {
				inForce.set(Optional.empty());
				changes.tryEmitNext(current.get());
			}
		}
	}

	/** Remembers the limits for their server, writing the settings file only when they changed. */
	private Mono<Void> remember(ServerLimitsProperties.ServerLimits limits) {
		if (current().serverLimits().of(limits.server()).filter(limits::equals).isPresent()) {
			return Mono.empty();
		}
		return update(settings -> settings.withServerLimits(settings.serverLimits().with(limits))).then();
	}

	/**
	 * The limits a client announces with its engines (F44).
	 *
	 * @param limits the limits in force from the start
	 * @param lowering the lowering pending, or {@code null}
	 */
	public record Announcement(Limits limits, Lowering lowering) {
	}

	/**
	 * The limits in force on a server while connected to it (F44).
	 *
	 * @param server the server's id
	 * @param current the limits in force
	 * @param lowering the lowering pending, or {@code null}
	 * @param changeable whether the server takes changes of the limits while connected (protocol 0.17)
	 */
	public record InForce(String server, Limits current, Lowering lowering, boolean changeable) {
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
