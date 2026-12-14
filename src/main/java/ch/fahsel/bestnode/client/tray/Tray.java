package ch.fahsel.bestnode.client.tray;

import ch.fahsel.bestnode.client.link.ConnectionState;
import ch.fahsel.bestnode.client.link.Connections;
import ch.fahsel.bestnode.client.reactive.TrayIcons;
import ch.fahsel.bestnode.client.reactive.TrayView;
import ch.fahsel.bestnode.client.settings.ClientSettings;
import ch.fahsel.bestnode.client.settings.Measurements;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.client.settings.SettingsConflictException;
import ch.fahsel.bestnode.client.settings.SettingsNotFoundException;
import ch.fahsel.bestnode.client.ui.Quit;
import ch.fahsel.bestnode.client.ui.UiServer;
import ch.fahsel.bestnode.client.update.Updates;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * The client's icon in the tray, the panel or the menu bar while it runs (F29): shown once the web UI listens and as
 * long as the settings want it, its tooltip and menu following the client's state; its menu opens the web UI,
 * connects, disconnects, installs a ready update and quits. While games run, Disconnect and Quit do not decide alone:
 * they open the web UI's dialog for it.
 */
@Component
public class Tray implements SmartLifecycle {

	private static final Logger LOG = LoggerFactory.getLogger(Tray.class);

	private final TrayIcons icons;

	private final Settings settings;

	private final Connections connections;

	private final Updates updates;

	private final Measurements measurements;

	private final UiServer ui;

	private final Quit quit;

	private volatile Disposable running;

	public Tray(TrayIcons icons, Settings settings, Connections connections, Updates updates, Measurements measurements,
			UiServer ui, Quit quit) {
		this.icons = icons;
		this.settings = settings;
		this.connections = connections;
		this.updates = updates;
		this.measurements = measurements;
		this.ui = ui;
		this.quit = quit;
	}

	@Override
	public void start() {
		running = ui.address()
			.thenMany(settings.changes().map(ClientSettings::tray).distinctUntilChanged()
				.switchMap(shown -> shown ? clicks() : Flux.empty()))
			.concatMap(click -> act(click.item(), click.games()))
			.subscribe(null, error -> LOG.error("The tray icon failed: {}", error.getMessage(), error));
	}

	/** What the icon shows and the games running then. */
	private record Shown(TrayView view, int games) {
	}

	/** A click on the menu, with the games running as the icon showed them. */
	private record Click(String item, int games) {
	}

	/** Shows the icon while subscribed; its clicks, each with the games the icon showed then. */
	private Flux<Click> clicks() {
		return Flux.defer(() -> {
			Flux<Shown> shown = shown().replay(1).refCount();
			return icons.show(shown.map(Shown::view))
				.withLatestFrom(shown, (item, now) -> new Click(item, now.games()));
		});
	}

	/** What the icon shows, whenever it changes. */
	private Flux<Shown> shown() {
		Flux<Integer> playing = connections.games().map(List::size).startWith(0);
		return Flux.combineLatest(connections.states(), playing, updates.changes(), settings.changes(),
				changed -> new Shown(TrayMenu.view((ConnectionState) changed[0], (Integer) changed[1],
						(Updates.UpdateView) changed[2], (ClientSettings) changed[3]), (Integer) changed[1]))
			.distinctUntilChanged();
	}

	/** Does what the menu item says; a refusal is logged and opens the web UI, which tells why. */
	Mono<Void> act(String item, int games) {
		return Mono.defer(() -> switch (item) {
			case TrayMenu.OPEN -> ui.open("").then();
			case TrayMenu.CONNECT -> connect();
			case TrayMenu.DISCONNECT -> disconnect(games);
			case TrayMenu.UPDATE -> Mono.<Void>fromRunnable(updates::install);
			case TrayMenu.QUIT -> games > 0 ? ui.open("#/status?ask=quit").then()
					: Mono.<Void>fromRunnable(() -> quit.ask("tray icon's menu"));
			default -> Mono.<Void>empty();
		})
			.onErrorResume(SettingsConflictException.class, ex -> refused(item, ex))
			.onErrorResume(SettingsNotFoundException.class, ex -> refused(item, ex));
	}

	private Mono<Void> refused(String item, RuntimeException ex) {
		LOG.info("The tray icon's {} was refused: {}", item, ex.getMessage());
		return ui.open("#/status").then();
	}

	/** Connects as the Servers tab does, once no measurement runs (F22). */
	private Mono<Void> connect() {
		if (measurements.measuring()) {
			return ui.open("#/play").then();
		}
		return Mono.<Void>fromRunnable(() -> TrayMenu.connectTo(settings.current(), connections.state())
			.ifPresentOrElse(server -> connections.connect(server.id()),
					() -> LOG.info("The tray icon's Connect found no server to connect to")));
	}

	/**
	 * Disconnects at once without games; with games, also while reconnecting or already disconnecting after them, the
	 * web UI asks whether after them or now.
	 */
	private Mono<Void> disconnect(int games) {
		if (games > 0) {
			return ui.open("#/servers?ask=disconnect").then();
		}
		return Mono.<Void>fromRunnable(() -> connections.disconnect(false));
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
