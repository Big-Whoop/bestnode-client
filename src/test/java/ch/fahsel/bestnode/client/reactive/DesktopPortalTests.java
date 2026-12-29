package ch.fahsel.bestnode.client.reactive;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.client.reactive.dbus.OpenUri;
import ch.fahsel.bestnode.client.reactive.dbus.PortalRequest;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.freedesktop.dbus.DBusPath;
import org.freedesktop.dbus.bin.EmbeddedDBusDaemon;
import org.freedesktop.dbus.connections.impl.DBusConnection;
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder;
import org.freedesktop.dbus.exceptions.DBusException;
import org.freedesktop.dbus.types.UInt32;
import org.freedesktop.dbus.types.Variant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * ADR 1007: on Linux the client asks the XDG desktop portal on the session bus to open the web UI; since ADR 1008
 * through dbus-java, here on its embedded bus daemon with a fake portal.
 */
@Timeout(30)
class DesktopPortalTests {

	private static final URI SETUP = URI.create("http://localhost:8357/#/setup");

	private static final Duration WAIT = Duration.ofSeconds(10);

	@TempDir
	Path folder;

	private EmbeddedDBusDaemon daemon;

	private String address;

	private DBusConnection portalSide;

	@BeforeEach
	void startBus() throws Exception {
		address = "unix:path=" + folder.resolve("bus");
		daemon = new EmbeddedDBusDaemon(address + ",listen=true");
		daemon.startInBackgroundAndWait(10_000);
		portalSide = DBusConnectionBuilder.forAddress(address).withShared(false).build();
	}

	@AfterEach
	void stopBus() throws Exception {
		portalSide.close();
		daemon.close();
	}

	@Test
	void findsTheSessionBus() throws IOException {
		assertThat(DesktopPortal.sessionBus(Map.of("DBUS_SESSION_BUS_ADDRESS", "unix:path=/run/user/1000/bus")))
			.contains(Path.of("/run/user/1000/bus"));
		assertThat(DesktopPortal.sessionBus(Map.of("DBUS_SESSION_BUS_ADDRESS",
				"tcp:host=localhost,port=1;unix:guid=1,path=/tmp/my%20bus,x=y")))
			.contains(Path.of("/tmp/my bus"));

		// an abstract socket cannot be opened from Java: the usual socket in the runtime folder, if it is there
		Path runtime = Files.createDirectory(folder.resolve("runtime"));
		Map<String, String> abstractOnly = Map.of("DBUS_SESSION_BUS_ADDRESS", "unix:abstract=/tmp/dbus-x",
				"XDG_RUNTIME_DIR", runtime.toString());
		assertThat(DesktopPortal.sessionBus(abstractOnly)).isEmpty();
		Files.createFile(runtime.resolve("bus"));
		assertThat(DesktopPortal.sessionBus(abstractOnly)).contains(runtime.resolve("bus"));
		assertThat(DesktopPortal.sessionBus(Map.of())).isEmpty();
	}

	@Test
	void namesTheRequestAsThePortalDoes() {
		assertThat(DesktopPortal.requestPath(":1.42")).isEqualTo("/org/freedesktop/portal/desktop/request/1_42/bestnode");
	}

	/** Repeated, as the signal and the return race each other: a second answer was dropped in about every fourth run. */
	@RepeatedTest(10)
	void opensWhenThePortalRespondsEvenBeforeItsReturn() throws DBusException {
		FakePortal portal = portal(true, 0);

		DesktopPortal.Answer answer = DesktopPortal.open(address, SETUP).block(WAIT);

		assertThat(answer).isEqualTo(new DesktopPortal.Answer(true, ""));
		assertThat(portal.asked()).containsExactly("http://localhost:8357/#/setup handle_token=bestnode");
	}

	@Test
	void followsThePathThePortalReturns() throws DBusException {
		portal(false, 1);

		DesktopPortal.Answer answer = DesktopPortal.open(address, SETUP).block(WAIT);

		assertThat(answer).isEqualTo(new DesktopPortal.Answer(false, "the user cancelled"));
	}

	@Test
	void reportsAMissingPortal() {
		DesktopPortal.Answer answer = DesktopPortal.open(address, SETUP).block(WAIT);

		assertThat(answer.opened()).isFalse();
		assertThat(answer.reason()).startsWith("ServiceUnknown: ");
	}

	@Test
	void reportsABusThatIsNotThere() {
		DesktopPortal.Answer answer = DesktopPortal.open("unix:path=" + folder.resolve("none"), SETUP).block(WAIT);

		assertThat(answer.opened()).isFalse();
		assertThat(answer.reason()).startsWith("the session bus could not be reached");
	}

	/**
	 * A portal that responds with the code: on the path named by the caller's bus name before it returns that path,
	 * or after returning a path of its own.
	 */
	private FakePortal portal(boolean early, long code) throws DBusException {
		FakePortal portal = new FakePortal(portalSide, early, code, new CopyOnWriteArrayList<>());
		portalSide.exportObject(OpenUri.PATH, portal);
		portalSide.requestBusName(OpenUri.NAME);
		return portal;
	}

	private record FakePortal(DBusConnection connection, boolean early, long code, List<String> asked)
			implements OpenUri {

		@Override
		public DBusPath openUri(String parentWindow, String uri, Map<String, Variant<?>> options) {
			asked.add(uri + " handle_token=" + options.get("handle_token").getValue());
			try {
				if (early) {
					String path = DesktopPortal.requestPath(DBusConnection.getCallInfo().getSource());
					connection.sendMessage(new PortalRequest.Response(path, new UInt32(code), Map.of()));
					return new DBusPath(path);
				}
				String path = "/org/freedesktop/portal/desktop/request/elsewhere/7";
				Thread.ofVirtual().start(() -> {
					try {
						Thread.sleep(200);
						connection.sendMessage(new PortalRequest.Response(path, new UInt32(code), Map.of()));
					}
					catch (DBusException | InterruptedException ex) {
						throw new IllegalStateException(ex);
					}
				});
				return new DBusPath(path);
			}
			catch (DBusException ex) {
				throw new IllegalStateException(ex);
			}
		}

		@Override
		public String getObjectPath() {
			return PATH;
		}
	}
}
