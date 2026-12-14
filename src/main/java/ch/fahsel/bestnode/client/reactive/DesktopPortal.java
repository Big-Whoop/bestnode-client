package ch.fahsel.bestnode.client.reactive;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;

/**
 * Opens an address with the desktop's own handler through the XDG desktop portal, {@code
 * org.freedesktop.portal.OpenURI}, on the session D-Bus (ADR 1007). On Linux, Java's {@code Desktop} opens a browser
 * only when its runtime finds GTK; the packaged runtime of the AppImage does not on every distribution, while the
 * portal runs on every current desktop. The client speaks the few messages it needs itself over the bus's Unix
 * socket, so it starts no process. The calls block: {@link LocalMachine} runs them on its virtual threads.
 */
final class DesktopPortal {

	/** Whether the portal opened the address; else why not, for the log. */
	record Answer(boolean opened, String reason) {
	}

	/** A message read from the bus: the header fields the client needs and the body. */
	record Message(byte type, long replySerial, String path, String interfaceName, String member, String errorName,
			ByteBuffer body) {
	}

	private static final byte METHOD_CALL = 1;

	private static final byte METHOD_RETURN = 2;

	private static final byte ERROR = 3;

	private static final byte SIGNAL = 4;

	private static final byte FIELD_PATH = 1;

	private static final byte FIELD_INTERFACE = 2;

	private static final byte FIELD_MEMBER = 3;

	private static final byte FIELD_ERROR_NAME = 4;

	private static final byte FIELD_REPLY_SERIAL = 5;

	private static final byte FIELD_DESTINATION = 6;

	private static final byte FIELD_SIGNATURE = 8;

	private static final String REQUEST = "org.freedesktop.portal.Request";

	/** The token that names the portal's request; unique per connection, which is all the portal asks. */
	private static final String TOKEN = "bestnode";

	/** The longest message the client reads; the bus allows more, but its answers here are a few hundred bytes. */
	private static final int LONGEST_MESSAGE = 1 << 20;

	private DesktopPortal() {
	}

	/**
	 * The session bus's socket from {@code DBUS_SESSION_BUS_ADDRESS}, else the usual {@code $XDG_RUNTIME_DIR/bus}.
	 * Empty when neither names a socket file: abstract sockets, which only old setups use, are not supported.
	 */
	static Optional<Path> sessionBus(Map<String, String> environment) {
		String address = environment.get("DBUS_SESSION_BUS_ADDRESS");
		if (address != null) {
			for (String entry : address.split(";")) {
				if (!entry.startsWith("unix:")) {
					continue;
				}
				for (String pair : entry.substring("unix:".length()).split(",")) {
					if (pair.startsWith("path=")) {
						return Optional.of(Path.of(unescape(pair.substring("path=".length()))));
					}
				}
			}
		}
		String runtime = environment.get("XDG_RUNTIME_DIR");
		if (runtime != null && !runtime.isBlank()) {
			Path bus = Path.of(runtime, "bus");
			if (Files.exists(bus)) {
				return Optional.of(bus);
			}
		}
		return Optional.empty();
	}

	/**
	 * Asks the portal on the bus at the socket to open the address and waits for its response: the portal may first
	 * ask the user for the application, and it ends a request whose sender has left the bus.
	 */
	static Answer open(Path bus, URI address) throws IOException {
		try (SocketChannel channel = SocketChannel.open(UnixDomainSocketAddress.of(bus))) {
			authenticate(channel);
			write(channel, call(1, "/org/freedesktop/DBus", "org.freedesktop.DBus", "Hello", "org.freedesktop.DBus",
					"", new Marshal()));
			String name = readReplyTo(channel, 1).body().map(DesktopPortal::string).orElse("");
			Marshal match = new Marshal();
			match.string("type='signal',interface='" + REQUEST + "',member='Response'");
			write(channel, call(2, "/org/freedesktop/DBus", "org.freedesktop.DBus", "AddMatch", "org.freedesktop.DBus",
					"s", match));
			Optional<String> refused = readReplyTo(channel, 2).error();
			if (refused.isPresent()) {
				return new Answer(false, "the session bus refused to pass on the response: " + refused.get());
			}
			write(channel, call(3, "/org/freedesktop/portal/desktop", "org.freedesktop.portal.OpenURI", "OpenURI",
					"org.freedesktop.portal.Desktop", "ssa{sv}", openUri(address)));
			// the request's path, as the portal names it from the client's bus name and the token; its return names
			// the path it actually uses, and its response may come before that return
			String request = requestPath(name);
			while (true) {
				Message message = read(channel);
				if (message.replySerial() == 3 && message.type() == ERROR) {
					return new Answer(false, message.errorName());
				}
				if (message.replySerial() == 3 && message.type() == METHOD_RETURN) {
					request = string(message.body());
				}
				else if (message.type() == SIGNAL && REQUEST.equals(message.interfaceName())
						&& "Response".equals(message.member()) && request.equals(message.path())) {
					long code = Integer.toUnsignedLong(message.body().getInt(0));
					return code == 0 ? new Answer(true, "")
							: new Answer(false, code == 1 ? "the user cancelled" : "the portal could not open it");
				}
			}
		}
	}

	/** The body of OpenURI: no parent window, the address, and the handle token as the only option. */
	static Marshal openUri(URI address) {
		Marshal body = new Marshal();
		body.string("");
		body.string(address.toString());
		// a{sv} with one entry; the entries start 8-aligned, so they are marshalled on their own from 0, and the
		// array's length counts them without the padding after the length
		Marshal entries = new Marshal();
		entries.string("handle_token");
		entries.signature("s");
		entries.string(TOKEN);
		byte[] encoded = entries.toByteArray();
		body.uint32(encoded.length);
		body.align(8);
		body.raw(encoded);
		return body;
	}

	/** The path the portal gives the request of the client with the bus name, by the portal's documented scheme. */
	static String requestPath(String name) {
		String sender = (name.startsWith(":") ? name.substring(1) : name).replace('.', '_');
		return "/org/freedesktop/portal/desktop/request/" + sender + "/" + TOKEN;
	}

	/** SASL EXTERNAL; the bus takes the user from the socket's credentials, so the client names none. */
	private static void authenticate(SocketChannel channel) throws IOException {
		channel.write(ByteBuffer.wrap("\0AUTH EXTERNAL\r\n".getBytes(StandardCharsets.US_ASCII)));
		String reply = readLine(channel);
		if (reply.equals("DATA")) {
			channel.write(ByteBuffer.wrap("DATA\r\n".getBytes(StandardCharsets.US_ASCII)));
			reply = readLine(channel);
		}
		if (!reply.startsWith("OK ")) {
			throw new IOException("The session bus refused the authentication: " + reply);
		}
		channel.write(ByteBuffer.wrap("BEGIN\r\n".getBytes(StandardCharsets.US_ASCII)));
	}

	private static String readLine(SocketChannel channel) throws IOException {
		ByteArrayOutputStream line = new ByteArrayOutputStream();
		ByteBuffer one = ByteBuffer.allocate(1);
		while (line.size() < 512) {
			one.clear();
			if (channel.read(one) < 0) {
				throw new IOException("The session bus closed the connection while authenticating");
			}
			byte next = one.get(0);
			if (next == '\n') {
				return line.toString(StandardCharsets.US_ASCII).strip();
			}
			line.write(next);
		}
		throw new IOException("The session bus answered the authentication with an overlong line");
	}

	/** A method call with the given serial; the body, if any, is already marshalled from an 8-aligned start. */
	static byte[] call(int serial, String path, String interfaceName, String member, String destination,
			String signature, Marshal body) {
		Marshal message = new Marshal();
		message.bytes('l', METHOD_CALL, 0, 1);
		byte[] content = body.toByteArray();
		message.uint32(content.length);
		message.uint32(serial);
		Marshal fields = new Marshal();
		fields.field(FIELD_PATH, "o", path);
		fields.field(FIELD_INTERFACE, "s", interfaceName);
		fields.field(FIELD_MEMBER, "s", member);
		fields.field(FIELD_DESTINATION, "s", destination);
		if (!signature.isEmpty()) {
			fields.field(FIELD_SIGNATURE, "g", signature);
		}
		byte[] array = fields.toByteArray();
		// the fields' array starts at offset 16, which is 8-aligned, so the fields' own alignment carries over
		message.uint32(array.length);
		message.raw(array);
		message.align(8);
		message.raw(content);
		return message.toByteArray();
	}

	private static void write(SocketChannel channel, byte[] message) throws IOException {
		ByteBuffer buffer = ByteBuffer.wrap(message);
		while (buffer.hasRemaining()) {
			channel.write(buffer);
		}
	}

	/** The return of a method call: its body, or the name of the error. */
	record Reply(Optional<ByteBuffer> body, Optional<String> error) {
	}

	/** Reads messages up to the return or the error for the serial; signals before it are passed over. */
	private static Reply readReplyTo(SocketChannel channel, long serial) throws IOException {
		while (true) {
			Message message = read(channel);
			if (message.replySerial() == serial && message.type() == METHOD_RETURN) {
				return new Reply(Optional.of(message.body()), Optional.empty());
			}
			if (message.replySerial() == serial && message.type() == ERROR) {
				return new Reply(Optional.empty(), Optional.of(message.errorName()));
			}
		}
	}

	/** Reads one message. */
	private static Message read(SocketChannel channel) throws IOException {
		ByteBuffer fixed = readFully(channel, 16);
		ByteOrder order = switch (fixed.get(0)) {
			case 'l' -> ByteOrder.LITTLE_ENDIAN;
			case 'B' -> ByteOrder.BIG_ENDIAN;
			default -> throw new IOException("The session bus sent a message of unknown byte order");
		};
		fixed.order(order);
		long bodyLength = Integer.toUnsignedLong(fixed.getInt(4));
		long fieldsLength = Integer.toUnsignedLong(fixed.getInt(12));
		long headerRest = (fieldsLength + 7) / 8 * 8;
		if (headerRest + bodyLength > LONGEST_MESSAGE) {
			throw new IOException("The session bus sent a message longer than " + LONGEST_MESSAGE + " bytes");
		}
		ByteBuffer rest = readFully(channel, (int) (headerRest + bodyLength)).order(order);
		return message(fixed.get(1), rest, (int) fieldsLength);
	}

	/**
	 * A message from its type and what follows the fixed part: the header fields, which start at offset 16 of the
	 * message and so at 0 here, then the body at the next multiple of 8.
	 */
	static Message message(byte type, ByteBuffer rest, int fieldsLength) throws IOException {
		try {
			long replySerial = -1;
			String path = "";
			String interfaceName = "";
			String member = "";
			String errorName = "";
			int position = 0;
			while (position < fieldsLength) {
				position = align(position, 8);
				byte code = rest.get(position);
				int signatureLength = Byte.toUnsignedInt(rest.get(position + 1));
				String signature = text(rest, position + 2, signatureLength);
				position += 2 + signatureLength + 1;
				switch (signature) {
					case "u" -> {
						position = align(position, 4);
						long value = Integer.toUnsignedLong(rest.getInt(position));
						position += 4;
						if (code == FIELD_REPLY_SERIAL) {
							replySerial = value;
						}
					}
					case "s", "o" -> {
						position = align(position, 4);
						int length = rest.getInt(position);
						String value = text(rest, position + 4, length);
						position += 4 + length + 1;
						switch (code) {
							case FIELD_PATH -> path = value;
							case FIELD_INTERFACE -> interfaceName = value;
							case FIELD_MEMBER -> member = value;
							case FIELD_ERROR_NAME -> errorName = value;
							default -> {
								// a field the client does not need
							}
						}
					}
					case "g" -> position += 1 + Byte.toUnsignedInt(rest.get(position)) + 1;
					default -> throw new IOException("The session bus sent a header field of type " + signature);
				}
			}
			int bodyStart = align(fieldsLength, 8);
			ByteBuffer body = rest.slice(bodyStart, rest.limit() - bodyStart).order(rest.order());
			return new Message(type, replySerial, path, interfaceName, member, errorName, body);
		}
		catch (IndexOutOfBoundsException | IllegalArgumentException ex) {
			throw new IOException("The session bus sent a malformed message", ex);
		}
	}

	/** The string or object path at the start of a body. */
	private static String string(ByteBuffer body) {
		return text(body, 4, body.getInt(0));
	}

	private static String text(ByteBuffer buffer, int offset, int length) {
		if (length < 0 || offset + length > buffer.limit()) {
			throw new IndexOutOfBoundsException("a string of " + length + " bytes at " + offset);
		}
		byte[] bytes = new byte[length];
		buffer.get(offset, bytes);
		return new String(bytes, StandardCharsets.UTF_8);
	}

	private static ByteBuffer readFully(SocketChannel channel, int length) throws IOException {
		ByteBuffer buffer = ByteBuffer.allocate(length);
		while (buffer.hasRemaining()) {
			if (channel.read(buffer) < 0) {
				throw new IOException("The session bus closed the connection");
			}
		}
		return buffer.flip();
	}

	private static int align(int position, int boundary) {
		return (position + boundary - 1) / boundary * boundary;
	}

	private static String unescape(String value) {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			if (c == '%' && i + 2 < value.length()) {
				bytes.write(HexFormat.fromHexDigits(value, i + 1, i + 3));
				i += 2;
			}
			else {
				bytes.write(c);
			}
		}
		return bytes.toString(StandardCharsets.UTF_8);
	}

	/** D-Bus wire format, little endian, aligned from the start of what it writes. */
	static final class Marshal {

		private final ByteArrayOutputStream out = new ByteArrayOutputStream();

		void bytes(int... values) {
			for (int value : values) {
				out.write(value);
			}
		}

		void align(int boundary) {
			while (out.size() % boundary != 0) {
				out.write(0);
			}
		}

		void uint32(int value) {
			align(4);
			out.write(value);
			out.write(value >>> 8);
			out.write(value >>> 16);
			out.write(value >>> 24);
		}

		void string(String value) {
			byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
			uint32(encoded.length);
			out.writeBytes(encoded);
			out.write(0);
		}

		void signature(String value) {
			out.write(value.length());
			out.writeBytes(value.getBytes(StandardCharsets.US_ASCII));
			out.write(0);
		}

		/** A header field, a struct (y, v), with a string, object path or signature value. */
		void field(byte code, String type, String value) {
			align(8);
			out.write(code);
			signature(type);
			if (type.equals("g")) {
				signature(value);
			}
			else {
				string(value);
			}
		}

		void raw(byte[] values) {
			out.writeBytes(values);
		}

		byte[] toByteArray() {
			return out.toByteArray();
		}
	}
}
