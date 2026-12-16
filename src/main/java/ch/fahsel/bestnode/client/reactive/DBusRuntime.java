package ch.fahsel.bestnode.client.reactive;

import java.util.List;

/**
 * What dbus-java needs of the Java runtime: on Linux it reads the user's id for SASL EXTERNAL with {@code
 * com.sun.security.auth.module.UnixSystem} from the module {@code jdk.security.auth}, and the socket's peer credentials
 * through {@code jdk.net}. A package whose jlink runtime lacks one fails with a {@link LinkageError} when connecting;
 * the tray icon and the desktop portal then tell this instead of failing (ADR 1008, ADR 1010).
 */
final class DBusRuntime {

	/** The modules of the JDK dbus-java needs beyond what the client's own code uses. */
	static final List<String> MODULES = List.of("jdk.net", "jdk.security.auth");

	private DBusRuntime() {
	}

	/** Why the session bus cannot be reached with this runtime, for the log. */
	static String missing(LinkageError error) {
		return "this package's Java runtime lacks what D-Bus needs (" + error.getMessage() + "); install the current "
				+ "AppImage, whose runtime has it";
	}
}
