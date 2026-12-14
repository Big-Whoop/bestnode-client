package ch.fahsel.bestnode.client.reactive;

import java.awt.AWTException;
import java.awt.EventQueue;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.image.BaseMultiResolutionImage;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * The tray icon on Windows and the menu bar icon on macOS, through Java's {@code SystemTray} (F29, ADR 1008). AWT
 * wants its components touched on its event thread: every call goes there with {@code EventQueue.invokeLater}, and
 * the menu's clicks come back from it through a sink. The icon and its listeners are removed when the subscription
 * ends, so that no AWT object keeps this version's classes after the update launcher switched to another (ADR 1005).
 */
@SchedulerWrapper
final class AwtTray implements AutoCloseable {

	private static final Logger LOG = LoggerFactory.getLogger(AwtTray.class);

	/** The icons shown now, removed at the latest with this, before the update launcher switches versions. */
	private final Set<Shown> shown = ConcurrentHashMap.newKeySet();

	/** The icon while shown, with what it reports. */
	private record Shown(TrayIcon icon, Sinks.Many<String> clicks, ActionListener menu, MouseListener mouse,
			AtomicReference<String> primary) {
	}

	/**
	 * Shows the icon while subscribed and changes it with each view; emits the id of each menu item clicked, and the
	 * first item marked primary when the icon itself is clicked (Windows; on macOS a click opens the menu).
	 *
	 * @param mac whether this is macOS
	 */
	Flux<String> show(Flux<TrayView> views, boolean mac) {
		// an icon added after a cancel (switched off again at once, or stopped while starting) is discarded on the
		// event thread: removed, not left behind
		return Flux.usingWhen(onEventThread(() -> add(mac)).doOnDiscard(Shown.class, this::remove),
				icon -> Flux.merge(views.concatMap(view -> onEventThread(() -> {
					apply(icon, view);
					return true;
				})).then(Mono.<String>empty()), icon.clicks().asFlux()),
				icon -> onEventThread(() -> remove(icon)).then())
			.onErrorResume(NoTrayException.class, ex -> {
				LOG.info("No tray icon: {}", ex.getMessage());
				return Flux.empty();
			});
	}

	private Shown add(boolean mac) {
		try {
			if (GraphicsEnvironment.isHeadless() || !SystemTray.isSupported()) {
				throw new NoTrayException("this desktop has no system tray");
			}
			List<BufferedImage> images = TrayImages.read().stream().map(TrayImages::image).toList();
			TrayIcon icon = new TrayIcon(new BaseMultiResolutionImage(images.toArray(BufferedImage[]::new)), "BestNode",
					new PopupMenu());
			icon.setImageAutoSize(true);
			Sinks.Many<String> clicks = Sinks.many().unicast().onBackpressureBuffer();
			AtomicReference<String> primary = new AtomicReference<>();
			// only the event thread emits, one click at a time
			ActionListener menu = event -> clicks.tryEmitNext(event.getActionCommand());
			MouseListener mouse = new MouseAdapter() {

				@Override
				public void mouseClicked(MouseEvent event) {
					if (!mac && event.getButton() == MouseEvent.BUTTON1) {
						String id = primary.get();
						if (id != null) {
							clicks.tryEmitNext(id);
						}
					}
				}
			};
			icon.addMouseListener(mouse);
			Shown added = new Shown(icon, clicks, menu, mouse, primary);
			// known before it shows, so that closing removes it whatever happens next
			shown.add(added);
			try {
				SystemTray.getSystemTray().add(icon);
			}
			catch (AWTException | RuntimeException ex) {
				shown.remove(added);
				throw ex;
			}
			LOG.info("The BestNode icon is in the {}", mac ? "menu bar" : "notification area");
			return added;
		}
		catch (AWTException | UnsupportedOperationException ex) {
			throw new NoTrayException("the system tray refused the icon: " + ex.getMessage());
		}
	}

	private static void apply(Shown shown, TrayView view) {
		shown.icon().setToolTip(view.tooltip());
		PopupMenu popup = shown.icon().getPopupMenu();
		for (int i = 0; i < popup.getItemCount(); i++) {
			popup.getItem(i).removeActionListener(shown.menu());
		}
		popup.removeAll();
		shown.primary().set(view.items().stream().filter(line -> line.primary() && line.enabled()).map(TrayView.Item::id)
			.findFirst().orElse(null));
		for (TrayView.Item line : view.items()) {
			if (line.separator()) {
				popup.addSeparator();
				continue;
			}
			MenuItem item = new MenuItem(line.label());
			item.setActionCommand(line.id());
			item.setEnabled(line.enabled());
			if (line.primary()) {
				item.setFont(new Font(Font.DIALOG, Font.BOLD, 12));
			}
			item.addActionListener(shown.menu());
			popup.add(item);
		}
	}

	/** Removes the icons still shown, on the closing thread: the event thread may not run any more. */
	@Override
	public void close() {
		for (Shown icon : List.copyOf(shown)) {
			remove(icon);
		}
	}

	private boolean remove(Shown icon) {
		if (!this.shown.remove(icon)) {
			return true;
		}
		Shown shown = icon;
		PopupMenu popup = shown.icon().getPopupMenu();
		for (int i = 0; i < popup.getItemCount(); i++) {
			popup.getItem(i).removeActionListener(shown.menu());
		}
		popup.removeAll();
		shown.icon().removeMouseListener(shown.mouse());
		SystemTray.getSystemTray().remove(shown.icon());
		shown.clicks().tryEmitComplete();
		return true;
	}

	/** Runs the call on AWT's event thread and emits its result. */
	private static <T> Mono<T> onEventThread(Supplier<T> call) {
		return Mono.create(sink -> EventQueue.invokeLater(() -> {
			try {
				sink.success(call.get());
			}
			catch (RuntimeException ex) {
				sink.error(ex);
			}
			catch (LinkageError ex) {
				// AWT's native libraries are missing: Reactor would rethrow the error itself
				sink.error(new NoTrayException("AWT could not be loaded: " + ex));
			}
		}));
	}
}
