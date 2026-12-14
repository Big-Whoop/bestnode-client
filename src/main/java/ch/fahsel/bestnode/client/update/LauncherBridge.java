package ch.fahsel.bestnode.client.update;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * The installation's launcher (client ADR 1005), as the client sees it: whether it started this client, which version
 * it started, and its switch. The launcher is on the system class path and this client in a class loader of its own,
 * so the switch is called through reflection.
 */
@Component
public class LauncherBridge {

	static final String LAUNCHER = "ch.fahsel.bestnode.launcher.Launcher";

	static final String VERSION_PROPERTY = "bestnode.launcher.version";

	static final String FOLDER_PROPERTY = "bestnode.launcher.folder";

	static final String BUNDLED = "bundled";

	/** Whether the launcher started this client, so that it can switch versions. */
	public boolean present() {
		return System.getProperty(VERSION_PROPERTY) != null;
	}

	/** The version folder the launcher started, empty for the installation's own jar or without the launcher. */
	public Optional<String> startedVersion() {
		String version = System.getProperty(VERSION_PROPERTY);
		return version == null || BUNDLED.equals(version) ? Optional.empty() : Optional.of(version);
	}

	/** The launcher's app folder, empty without the launcher. */
	public Optional<Path> folder() {
		return Optional.ofNullable(System.getProperty(FOLDER_PROPERTY)).map(Path::of);
	}

	/** Gives the launcher what closes this client when the JVM ends; nothing without the launcher. */
	public void closeOnExit(Runnable close) {
		if (!present()) {
			return;
		}
		try {
			ClassLoader.getSystemClassLoader()
				.loadClass(LAUNCHER)
				.getMethod("closeOnExit", Runnable.class)
				.invoke(null, close);
		}
		catch (ReflectiveOperationException ex) {
			throw new UpdateException("the launcher cannot be reached: " + ex, ex);
		}
	}

	/**
	 * Asks the launcher to switch to the version it chooses now; it runs {@code close} on its own thread first.
	 *
	 * @throws UpdateException when no launcher started this client
	 */
	public void switchVersion(Runnable close) {
		if (!present()) {
			throw new UpdateException("only the installed client can switch versions; this one runs without its launcher");
		}
		try {
			ClassLoader.getSystemClassLoader()
				.loadClass(LAUNCHER)
				.getMethod("switchVersion", Runnable.class)
				.invoke(null, close);
		}
		catch (InvocationTargetException ex) {
			throw new UpdateException("the launcher refused the switch: " + ex.getCause(), ex.getCause());
		}
		catch (ReflectiveOperationException ex) {
			throw new UpdateException("the launcher cannot be reached: " + ex, ex);
		}
	}
}
