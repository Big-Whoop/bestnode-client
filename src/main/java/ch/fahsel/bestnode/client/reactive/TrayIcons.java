package ch.fahsel.bestnode.client.reactive;

import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

/**
 * The client's icon in the tray (Windows), the panel (Linux) or the menu bar (macOS), F29: through Java's {@code
 * SystemTray} on Windows and macOS, as a StatusNotifierItem on the session D-Bus on Linux, where AWT's tray works
 * neither on Wayland nor in the AppImage everywhere (ADR 1008).
 */
@Component
public final class TrayIcons implements AutoCloseable {

	private static final Logger LOG = LoggerFactory.getLogger(TrayIcons.class);

	private final String system = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);

	private final AwtTray awt = new AwtTray();

	private final StatusNotifier statusNotifier = new StatusNotifier(StatusNotifier::sessionBus,
			"org.kde.StatusNotifierItem-" + ProcessHandle.current().pid() + "-1");

	/**
	 * Shows the icon while subscribed, as each view says; emits the id of each menu item clicked, and of the primary
	 * item when the icon itself is clicked. Where no icon can be shown it logs why and completes.
	 */
	public Flux<String> show(Flux<TrayView> views) {
		if (system.startsWith("linux")) {
			return statusNotifier.show(views);
		}
		if (system.startsWith("windows")) {
			return awt.show(views, false);
		}
		if (system.startsWith("mac")) {
			return awt.show(views, true);
		}
		return Flux.defer(() -> {
			LOG.info("No tray icon: {} is not a system the client shows one on", system);
			return Flux.empty();
		});
	}

	@Override
	public void close() {
		awt.close();
		statusNotifier.close();
	}
}
