package ch.fahsel.bestnode.client.reactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.URI;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** ADR 1007: on Linux the client asks the XDG desktop portal on the session bus to open the web UI. */
@Timeout(30)
class DesktopPortalTests {

	@TempDir
	Path folder;

	@Test
	void findsTheSessionBus() throws IOException {
		assertThat(DesktopPortal.sessionBus(Map.of("DBUS_SESSION_BUS_ADDRESS", "unix:path=/run/user/1000/bus")))
			.contains(Path.of("/run/user/1000/bus"));
		assertThat(DesktopPortal.sessionBus(Map.of("DBUS_SESSION_BUS_ADDRESS",
				"tcp:host=localhost,port=1;unix:guid=1,path=/tmp/my%20bus,x=y")))
			.contains(Path.of("/tmp/my bus"));

		// an abstract socket cannot be opened from Java: the usual socket in the runtime folder, if it is there
		Map<String, String> abstractOnly = Map.of("DBUS_SESSION_BUS_ADDRESS", "unix:abstract=/tmp/dbus-x",
				"XDG_RUNTIME_DIR", folder.toString());
		assertThat(DesktopPortal.sessionBus(abstractOnly)).isEmpty();
		Files.createFile(folder.resolve("bus"));
		assertThat(DesktopPortal.sessionBus(abstractOnly)).contains(folder.resolve("bus"));
		assertThat(DesktopPortal.sessionBus(Map.of())).isEmpty();
	}

	@Test
	void writesMethodCallsAsTheBusReadsThem() {
		// a Hello as written here and accepted by dbus-daemon 1.14
		assertThat(HexFormat.of()
			.formatHex(DesktopPortal.call(1, "/org/freedesktop/DBus", "org.freedesktop.DBus", "Hello",
					"org.freedesktop.DBus", "", new DesktopPortal.Marshal())))
			.isEqualTo("6c01000100000000010000006d00000001016f00150000002f6f72672f667265656465736b746f702f4442757300"
					+ "000002017300140000006f72672e667265656465736b746f702e4442757300000000030173000500000048656c6c"
					+ "6f00000006017300140000006f72672e667265656465736b746f702e4442757300000000");
	}

	@Test
	void writesTheHandleTokenAsAnOption() {
		// "", the address, then a{sv}: length 33, padding to 8, {"handle_token", <"bestnode">}
		assertThat(HexFormat.of().formatHex(DesktopPortal.openUri(URI.create("http://x/")).toByteArray()))
			.isEqualTo("000000000000000009000000687474703a2f2f782f0000002100000000000000"
					+ "0c00000068616e646c655f746f6b656e000173000800000062657374" + "6e6f646500");
	}

	@Test
	void namesTheRequestAsThePortalDoes() {
		assertThat(DesktopPortal.requestPath(":1.42")).isEqualTo("/org/freedesktop/portal/desktop/request/1_42/bestnode");
	}

	@Test
	void opensWhenThePortalResponds() throws Exception {
		DesktopPortal.Answer answer = withBus(List.of(signal(), reply(1, ":1.42")), List.of(reply(2, null)),
				List.of(reply(3, REQUEST), response(REQUEST + "-other", 2), response(REQUEST, 0)));

		assertThat(answer).isEqualTo(new DesktopPortal.Answer(true, ""));
	}

	@Test
	void takesAResponseThatComesBeforeTheReturn() throws Exception {
		DesktopPortal.Answer answer = withBus(List.of(reply(1, ":1.42")), List.of(reply(2, null)),
				List.of(response(REQUEST, 1), reply(3, REQUEST)));

		assertThat(answer).isEqualTo(new DesktopPortal.Answer(false, "the user cancelled"));
	}

	@Test
	void reportsThePortalsError() throws Exception {
		DesktopPortal.Answer answer = withBus(List.of(reply(1, ":1.42")), List.of(reply(2, null)),
				List.of(error(3, "org.freedesktop.DBus.Error.ServiceUnknown")));

		assertThat(answer).isEqualTo(new DesktopPortal.Answer(false, "org.freedesktop.DBus.Error.ServiceUnknown"));
	}

	@Test
	void failsOnAMalformedMessage() {
		ByteBuffer fields = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
		fields.put(0, (byte) 1).put(1, (byte) 1).put(2, (byte) 'o').putInt(4, 1000);

		assertThatThrownBy(() -> DesktopPortal.message((byte) 2, fields, 16)).isInstanceOf(IOException.class);
	}

	private static final String REQUEST = "/org/freedesktop/portal/desktop/request/1_42/bestnode";

	/**
	 * Opens the web UI's address with a fake bus that answers each of the client's three method calls with the
	 * messages given for it, and checks what the client sent.
	 */
	@SafeVarargs
	private DesktopPortal.Answer withBus(List<byte[]>... answers) throws Exception {
		Path socket = folder.resolve("bus");
		try (ServerSocketChannel server = ServerSocketChannel.open(StandardProtocolFamily.UNIX)) {
			server.bind(UnixDomainSocketAddress.of(socket));
			CompletableFuture<List<String>> received = CompletableFuture.supplyAsync(() -> serve(server, answers));

			DesktopPortal.Answer answer = DesktopPortal.open(socket, URI.create("http://localhost:8357/#/setup"));

			List<String> messages = received.get(10, TimeUnit.SECONDS);
			assertThat(messages.get(0)).isEqualTo("\0AUTH EXTERNAL\r\n");
			assertThat(messages.get(1)).isEqualTo("DATA\r\n");
			assertThat(messages.get(2)).isEqualTo("BEGIN\r\n");
			assertThat(messages.get(3)).contains("Hello");
			assertThat(messages.get(4)).contains("AddMatch",
					"type='signal',interface='org.freedesktop.portal.Request',member='Response'");
			assertThat(messages.get(5)).contains("/org/freedesktop/portal/desktop", "org.freedesktop.portal.OpenURI",
					"OpenURI", "org.freedesktop.portal.Desktop", "ssa{sv}", "http://localhost:8357/#/setup",
					"handle_token", "bestnode");
			return answer;
		}
	}

	private static List<String> serve(ServerSocketChannel server, List<byte[]>[] answers) {
		try (SocketChannel client = server.accept()) {
			List<String> received = new ArrayList<>();
			received.add(line(client));
			client.write(ByteBuffer.wrap("DATA\r\n".getBytes(StandardCharsets.US_ASCII)));
			received.add(line(client));
			client.write(ByteBuffer.wrap("OK 0123456789abcdef\r\n".getBytes(StandardCharsets.US_ASCII)));
			received.add(line(client));
			for (List<byte[]> step : answers) {
				received.add(message(client));
				for (byte[] answer : step) {
					client.write(ByteBuffer.wrap(answer));
				}
			}
			return received;
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static String line(SocketChannel client) throws IOException {
		ByteArrayOutputStream line = new ByteArrayOutputStream();
		ByteBuffer one = ByteBuffer.allocate(1);
		do {
			one.clear();
			if (client.read(one) < 0) {
				throw new IOException("closed after " + line);
			}
			line.write(one.get(0));
		}
		while (one.get(0) != '\n');
		return line.toString(StandardCharsets.US_ASCII);
	}

	private static String message(SocketChannel client) throws IOException {
		ByteBuffer fixed = read(client, 16).order(ByteOrder.LITTLE_ENDIAN);
		int body = fixed.getInt(4);
		int fields = (fixed.getInt(12) + 7) / 8 * 8;
		ByteBuffer rest = read(client, fields + body);
		return new String(fixed.array(), StandardCharsets.ISO_8859_1)
				+ new String(rest.array(), StandardCharsets.ISO_8859_1);
	}

	private static ByteBuffer read(SocketChannel client, int length) throws IOException {
		ByteBuffer buffer = ByteBuffer.allocate(length);
		while (buffer.hasRemaining()) {
			if (client.read(buffer) < 0) {
				throw new IOException("closed");
			}
		}
		return buffer;
	}

	/** A method return for the serial, with a string or object path as its body if there is one. */
	private static byte[] reply(int replySerial, String value) {
		DesktopPortal.Marshal fields = replySerial(replySerial);
		DesktopPortal.Marshal body = new DesktopPortal.Marshal();
		if (value != null) {
			fields.field((byte) 8, "g", value.startsWith("/") ? "o" : "s");
			body.string(value);
		}
		return message(2, fields, body.toByteArray());
	}

	private static byte[] error(int replySerial, String errorName) {
		DesktopPortal.Marshal fields = replySerial(replySerial);
		fields.field((byte) 4, "s", errorName);
		return message(3, fields, new byte[0]);
	}

	private static DesktopPortal.Marshal replySerial(int replySerial) {
		DesktopPortal.Marshal fields = new DesktopPortal.Marshal();
		fields.bytes(5);
		fields.signature("u");
		fields.uint32(replySerial);
		return fields;
	}

	/** The portal's Response on the request's path: the code, then the results, here none. */
	private static byte[] response(String path, int code) {
		DesktopPortal.Marshal fields = new DesktopPortal.Marshal();
		fields.field((byte) 1, "o", path);
		fields.field((byte) 2, "s", "org.freedesktop.portal.Request");
		fields.field((byte) 3, "s", "Response");
		fields.field((byte) 8, "g", "ua{sv}");
		DesktopPortal.Marshal body = new DesktopPortal.Marshal();
		body.uint32(code);
		body.uint32(0);
		body.align(8);
		return message(4, fields, body.toByteArray());
	}

	/** A signal the client is not waiting for, as the bus sends NameAcquired after Hello. */
	private static byte[] signal() {
		DesktopPortal.Marshal fields = new DesktopPortal.Marshal();
		fields.field((byte) 1, "o", "/org/freedesktop/DBus");
		fields.field((byte) 3, "s", "NameAcquired");
		fields.field((byte) 8, "g", "s");
		DesktopPortal.Marshal body = new DesktopPortal.Marshal();
		body.string(":1.42");
		return message(4, fields, body.toByteArray());
	}

	private static byte[] message(int type, DesktopPortal.Marshal fields, byte[] body) {
		DesktopPortal.Marshal message = new DesktopPortal.Marshal();
		message.bytes('l', type, 0, 1);
		message.uint32(body.length);
		message.uint32(7);
		byte[] array = fields.toByteArray();
		message.uint32(array.length);
		message.raw(array);
		message.align(8);
		message.raw(body);
		return message.toByteArray();
	}
}
