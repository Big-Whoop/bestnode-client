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

	/** The bus's answer to a method call: its return, or an error with its name. */
	record Answer(boolean error, String errorName) {
	}

	private static final byte METHOD_CALL = 1;

	private static final byte METHOD_RETURN = 2;

	private static final byte ERROR = 3;

	private static final byte FIELD_PATH = 1;

	private static final byte FIELD_INTERFACE = 2;

	private static final byte FIELD_MEMBER = 3;

	private static final byte FIELD_ERROR_NAME = 4;

	private static final byte FIELD_REPLY_SERIAL = 5;

	private static final byte FIELD_DESTINATION = 6;

	private static final byte FIELD_SIGNATURE = 8;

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

	/** Asks the portal on the bus at the socket to open the address. */
	static Answer open(Path bus, URI address) throws IOException {
		try (SocketChannel channel = SocketChannel.open(UnixDomainSocketAddress.of(bus))) {
			authenticate(channel);
			write(channel, call(1, "/org/freedesktop/DBus", "org.freedesktop.DBus", "Hello", "org.freedesktop.DBus",
					"", new Marshal()));
			Marshal arguments = new Marshal();
			arguments.string("");
			arguments.string(address.toString());
			// the options, a{sv}: none; an empty array is still padded to its entries' alignment
			arguments.align(4);
			arguments.uint32(0);
			arguments.align(8);
			write(channel, call(2, "/org/freedesktop/portal/desktop", "org.freedesktop.portal.OpenURI", "OpenURI",
					"org.freedesktop.portal.Desktop", "ssa{sv}", arguments));
			while (true) {
				Answer answer = readAnswerTo(channel, 2);
				if (answer != null) {
					return answer;
				}
			}
		}
	}

	/** SASL EXTERNAL with this process's user id, as every bus accepts on its Unix socket. */
	private static void authenticate(SocketChannel channel) throws IOException {
		Object uid = Files.getAttribute(Path.of("/proc/self"), "unix:uid");
		String hex = HexFormat.of().formatHex(String.valueOf(uid).getBytes(StandardCharsets.US_ASCII));
		channel.write(ByteBuffer.wrap(("\0AUTH EXTERNAL " + hex + "\r\n").getBytes(StandardCharsets.US_ASCII)));
		String reply = readLine(channel);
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

	/** Reads one message; the answer if it is the return or the error for the serial, else null. */
	private static Answer readAnswerTo(SocketChannel channel, int serial) throws IOException {
		ByteBuffer fixed = readFully(channel, 16);
		ByteOrder order = switch (fixed.get(0)) {
			case 'l' -> ByteOrder.LITTLE_ENDIAN;
			case 'B' -> ByteOrder.BIG_ENDIAN;
			default -> throw new IOException("The session bus sent a message of unknown byte order");
		};
		fixed.order(order);
		byte type = fixed.get(1);
		long bodyLength = Integer.toUnsignedLong(fixed.getInt(4));
		long fieldsLength = Integer.toUnsignedLong(fixed.getInt(12));
		long headerRest = (fieldsLength + 7) / 8 * 8;
		if (headerRest + bodyLength > LONGEST_MESSAGE) {
			throw new IOException("The session bus sent a message longer than " + LONGEST_MESSAGE + " bytes");
		}
		ByteBuffer rest = readFully(channel, (int) (headerRest + bodyLength)).order(order);
		return answer(type, rest, (int) fieldsLength, serial);
	}

	/** The answer in a message's header fields, which start at offset 16 of the message: at 0 of the buffer. */
	static Answer answer(byte type, ByteBuffer fields, int fieldsLength, int serial) throws IOException {
		Long replySerial = null;
		String errorName = "";
		int position = 0;
		while (position < fieldsLength) {
			position = align(position, 8);
			byte code = fields.get(position);
			int signatureLength = Byte.toUnsignedInt(fields.get(position + 1));
			String signature = new String(fields.array(), fields.arrayOffset() + position + 2, signatureLength,
					StandardCharsets.US_ASCII);
			position += 2 + signatureLength + 1;
			switch (signature) {
				case "u" -> {
					position = align(position, 4);
					long value = Integer.toUnsignedLong(fields.getInt(position));
					position += 4;
					if (code == FIELD_REPLY_SERIAL) {
						replySerial = value;
					}
				}
				case "s", "o" -> {
					position = align(position, 4);
					int length = fields.getInt(position);
					String value = new String(fields.array(), fields.arrayOffset() + position + 4, length,
							StandardCharsets.UTF_8);
					position += 4 + length + 1;
					if (code == FIELD_ERROR_NAME) {
						errorName = value;
					}
				}
				case "g" -> position += 1 + Byte.toUnsignedInt(fields.get(position)) + 1;
				default -> throw new IOException("The session bus sent a header field of type " + signature);
			}
		}
		boolean ours = replySerial != null && replySerial == serial;
		if (ours && type == METHOD_RETURN) {
			return new Answer(false, "");
		}
		if (ours && type == ERROR) {
			return new Answer(true, errorName);
		}
		return null;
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
