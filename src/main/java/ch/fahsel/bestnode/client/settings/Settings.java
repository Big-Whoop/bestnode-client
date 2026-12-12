package ch.fahsel.bestnode.client.settings;

import ch.fahsel.bestnode.client.engine.EngineCatalog;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.play.LimitsProperties;
import ch.fahsel.bestnode.client.play.MachineLimits;
import ch.fahsel.bestnode.client.reactive.LocalMachine;
import ch.fahsel.bestnode.protocol.Limits;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

	private final AtomicReference<ClientSettings> current;

	private final Sinks.Many<ClientSettings> changes = Sinks.many().replay().latest();

	public Settings(SettingsProperties properties, EngineProperties engines, LimitsProperties limits,
			ServersProperties servers, LocalMachine machine) {
		this.file = properties.settingsFile().toAbsolutePath().normalize();
		this.uci = engines.uci();
		this.machine = machine;
		ClientSettings initial = new ClientSettings(engines.engines(), limits, servers.servers());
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
		return current().limits().limits();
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
