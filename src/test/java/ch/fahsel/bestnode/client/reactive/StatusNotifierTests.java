package ch.fahsel.bestnode.client.reactive;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.client.reactive.dbus.DBusMenu;
import ch.fahsel.bestnode.client.reactive.dbus.MenuLayout;
import ch.fahsel.bestnode.client.reactive.dbus.MenuLayoutReply;
import ch.fahsel.bestnode.client.reactive.dbus.StatusNotifierItem;
import ch.fahsel.bestnode.client.reactive.dbus.StatusNotifierWatcher;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.freedesktop.dbus.bin.EmbeddedDBusDaemon;
import org.freedesktop.dbus.connections.impl.DBusConnection;
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder;
import org.freedesktop.dbus.interfaces.Properties;
import org.freedesktop.dbus.types.UInt32;
import org.freedesktop.dbus.types.Variant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.Disposable;
import reactor.core.publisher.Sinks;

/**
 * F29 on Linux: the tray icon as a StatusNotifierItem with a dbusmenu, on a real D-Bus daemon (dbus-java's embedded
 * one) with a fake watcher and panel, as KDE's or Waybar's would ask it.
 */
@Timeout(60)
class StatusNotifierTests {

	private static final String ITEM = "org.kde.StatusNotifierItem-test-1";

	private static final TrayView OFFLINE = new TrayView("BestNode", "BestNode – offline",
			List.of(new TrayView.Item("status", "Offline", false, false), TrayView.Item.SEPARATOR,
					new TrayView.Item("open", "Open BestNode", true, true),
					new TrayView.Item("connect", "Connect to play_bestnode.org", true, false), TrayView.Item.SEPARATOR,
					new TrayView.Item("quit", "Quit BestNode", true, false)));

	private static final TrayView PLAYING = new TrayView("BestNode",
			"BestNode – connected to play.bestnode.org\n2 games running",
			List.of(new TrayView.Item("status", "Connected to play.bestnode.org · 2 games", false, false),
					TrayView.Item.SEPARATOR, new TrayView.Item("open", "Open BestNode", true, true),
					new TrayView.Item("disconnect", "Disconnect", true, false), TrayView.Item.SEPARATOR,
					new TrayView.Item("quit", "Quit BestNode", true, false)));

	@TempDir
	Path folder;

	private EmbeddedDBusDaemon daemon;

	private String address;

	private DBusConnection panel;

	private StatusNotifier notifier;

	private Disposable shown;

	private final BlockingQueue<String> registrations = new LinkedBlockingQueue<>();

	private final BlockingQueue<String> clicks = new LinkedBlockingQueue<>();

	private final Sinks.Many<TrayView> views = Sinks.many().replay().latest();

	@BeforeEach
	void startBus() throws Exception {
		address = "unix:path=" + folder.resolve("bus");
		daemon = new EmbeddedDBusDaemon(address + ",listen=true");
		daemon.startInBackgroundAndWait(10_000);
		panel = DBusConnectionBuilder.forAddress(address).withShared(false).build();
		notifier = new StatusNotifier(() -> Optional.of(address), ITEM);
	}

	@AfterEach
	void stopBus() throws Exception {
		if (shown != null) {
			shown.dispose();
		}
		if (notifier != null) {
			notifier.close();
		}
		if (panel != null) {
			panel.close();
		}
		daemon.close();
	}

	private void watcher() throws Exception {
		panel.exportObject(StatusNotifierWatcher.PATH, new FakeWatcher(registrations));
		panel.requestBusName(StatusNotifierWatcher.NAME);
	}

	private void show() {
		views.tryEmitNext(OFFLINE);
		shown = notifier.show(views.asFlux()).subscribe(clicks::add);
	}

	@Test
	void registersWithTheWatcherAndAnswersThePanel() throws Exception {
		watcher();
		show();
		assertThat(registrations.poll(10, TimeUnit.SECONDS)).isEqualTo(ITEM);

		Properties item = panel.getRemoteObject(ITEM, StatusNotifier.ITEM_PATH, Properties.class);
		Map<String, Variant<?>> properties = item.GetAll(StatusNotifier.ITEM_INTERFACE);
		assertThat(properties.get("Status").getValue()).isEqualTo("Active");
		assertThat(properties.get("Id").getValue()).isEqualTo("bestnode");
		assertThat(properties.get("Title").getValue()).isEqualTo("BestNode");
		assertThat(properties.get("Menu").getValue().toString()).isEqualTo(StatusNotifier.MENU_PATH);
		assertThat(properties.get("IconPixmap").getSig()).isEqualTo("a(iiay)");
		assertThat(properties.get("ToolTip").getSig()).isEqualTo("(sa(iiay)ss)");
		assertThat(Arrays.deepToString((Object[]) properties.get("ToolTip").getValue())).contains("BestNode – offline");

		DBusMenu menu = panel.getRemoteObject(ITEM, StatusNotifier.MENU_PATH, DBusMenu.class);
		MenuLayoutReply<UInt32, MenuLayout> layout = menu.getLayout(0, -1, List.of());
		assertThat(layout.layout().id()).isZero();
		assertThat(layout.layout().children()).hasSize(6);
		assertThat(labels(layout.layout())).containsExactly("Offline", "", "Open BestNode",
				"Connect to play__bestnode.org", "", "Quit BestNode");
	}

	@Test
	void reportsClicksOnTheMenuAndOnTheIcon() throws Exception {
		watcher();
		show();
		assertThat(registrations.poll(10, TimeUnit.SECONDS)).isEqualTo(ITEM);
		DBusMenu menu = panel.getRemoteObject(ITEM, StatusNotifier.MENU_PATH, DBusMenu.class);

		menu.event(4, "clicked", new Variant<>(0), new UInt32(0));
		assertThat(clicks.poll(10, TimeUnit.SECONDS)).isEqualTo("connect");
		menu.event(6, "clicked", new Variant<>(0), new UInt32(0));
		assertThat(clicks.poll(10, TimeUnit.SECONDS)).isEqualTo("quit");
		// the status line is greyed, a hover is no click
		menu.event(1, "clicked", new Variant<>(0), new UInt32(0));
		menu.event(3, "hovered", new Variant<>(0), new UInt32(0));
		panel.getRemoteObject(ITEM, StatusNotifier.ITEM_PATH, StatusNotifierItem.class).activate(0, 0);
		assertThat(clicks.poll(10, TimeUnit.SECONDS)).isEqualTo("open");
		assertThat(clicks).isEmpty();
	}

	@Test
	void announcesAChangedViewToThePanel() throws Exception {
		watcher();
		BlockingQueue<String> signals = new LinkedBlockingQueue<>();
		panel.addSigHandler(DBusMenu.LayoutUpdated.class, signal -> signals.add("LayoutUpdated"));
		panel.addSigHandler(StatusNotifierItem.NewToolTip.class, signal -> signals.add("NewToolTip"));
		show();
		assertThat(registrations.poll(10, TimeUnit.SECONDS)).isEqualTo(ITEM);
		signals.clear();
		DBusMenu menu = panel.getRemoteObject(ITEM, StatusNotifier.MENU_PATH, DBusMenu.class);
		assertThat(ids(menu.getLayout(0, -1, List.of()).layout())).containsExactly(1, 2, 3, 4, 5, 6);

		views.tryEmitNext(PLAYING);
		assertThat(List.of(signals.poll(10, TimeUnit.SECONDS), signals.poll(10, TimeUnit.SECONDS)))
			.containsExactlyInAnyOrder("LayoutUpdated", "NewToolTip");
		assertThat(labels(menu.getLayout(0, -1, List.of()).layout())).contains("Disconnect")
			.doesNotContain("Connect to play__bestnode.org");
		Properties item = panel.getRemoteObject(ITEM, StatusNotifier.ITEM_PATH, Properties.class);
		assertThat(Arrays.deepToString((Object[]) item.GetAll(StatusNotifier.ITEM_INTERFACE).get("ToolTip").getValue()))
			.contains("BestNode – connected to play.bestnode.org, 2 games running");

		// the items keep their numbers: a click on Connect in a menu still open from before reaches no other item
		assertThat(ids(menu.getLayout(0, -1, List.of()).layout())).containsExactly(1, 2, 3, 7, 5, 6);
		menu.event(4, "clicked", new Variant<>(0), new UInt32(0));
		menu.event(7, "clicked", new Variant<>(0), new UInt32(0));
		assertThat(clicks.poll(10, TimeUnit.SECONDS)).isEqualTo("disconnect");
		assertThat(clicks).isEmpty();
	}

	@Test
	void registersAgainWhenTheWatcherComesBack() throws Exception {
		watcher();
		show();
		assertThat(registrations.poll(10, TimeUnit.SECONDS)).isEqualTo(ITEM);

		panel.releaseBusName(StatusNotifierWatcher.NAME);
		panel.requestBusName(StatusNotifierWatcher.NAME);
		assertThat(registrations.poll(10, TimeUnit.SECONDS)).isEqualTo(ITEM);
	}

	@Test
	void waitsForAWatcherThatIsNotThereYet() throws Exception {
		show();
		assertThat(registrations.poll(1, TimeUnit.SECONDS)).isNull();
		watcher();
		assertThat(registrations.poll(10, TimeUnit.SECONDS)).isEqualTo(ITEM);
	}

	@Test
	void leavesTheBusWhenNoLongerShown() throws Exception {
		watcher();
		show();
		assertThat(registrations.poll(10, TimeUnit.SECONDS)).isEqualTo(ITEM);
		shown.dispose();
		org.freedesktop.dbus.interfaces.DBus bus = panel.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus",
				org.freedesktop.dbus.interfaces.DBus.class);
		long until = System.nanoTime() + Duration.ofSeconds(10).toNanos();
		while (bus.NameHasOwner(ITEM) && System.nanoTime() < until) {
			TimeUnit.MILLISECONDS.sleep(50);
		}
		assertThat(bus.NameHasOwner(ITEM)).isFalse();
	}

	@Test
	void leavesNothingBehindWhenSwitchedOffWhileOpening() throws Exception {
		watcher();
		show();
		shown.dispose();
		org.freedesktop.dbus.interfaces.DBus bus = panel.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus",
				org.freedesktop.dbus.interfaces.DBus.class);
		// the session may still be opening: once opened it is closed, not left on the bus
		TimeUnit.SECONDS.sleep(2);
		assertThat(bus.NameHasOwner(ITEM)).isFalse();
		assertThat(registrations).isEmpty();
	}

	@Test
	void withoutASessionBusThereIsNoIcon() {
		StatusNotifier none = new StatusNotifier(Optional::empty, ITEM);
		try {
			assertThat(none.show(views.asFlux()).collectList().block(Duration.ofSeconds(10))).isEmpty();
		}
		finally {
			none.close();
		}
	}

	@Test
	void escapesUnderscoresInLabels() {
		assertThat(StatusNotifier.menuLabel("play_bestnode.org")).isEqualTo("play__bestnode.org");
	}

	private static List<Integer> ids(MenuLayout root) {
		return root.children().stream().map(child -> {
			Object value = child.getValue();
			return value instanceof MenuLayout layout ? layout.id() : (Integer) ((Object[]) value)[0];
		}).toList();
	}

	private static List<String> labels(MenuLayout root) {
		return root.children().stream().map(child -> {
			Object value = child.getValue();
			Map<?, ?> properties = value instanceof MenuLayout layout ? layout.properties()
					: (Map<?, ?>) ((Object[]) value)[1];
			Object label = properties.get("label");
			return label == null ? "" : String.valueOf(((Variant<?>) label).getValue());
		}).toList();
	}

	/** The panel's watcher: notes each item that registers. */
	private record FakeWatcher(BlockingQueue<String> registrations) implements StatusNotifierWatcher {

		@Override
		public void registerStatusNotifierItem(String service) {
			registrations.add(service);
		}

		@Override
		public void registerStatusNotifierHost(String service) {
			// no host registers in these tests
		}

		@Override
		public String getObjectPath() {
			return PATH;
		}
	}
}
