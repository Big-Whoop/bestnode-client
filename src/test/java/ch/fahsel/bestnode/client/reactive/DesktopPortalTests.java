package ch.fahsel.bestnode.client.reactive;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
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
import org.junit.jupiter.api.io.TempDir;

/** ADR 1007: on Linux the client asks the XDG desktop portal on the session bus to open the web UI. */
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
	void asksThePortalToOpenTheAddress() throws Exception {
		DesktopPortal.Answer answer = withBus(List.of(signal(), reply(2, 1, null), reply(2, 2, null)));

		assertThat(answer).isEqualTo(new DesktopPortal.Answer(false, ""));
	}

	@Test
	void reportsThePortalsError() throws Exception {
		DesktopPortal.Answer answer = withBus(
				List.of(reply(2, 1, null), reply(3, 2, "org.freedesktop.DBus.Error.ServiceUnknown")));

		assertThat(answer).isEqualTo(new DesktopPortal.Answer(true, "org.freedesktop.DBus.Error.ServiceUnknown"));
	}

	/** Opens the web UI's address with a bus that answers with the messages, and checks what the client sent. */
	private DesktopPortal.Answer withBus(List<byte[]> answers) throws Exception {
		Path socket = folder.resolve("bus");
		try (ServerSocketChannel server = ServerSocketChannel.open(java.net.StandardProtocolFamily.UNIX)) {
			server.bind(UnixDomainSocketAddress.of(socket));
			CompletableFuture<List<String>> received = CompletableFuture.supplyAsync(() -> serve(server, answers));

			DesktopPortal.Answer answer = DesktopPortal.open(socket, URI.create("http://localhost:8357/#/setup"));

			List<String> messages = received.get(10, TimeUnit.SECONDS);
			assertThat(messages.get(0)).startsWith("\0AUTH EXTERNAL ").endsWith("\r\n");
			assertThat(messages.get(1)).isEqualTo("BEGIN\r\n");
			assertThat(messages.get(2)).contains("Hello");
			assertThat(messages.get(3)).contains("/org/freedesktop/portal/desktop", "org.freedesktop.portal.OpenURI",
					"OpenURI", "org.freedesktop.portal.Desktop", "ssa{sv}", "http://localhost:8357/#/setup");
			return answer;
		}
	}

	private static List<String> serve(ServerSocketChannel server, List<byte[]> answers) {
		try (SocketChannel client = server.accept()) {
			List<String> received = new ArrayList<>();
			received.add(line(client));
			client.write(ByteBuffer.wrap("OK 0123456789abcdef\r\n".getBytes(StandardCharsets.US_ASCII)));
			received.add(line(client));
			received.add(message(client));
			received.add(message(client));
			for (byte[] answer : answers) {
				client.write(ByteBuffer.wrap(answer));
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
			client.read(one);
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
		return new String(fixed.array(), StandardCharsets.ISO_8859_1) + new String(rest.array(), StandardCharsets.ISO_8859_1);
	}

	private static ByteBuffer read(SocketChannel client, int length) throws IOException {
		ByteBuffer buffer = ByteBuffer.allocate(length);
		while (buffer.hasRemaining() && client.read(buffer) >= 0) {
			// reads on
		}
		return buffer;
	}

	/** A method return (2) or error (3) for the serial, without a body. */
	private static byte[] reply(int type, int replySerial, String errorName) {
		DesktopPortal.Marshal fields = new DesktopPortal.Marshal();
		fields.align(8);
		fields.bytes(5);
		fields.signature("u");
		fields.uint32(replySerial);
		if (errorName != null) {
			fields.field((byte) 4, "s", errorName);
		}
		return message(type, fields);
	}

	/** A signal the client is not waiting for, as the bus sends NameAcquired after Hello. */
	private static byte[] signal() {
		DesktopPortal.Marshal fields = new DesktopPortal.Marshal();
		fields.field((byte) 1, "o", "/org/freedesktop/DBus");
		fields.field((byte) 3, "s", "NameAcquired");
		fields.field((byte) 8, "g", "s");
		DesktopPortal.Marshal body = new DesktopPortal.Marshal();
		body.string(":1.1");
		return message(4, fields, body.toByteArray());
	}

	private static byte[] message(int type, DesktopPortal.Marshal fields) {
		return message(type, fields, new byte[0]);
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
