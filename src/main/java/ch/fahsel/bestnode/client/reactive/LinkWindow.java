package ch.fahsel.bestnode.client.reactive;

import java.awt.AWTError;
import java.awt.BorderLayout;
import java.awt.EventQueue;
import java.awt.FlowLayout;
import java.awt.Frame;
import java.awt.GraphicsEnvironment;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.WindowConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

/**
 * A small window with the web UI's address, for a desktop on which no browser could be opened (ADR 1010): the user
 * copies the link into a browser. It is the last way to reach the user before the log. One window at a time: a second
 * call shows the address in the open one. AWT wants its components touched on its event thread, so every change goes
 * there with {@code EventQueue.invokeLater}; closing the client disposes the window, so that no AWT object keeps this
 * version's classes after the update launcher switched to another (ADR 1005).
 */
@SchedulerWrapper
final class LinkWindow implements AutoCloseable {

	private static final Logger LOG = LoggerFactory.getLogger(LinkWindow.class);

	/** The window while shown, with its address field. */
	private record Shown(JFrame frame, JTextField link, JButton copy) {
	}

	private final Set<Shown> shown = ConcurrentHashMap.newKeySet();

	/** Set by {@link #close()}: a show still queued on the event thread then creates no window. */
	private volatile boolean closed;

	private final Map<String, String> environment;

	/** @param environment the client's environment variables, which say whether a display is there on Linux */
	LinkWindow(Map<String, String> environment) {
		this.environment = environment;
	}

	/**
	 * Shows the window with the address, or the open one with the new address. Emits false when this machine has no
	 * display to show it on, or AWT cannot be loaded here.
	 */
	Mono<Boolean> show(URI address) {
		return Mono.create(sink -> {
			if (!display()) {
				sink.success(false);
				return;
			}
			AtomicBoolean cancelled = new AtomicBoolean();
			sink.onCancel(() -> cancelled.set(true));
			try {
				EventQueue.invokeLater(() -> sink.success(!cancelled.get() && onEventThread(address.toString())));
			}
			catch (AWTError | InternalError | LinkageError | RuntimeException ex) {
				LOG.debug("No window can be shown on this machine", ex);
				sink.success(false);
			}
		});
	}

	/** Whether a display may be there: never when AWT is headless; on Linux only with X11 or Wayland. */
	boolean display() {
		try {
			if (GraphicsEnvironment.isHeadless()) {
				return false;
			}
		}
		catch (AWTError | InternalError | LinkageError ex) {
			LOG.debug("AWT cannot be loaded on this machine", ex);
			return false;
		}
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		return !os.startsWith("linux") || present("DISPLAY") || present("WAYLAND_DISPLAY");
	}

	private boolean present(String variable) {
		String value = environment.get(variable);
		return value != null && !value.isBlank();
	}

	private boolean onEventThread(String address) {
		try {
			if (closed) {
				return false;
			}
			Shown open = shown.stream().findFirst().orElse(null);
			if (open == null) {
				open = create();
			}
			open.frame().setExtendedState(Frame.NORMAL);
			open.copy().setText("Copy link");
			open.link().setText(address);
			open.link().selectAll();
			open.frame().setVisible(true);
			open.frame().toFront();
			open.link().requestFocusInWindow();
			return true;
		}
		catch (AWTError | InternalError | LinkageError | RuntimeException ex) {
			LOG.debug("The window with the web UI's address could not be shown", ex);
			return false;
		}
	}

	private Shown create() {
		JFrame frame = new JFrame("BestNode Client");
		frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
		try {
			frame.setIconImages(TrayImages.read().stream().map(TrayImages::image).toList());
		}
		catch (RuntimeException ex) {
			LOG.debug("The window shows no icon", ex);
		}
		JTextField link = new JTextField(34);
		link.setEditable(false);
		JButton copy = new JButton("Copy link");
		copy.addActionListener(event -> {
			Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(link.getText()), null);
			copy.setText("Copied");
		});
		JButton close = new JButton("Close");
		close.addActionListener(event -> frame.dispose());
		JPanel text = new JPanel(new BorderLayout(0, 8));
		text.add(new JLabel("<html>BestNode could not open a browser on this desktop.<br>"
				+ "Open this address in your browser to reach the client:</html>"), BorderLayout.NORTH);
		text.add(link, BorderLayout.CENTER);
		JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
		buttons.add(copy);
		buttons.add(close);
		JPanel content = new JPanel(new BorderLayout(0, 12));
		content.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
		content.add(text, BorderLayout.CENTER);
		content.add(buttons, BorderLayout.SOUTH);
		frame.setContentPane(content);
		frame.pack();
		frame.setLocationRelativeTo(null);
		frame.getRootPane().setDefaultButton(copy);
		Shown added = new Shown(frame, link, copy);
		shown.add(added);
		frame.addWindowListener(new WindowAdapter() {

			@Override
			public void windowClosed(WindowEvent event) {
				shown.remove(added);
			}
		});
		return added;
	}

	/** Disposes the window still shown, on the closing thread: the event thread may not run any more. */
	@Override
	public void close() {
		closed = true;
		for (Shown window : List.copyOf(shown)) {
			shown.remove(window);
			try {
				window.frame().dispose();
			}
			catch (RuntimeException ex) {
				LOG.debug("The window with the web UI's address did not close cleanly", ex);
			}
		}
	}
}
