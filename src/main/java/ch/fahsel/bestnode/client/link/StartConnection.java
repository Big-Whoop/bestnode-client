package ch.fahsel.bestnode.client.link;

import ch.fahsel.bestnode.client.settings.Measurements;
import ch.fahsel.bestnode.client.settings.Settings;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Connects to the server of {@code bestnode.connect-at-start} once after start (F25), as if Connect had been pressed:
 * after the engines asked to be measured are measured, as Connect waits for them (F22). A refusal leaves the client
 * offline with the reason, as it does for Connect; without the setting the client starts offline (F10).
 */
@Component
public class StartConnection implements SmartLifecycle {

	private static final Logger LOG = LoggerFactory.getLogger(StartConnection.class);

	private final Settings settings;

	private final Measurements measurements;

	private final Connections connections;

	private volatile Disposable running;

	private volatile boolean started;

	public StartConnection(Settings settings, Measurements measurements, Connections connections) {
		this.settings = settings;
		this.measurements = measurements;
		this.connections = connections;
	}

	@Override
	public void start() {
		started = true;
		String id = settings.current().connectAtStart();
		if (id == null) {
			return;
		}
		running = Flux.concat(Mono.just(Instant.EPOCH), measurements.changes())
			.filter(tick -> !measurements.measuring())
			.next()
			.doOnNext(tick -> {
				LOG.info("Connecting to {}, as bestnode.connect-at-start says", id);
				connections.connect(id);
			})
			.subscribe(ignored -> {
			}, error -> LOG.warn("Connecting to {} at start failed: {}", id, error.getMessage()));
	}

	@Override
	public void stop() {
		started = false;
		Disposable subscription = running;
		if (subscription != null) {
			subscription.dispose();
		}
		running = null;
	}

	@Override
	public boolean isRunning() {
		return started;
	}
}
