package ch.fahsel.bestnode.client.ui;

import ch.fahsel.bestnode.client.ApplicationExit;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Sinks;

/**
 * Quit client in the web UI (F25): ends the client a moment after it was asked, so that the answer still reaches
 * the browser. The shutdown closes the context, which quits the engines and disconnects as Disconnect does.
 */
@Component
class Quit implements SmartLifecycle {

	private static final Logger LOG = LoggerFactory.getLogger(Quit.class);

	/** Time for the answer to reach the browser. */
	private static final Duration GRACE = Duration.ofMillis(300);

	private final ApplicationExit exit;

	private final Sinks.Many<Boolean> asked = Sinks.many().unicast().onBackpressureBuffer();

	private volatile Disposable running;

	Quit(ApplicationExit exit) {
		this.exit = exit;
	}

	/** Ends the client shortly. */
	void ask() {
		synchronized (asked) {
			asked.tryEmitNext(true);
		}
	}

	@Override
	public void start() {
		running = asked.asFlux().next().delayElement(GRACE).subscribe(quit -> {
			LOG.info("Quit client was pressed in the web UI");
			exit.exit(0);
		}, error -> LOG.error("Quitting failed: {}", error.getMessage(), error));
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
}
