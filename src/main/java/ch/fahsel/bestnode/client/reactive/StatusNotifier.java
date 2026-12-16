package ch.fahsel.bestnode.client.reactive;

import ch.fahsel.bestnode.client.reactive.dbus.DBusMenu;
import ch.fahsel.bestnode.client.reactive.dbus.MenuEvent;
import ch.fahsel.bestnode.client.reactive.dbus.MenuIdsReply;
import ch.fahsel.bestnode.client.reactive.dbus.MenuItemProperties;
import ch.fahsel.bestnode.client.reactive.dbus.MenuLayout;
import ch.fahsel.bestnode.client.reactive.dbus.MenuLayoutReply;
import ch.fahsel.bestnode.client.reactive.dbus.Pixmap;
import ch.fahsel.bestnode.client.reactive.dbus.StatusNotifierItem;
import ch.fahsel.bestnode.client.reactive.dbus.StatusNotifierWatcher;
import ch.fahsel.bestnode.client.reactive.dbus.ToolTip;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.freedesktop.dbus.DBusPath;
import org.freedesktop.dbus.connections.impl.DBusConnection;
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder;
import org.freedesktop.dbus.exceptions.DBusException;
import org.freedesktop.dbus.exceptions.DBusExecutionException;
import org.freedesktop.dbus.interfaces.DBus;
import org.freedesktop.dbus.interfaces.Properties;
import org.freedesktop.dbus.messages.DBusSignal;
import org.freedesktop.dbus.types.UInt32;
import org.freedesktop.dbus.types.Variant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

/**
 * The tray icon on Linux: a StatusNotifierItem with a {@code com.canonical.dbusmenu} menu on the session D-Bus, as
 * KDE, Ubuntu's GNOME, Cinnamon, XFCE and the wlroots bars show it, on X11 and Wayland, without AWT (F29, ADR 1008):
 * not even its image classes, which on Linux load desktop libraries the AppImage's runtime may not find.
 * The connection, the exports and the calls to the bus block and run on virtual threads; the panel's calls into the
 * exported objects arrive on dbus-java's own threads, answer from the latest view and hand clicks over through a
 * sink. When the watcher, which the panel runs, comes or comes back, the item registers with it again.
 */
@SchedulerWrapper
final class StatusNotifier implements AutoCloseable {

	private static final Logger LOG = LoggerFactory.getLogger(StatusNotifier.class);

	static final String ITEM_PATH = "/StatusNotifierItem";

	static final String MENU_PATH = "/MenuBar";

	static final String ITEM_INTERFACE = "org.kde.StatusNotifierItem";

	static final String MENU_INTERFACE = "com.canonical.dbusmenu";

	private static final int ROOT = 0;

	private final Supplier<Optional<String>> address;

	private final String busName;

	private final Scheduler scheduler = Schedulers.fromExecutorService(Executors.newVirtualThreadPerTaskExecutor(),
			"bestnode-tray");

	/** The connections open now, closed at the latest with this, before the update launcher switches versions. */
	private final Set<Session> open = ConcurrentHashMap.newKeySet();

	/**
	 * @param address the session bus's address, {@code unix:path=…}, empty when there is none
	 * @param busName the well-known name the item takes on the bus
	 */
	StatusNotifier(Supplier<Optional<String>> address, String busName) {
		this.address = address;
		this.busName = busName;
	}

	/** The session bus of this desktop, as the desktop portal finds it (ADR 1007). */
	static Optional<String> sessionBus() {
		return DesktopPortal.sessionBus(System.getenv()).map(path -> "unix:path=" + path);
	}

	/**
	 * Shows the icon while subscribed and changes it with each view; emits the id of each menu item clicked, and of
	 * the primary item when the icon itself is clicked. Without a session bus it logs why and completes.
	 */
	Flux<String> show(Flux<TrayView> views) {
		// a session opened after a cancel (the icon switched off again at once) is discarded: closed, not left behind
		Mono<Session> opened = Mono.<Session>create(sink -> scheduler.schedule(() -> {
			try {
				sink.success(open());
			}
			catch (RuntimeException ex) {
				sink.error(ex);
			}
		})).doOnDiscard(Session.class, Session::close);
		return Flux.usingWhen(opened,
				session -> Flux.merge(
						views.concatMap(view -> Mono.fromRunnable(() -> session.show(view)).subscribeOn(scheduler))
							.then(Mono.<String>empty()),
						session.watchers.asFlux()
							.concatMap(appeared -> Mono.fromRunnable(session::register).subscribeOn(scheduler))
							.then(Mono.<String>empty()),
						session.clicks.asFlux()),
				session -> Mono.fromRunnable(session::close).subscribeOn(scheduler))
			.onErrorResume(NoTrayException.class, ex -> {
				LOG.info("No tray icon: {}", ex.getMessage());
				return Flux.empty();
			});
	}

	private Session open() {
		String bus = address.get().orElseThrow(() -> new NoTrayException("this desktop has no session D-Bus"));
		DBusConnection connection;
		try {
			connection = DBusConnectionBuilder.forAddress(bus).withShared(false).build();
		}
		catch (DBusException | RuntimeException ex) {
			throw new NoTrayException("the session D-Bus could not be reached: " + ex.getMessage());
		}
		catch (LinkageError ex) {
			throw new NoTrayException(DBusRuntime.missing(ex));
		}
		Session session = new Session(connection, pixmaps());
		open.add(session);
		try {
			session.export();
			return session;
		}
		catch (DBusException | RuntimeException ex) {
			session.close();
			throw new NoTrayException("the icon could not be put on the session D-Bus: " + ex.getMessage());
		}
	}

	private static List<Pixmap> pixmaps() {
		List<Pixmap> pixmaps = new ArrayList<>();
		for (TrayImages.Picture picture : TrayImages.read()) {
			pixmaps.add(new Pixmap(picture.width(), picture.height(), TrayImages.networkOrder(picture)));
		}
		return pixmaps;
	}

	/** Closes the connections still open, so that the bus forgets the icon and holds none of these classes. */
	@Override
	public void close() {
		for (Session session : List.copyOf(open)) {
			session.close();
		}
		scheduler.dispose();
	}

	/** Escapes underscores, which dbusmenu takes as the mark of a mnemonic. */
	static String menuLabel(String label) {
		return label.replace("_", "__");
	}

	/** One showing of the icon on one connection. */
	private final class Session {

		private final DBusConnection connection;

		private final List<Pixmap> pixmaps;

		private final AtomicReference<TrayView> view = new AtomicReference<>(new TrayView("BestNode", "BestNode", List.of()));

		private final AtomicInteger revision = new AtomicInteger();

		private final AtomicBoolean registered = new AtomicBoolean();

		/** Each time the watcher appears; emitted from the bus's threads, one at a time. */
		private final Sinks.Many<Boolean> watchers = Sinks.many().unicast().onBackpressureBuffer();

		/** The ids clicked; emitted from the bus's threads, one at a time. */
		private final Sinks.Many<String> clicks = Sinks.many().unicast().onBackpressureBuffer();

		Session(DBusConnection connection, List<Pixmap> pixmaps) {
			this.connection = connection;
			this.pixmaps = pixmaps;
		}

		void export() throws DBusException {
			connection.exportObject(ITEM_PATH, new Item());
			connection.exportObject(MENU_PATH, new Menu());
			connection.requestBusName(busName);
			connection.addSigHandler(DBus.NameOwnerChanged.class, signal -> {
				if (StatusNotifierWatcher.NAME.equals(signal.name) && !signal.newOwner.isEmpty()) {
					watcherAppeared();
				}
			});
			DBus bus = connection.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus.class);
			if (bus.NameHasOwner(StatusNotifierWatcher.NAME)) {
				watcherAppeared();
			}
			else {
				LOG.info("No tray icon yet: this desktop shows no status notifier icons (on GNOME they need the "
						+ "AppIndicator extension); it appears once one does");
			}
		}

		private void watcherAppeared() {
			synchronized (watchers) {
				watchers.tryEmitNext(true);
			}
		}

		private void clicked(String id) {
			synchronized (clicks) {
				clicks.tryEmitNext(id);
			}
		}

		/** Registers the item with the watcher; a refusal is logged, and the next appearance tries again. */
		void register() {
			try {
				connection.getRemoteObject(StatusNotifierWatcher.NAME, StatusNotifierWatcher.PATH,
						StatusNotifierWatcher.class).registerStatusNotifierItem(busName);
				LOG.info(registered.getAndSet(true) ? "The BestNode icon is in the panel again"
						: "The BestNode icon is in the panel");
			}
			catch (DBusException | DBusExecutionException ex) {
				LOG.info("No tray icon: the status notifier watcher refused it: {}", ex.getMessage());
			}
		}

		void show(TrayView changed) {
			TrayView before = view.getAndSet(changed);
			int next = revision.incrementAndGet();
			try {
				if (!before.tooltip().equals(changed.tooltip())) {
					send(new StatusNotifierItem.NewToolTip(ITEM_PATH));
				}
				if (!before.title().equals(changed.title())) {
					send(new StatusNotifierItem.NewTitle(ITEM_PATH));
				}
				if (!before.items().equals(changed.items())) {
					send(new DBusMenu.LayoutUpdated(MENU_PATH, new UInt32(next), ROOT));
				}
			}
			catch (DBusException ex) {
				LOG.debug("The tray icon's change could not be announced", ex);
			}
		}

		private void send(DBusSignal signal) {
			connection.sendMessage(signal);
		}

		/**
		 * Closes the connection, once; a second caller returns when the first one is done, so that the scheduler is
		 * not disposed under a close in progress.
		 */
		synchronized void close() {
			if (!open.contains(this)) {
				return;
			}
			try {
				connection.close();
			}
			catch (IOException | RuntimeException ex) {
				LOG.debug("The session D-Bus connection did not close cleanly", ex);
			}
			finally {
				open.remove(this);
			}
			synchronized (clicks) {
				clicks.tryEmitComplete();
			}
		}

		/** The item: its properties come from the latest view; a click on it reports the primary item. */
		private final class Item implements StatusNotifierItem, Properties {

			@Override
			public void contextMenu(int x, int y) {
				// the panel shows the menu from the Menu property itself
			}

			@Override
			public void activate(int x, int y) {
				view.get().items().stream().filter(item -> item.primary() && item.enabled()).findFirst()
					.ifPresent(item -> clicked(item.id()));
			}

			@Override
			public void secondaryActivate(int x, int y) {
				// a middle click does nothing
			}

			@Override
			public void scroll(int delta, String orientation) {
				// scrolling does nothing
			}

			@Override
			public String getObjectPath() {
				return ITEM_PATH;
			}

			@Override
			@SuppressWarnings("unchecked")
			public <A> A Get(String interfaceName, String propertyName) {
				Variant<?> value = GetAll(interfaceName).get(propertyName);
				if (value == null) {
					throw new DBusExecutionException("no property " + propertyName + " on " + interfaceName);
				}
				return (A) value;
			}

			@Override
			public <A> void Set(String interfaceName, String propertyName, A value) {
				throw new DBusExecutionException("the properties of the tray icon are read-only");
			}

			@Override
			public Map<String, Variant<?>> GetAll(String interfaceName) {
				if (!ITEM_INTERFACE.equals(interfaceName)) {
					return Map.of();
				}
				TrayView current = view.get();
				Map<String, Variant<?>> properties = new LinkedHashMap<>();
				properties.put("Category", new Variant<>("ApplicationStatus"));
				properties.put("Id", new Variant<>("bestnode"));
				properties.put("Title", new Variant<>(current.title()));
				// always active: some panels fold passive items away, and a newcomer should see it (F29 question 7)
				properties.put("Status", new Variant<>("Active"));
				properties.put("WindowId", new Variant<>(0));
				properties.put("IconName", new Variant<>(""));
				properties.put("IconPixmap", new Variant<>(pixmaps, Pixmap.LIST_SIGNATURE));
				properties.put("OverlayIconName", new Variant<>(""));
				properties.put("OverlayIconPixmap", new Variant<>(List.of(), Pixmap.LIST_SIGNATURE));
				properties.put("AttentionIconName", new Variant<>(""));
				properties.put("AttentionIconPixmap", new Variant<>(List.of(), Pixmap.LIST_SIGNATURE));
				properties.put("AttentionMovieName", new Variant<>(""));
				String[] lines = current.tooltip().split("\n", 2);
				properties.put("ToolTip", new Variant<>(new ToolTip("", List.of(), lines[0], lines.length > 1 ? lines[1] : ""),
						ToolTip.SIGNATURE));
				properties.put("ItemIsMenu", new Variant<>(Boolean.FALSE));
				properties.put("Menu", new Variant<>(new DBusPath(MENU_PATH)));
				return properties;
			}
		}

		/**
		 * The menu item numbers: each item keeps its number while the session lasts, so that a click on a menu the
		 * panel still shows from before a change reaches the item that was clicked, or none. 0 is the root.
		 */
		private final Map<String, Integer> numbers = new ConcurrentHashMap<>();

		private final AtomicInteger lastNumber = new AtomicInteger(ROOT);

		/** The view's items by their numbers, in the view's order. */
		private Map<Integer, TrayView.Item> numbered(TrayView current) {
			Map<Integer, TrayView.Item> items = new LinkedHashMap<>();
			int separators = 0;
			for (TrayView.Item item : current.items()) {
				String key = item.separator() ? "separator " + separators++ : item.id();
				items.put(numbers.computeIfAbsent(key, ignored -> lastNumber.incrementAndGet()), item);
			}
			return items;
		}

		/** The menu, its items numbered as {@link #numbered} says. */
		private final class Menu implements DBusMenu, Properties {

			@Override
			public MenuLayoutReply<UInt32, MenuLayout> getLayout(int parentId, int recursionDepth,
					List<String> propertyNames) {
				Map<Integer, TrayView.Item> items = numbered(view.get());
				UInt32 now = new UInt32(revision.get());
				if (parentId == ROOT) {
					List<Variant<?>> children = new ArrayList<>();
					if (recursionDepth != 0) {
						items.forEach((id, item) -> children.add(
								new Variant<>(new MenuLayout(id, properties(item), List.of()), MenuLayout.SIGNATURE)));
					}
					return new MenuLayoutReply<>(now, new MenuLayout(ROOT, rootProperties(), children));
				}
				TrayView.Item item = items.get(parentId);
				if (item == null) {
					throw new DBusExecutionException("no menu item " + parentId);
				}
				return new MenuLayoutReply<>(now, new MenuLayout(parentId, properties(item), List.of()));
			}

			@Override
			public List<MenuItemProperties> getGroupProperties(List<Integer> ids, List<String> propertyNames) {
				Map<Integer, TrayView.Item> items = numbered(view.get());
				List<MenuItemProperties> found = new ArrayList<>();
				for (int id : ids) {
					if (id == ROOT) {
						found.add(new MenuItemProperties(id, rootProperties()));
					}
					else if (items.containsKey(id)) {
						found.add(new MenuItemProperties(id, properties(items.get(id))));
					}
				}
				return found;
			}

			@Override
			public Variant<?> getProperty(int id, String name) {
				TrayView.Item item = numbered(view.get()).get(id);
				Variant<?> value = id == ROOT ? rootProperties().get(name)
						: item == null ? null : properties(item).get(name);
				if (value == null) {
					throw new DBusExecutionException("no property " + name + " on menu item " + id);
				}
				return value;
			}

			@Override
			public void event(int id, String eventId, Variant<?> data, UInt32 timestamp) {
				TrayView.Item item = numbered(view.get()).get(id);
				if ("clicked".equals(eventId) && item != null && !item.separator() && item.enabled()) {
					clicked(item.id());
				}
			}

			@Override
			public List<Integer> eventGroup(List<MenuEvent> events) {
				Map<Integer, TrayView.Item> items = numbered(view.get());
				List<Integer> unknown = new ArrayList<>();
				for (MenuEvent event : events) {
					if (event.id() != ROOT && !items.containsKey(event.id())) {
						unknown.add(event.id());
					}
					else {
						event(event.id(), event.eventId(), event.data(), event.timestamp());
					}
				}
				return unknown;
			}

			@Override
			public boolean aboutToShow(int id) {
				return false;
			}

			@Override
			public MenuIdsReply<List<Integer>, List<Integer>> aboutToShowGroup(List<Integer> ids) {
				return new MenuIdsReply<>(List.of(), List.of());
			}

			@Override
			public String getObjectPath() {
				return MENU_PATH;
			}

			@Override
			@SuppressWarnings("unchecked")
			public <A> A Get(String interfaceName, String propertyName) {
				Variant<?> value = GetAll(interfaceName).get(propertyName);
				if (value == null) {
					throw new DBusExecutionException("no property " + propertyName + " on " + interfaceName);
				}
				return (A) value;
			}

			@Override
			public <A> void Set(String interfaceName, String propertyName, A value) {
				throw new DBusExecutionException("the properties of the tray menu are read-only");
			}

			@Override
			public Map<String, Variant<?>> GetAll(String interfaceName) {
				if (!MENU_INTERFACE.equals(interfaceName)) {
					return Map.of();
				}
				Map<String, Variant<?>> properties = new LinkedHashMap<>();
				properties.put("Version", new Variant<>(new UInt32(3)));
				properties.put("TextDirection", new Variant<>("ltr"));
				properties.put("Status", new Variant<>("normal"));
				properties.put("IconThemePath", new Variant<>(List.of(), "as"));
				return properties;
			}

			private static Map<String, Variant<?>> rootProperties() {
				Map<String, Variant<?>> properties = new LinkedHashMap<>();
				properties.put("children-display", new Variant<>("submenu"));
				return properties;
			}

			private static Map<String, Variant<?>> properties(TrayView.Item item) {
				Map<String, Variant<?>> properties = new LinkedHashMap<>();
				if (item.separator()) {
					properties.put("type", new Variant<>("separator"));
					return properties;
				}
				properties.put("label", new Variant<>(menuLabel(item.label())));
				properties.put("enabled", new Variant<>(item.enabled()));
				properties.put("visible", new Variant<>(Boolean.TRUE));
				return properties;
			}
		}
	}
}
