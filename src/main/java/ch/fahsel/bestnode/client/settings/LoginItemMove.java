package ch.fahsel.bestnode.client.settings;

import ch.fahsel.bestnode.client.reactive.LocalMachine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;

/**
 * Keeps start at login (F25) working when the installation moved: once at start, a login entry that names a program
 * which is gone is pointed at this client's launcher. Earlier installers were named with a space
 * ({@code BestNode Client}); their entries name a folder an update to {@code BestNode-Client} removed.
 */
@Component
public class LoginItemMove implements SmartLifecycle {

	private static final Logger LOG = LoggerFactory.getLogger(LoginItemMove.class);

	private final LocalMachine machine;

	private volatile Disposable moving;

	private volatile boolean started;

	public LoginItemMove(LocalMachine machine) {
		this.machine = machine;
	}

	@Override
	public void start() {
		started = true;
		moving = machine.moveLoginItem()
			.subscribe(moved -> { }, error -> LOG.warn("The login entry could not be checked: {}", error.toString()));
	}

	@Override
	public void stop() {
		started = false;
		Disposable subscription = moving;
		if (subscription != null) {
			subscription.dispose();
		}
	}

	@Override
	public boolean isRunning() {
		return started;
	}
}
