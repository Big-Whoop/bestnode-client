package ch.fahsel.bestnode.client.tray;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.client.link.ConnectionState;
import ch.fahsel.bestnode.client.link.ConnectionState.Phase;
import ch.fahsel.bestnode.client.play.LimitsProperties;
import ch.fahsel.bestnode.client.reactive.TrayView;
import ch.fahsel.bestnode.client.settings.ClientSettings;
import ch.fahsel.bestnode.client.settings.ServersProperties;
import ch.fahsel.bestnode.client.update.Updates;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** F29: the tray icon's tooltip and menu for each state of the client. */
class TrayMenuTests {

	private static final Instant NOW = Instant.parse("2026-12-14T19:00:00Z");

	private static final ServersProperties.Server PLAY = new ServersProperties.Server("play",
			URI.create("wss://play.bestnode.org/ws/client"), "ryzen", null, Duration.ofSeconds(10));

	private static final ServersProperties.Server HOMELAB = new ServersProperties.Server("homelab",
			URI.create("wss://bestnode.homelab.example/ws/client"), "ryzen", null, Duration.ofSeconds(10));

	private static final ClientSettings ONE_SERVER = new ClientSettings(List.of(), LimitsProperties.automatic(),
			List.of(PLAY));

	private static final Updates.UpdateView CURRENT = update(Updates.State.CURRENT, null, true);

	private static Updates.UpdateView update(Updates.State state, String latest, boolean installable) {
		return new Updates.UpdateView("0.9.4", installable, null, NOW, latest, null, state, null, 0, false, null, null,
				null, null, 0, 0, null);
	}

	private static ConnectionState state(Phase phase) {
		return new ConnectionState("play", phase, NOW, null, null, null, null);
	}

	private static List<String> labels(TrayView view) {
		return view.items().stream().map(TrayView.Item::label).toList();
	}

	@Test
	void offlineOffersToConnectToTheOnlyServer() {
		TrayView view = TrayMenu.view(ConnectionState.offline(null, NOW, null), 0, CURRENT, ONE_SERVER, "en");
		assertThat(view.title()).isEqualTo("BestNode");
		assertThat(view.tooltip()).isEqualTo("BestNode – offline");
		assertThat(labels(view)).containsExactly("Offline", "", "Open BestNode", "Connect to play.bestnode.org", "",
				"Quit BestNode");
		assertThat(view.items().getFirst().enabled()).isFalse();
		assertThat(view.items().get(2).primary()).isTrue();
		assertThat(view.items().stream().filter(TrayView.Item::primary)).hasSize(1);
	}

	@Test
	void connectedWithGamesShowsThemAndOffersToDisconnect() {
		TrayView view = TrayMenu.view(state(Phase.CONNECTED), 2, CURRENT, ONE_SERVER, "en");
		assertThat(view.tooltip()).isEqualTo("BestNode – connected to play.bestnode.org\n2 games running");
		assertThat(labels(view)).containsExactly("Connected to play.bestnode.org · 2 games", "", "Open BestNode",
				"Disconnect", "", "Quit BestNode");
		assertThat(view.items().get(3).id()).isEqualTo(TrayMenu.DISCONNECT);
		assertThat(TrayMenu.view(state(Phase.CONNECTED), 1, CURRENT, ONE_SERVER, "en").tooltip())
			.isEqualTo("BestNode – connected to play.bestnode.org\n1 game running");
	}

	@Test
	void theMenuIsInTheChosenLanguage() {
		TrayView view = TrayMenu.view(state(Phase.CONNECTED), 2, CURRENT, ONE_SERVER, "de");
		assertThat(view.tooltip()).isEqualTo("BestNode – Verbunden mit play.bestnode.org\n2 Partien laufen");
		assertThat(labels(view)).containsExactly("Verbunden mit play.bestnode.org · 2 Partien", "", "BestNode öffnen",
				"Trennen", "", "BestNode beenden");
		assertThat(TrayMenu.view(state(Phase.CONNECTED), 0, CURRENT, ONE_SERVER.withLanguage("de")).tooltip())
			.isEqualTo("BestNode – Verbunden mit play.bestnode.org");
	}

	@Test
	void everyPhaseSaysWhereTheConnectionStands() {
		assertThat(TrayMenu.view(state(Phase.CONNECTING), 0, CURRENT, ONE_SERVER, "en").tooltip())
			.isEqualTo("BestNode – connecting to play.bestnode.org");
		assertThat(TrayMenu.view(state(Phase.AUTHORIZING), 0, CURRENT, ONE_SERVER, "en").tooltip())
			.isEqualTo("BestNode – waiting for the approval in the browser");
		assertThat(TrayMenu.view(state(Phase.DISCONNECTING), 1, CURRENT, ONE_SERVER, "en").tooltip())
			.isEqualTo("BestNode – disconnecting from play.bestnode.org after the running games\n1 game running");
		assertThat(TrayMenu.view(state(Phase.RECONNECTING), 0, CURRENT, ONE_SERVER, "en").tooltip())
			.isEqualTo("BestNode – connection to play.bestnode.org lost, reconnecting");
		assertThat(TrayMenu.view(state(Phase.LOST), 0, CURRENT, ONE_SERVER, "en").tooltip())
			.isEqualTo("BestNode – connection to play.bestnode.org lost");
		assertThat(TrayMenu.view(state(Phase.REFUSED), 0, CURRENT, ONE_SERVER, "en").tooltip())
			.isEqualTo("BestNode – refused by play.bestnode.org");
		// on the way to or on a server it offers Disconnect, else Connect
		for (Phase phase : Phase.values()) {
			List<String> ids = TrayMenu.view(state(phase), 0, CURRENT, ONE_SERVER, "en").items().stream()
				.map(TrayView.Item::id).toList();
			assertThat(ids).as(phase.name()).contains(state(phase).active() ? TrayMenu.DISCONNECT : TrayMenu.CONNECT);
		}
	}

	@Test
	void aReadyUpdateCanBeInstalled() {
		TrayView view = TrayMenu.view(state(Phase.OFFLINE), 0, update(Updates.State.READY, "0.10.0", true), ONE_SERVER, "en");
		assertThat(view.tooltip()).isEqualTo("BestNode – offline\nUpdate 0.10.0 ready");
		assertThat(labels(view)).contains("Install update 0.10.0");
		// the plain jar is updated by hand, and an update not yet downloaded is not ready
		assertThat(labels(TrayMenu.view(state(Phase.OFFLINE), 0, update(Updates.State.READY, "0.10.0", false), ONE_SERVER, "en")))
			.noneMatch(label -> label.startsWith("Install"));
		assertThat(labels(TrayMenu.view(state(Phase.OFFLINE), 0, update(Updates.State.DOWNLOADING, "0.10.0", true),
				ONE_SERVER, "en"))).noneMatch(label -> label.startsWith("Install"));
	}

	@Test
	void connectGoesToTheServerOfTheStartThenTheLastThenTheOnlyOne() {
		ClientSettings two = new ClientSettings(List.of(), LimitsProperties.automatic(), List.of(PLAY, HOMELAB));
		assertThat(TrayMenu.connectTo(two, ConnectionState.offline(null, NOW, null))).isEmpty();
		assertThat(labels(TrayMenu.view(ConnectionState.offline(null, NOW, null), 0, CURRENT, two, "en")))
			.noneMatch(label -> label.startsWith("Connect"));
		assertThat(TrayMenu.connectTo(two, ConnectionState.offline("homelab", NOW, "disconnected")))
			.contains(HOMELAB);
		assertThat(TrayMenu.connectTo(two.withConnectAtStart("play"), ConnectionState.offline("homelab", NOW, null)))
			.contains(PLAY);
		assertThat(TrayMenu.connectTo(ONE_SERVER, ConnectionState.offline(null, NOW, null))).contains(PLAY);
		ClientSettings none = new ClientSettings(List.of(), LimitsProperties.automatic(), List.of());
		assertThat(TrayMenu.connectTo(none, ConnectionState.offline(null, NOW, null))).isEmpty();
	}
}
