package ch.fahsel.bestnode.client.reactive;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Starting the client when the user logs in (F25): one entry the system reads at login, written and removed, no
 * program started. Linux: {@code ~/.config/autostart/bestnode-client.desktop}; macOS:
 * {@code ~/Library/LaunchAgents/ch.fahsel.bestnode.client.plist}; Windows: the value {@code BestNode client} under
 * {@code HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Run}, written through the Foreign Function API.
 * Only for a client started by its installer's launcher, whose path is known. Blocking: called on the local
 * machine's virtual threads ({@link LocalMachine#loginItem}).
 */
final class LoginItems {

	/** What the login entry passes, so that the client starts quietly. */
	static final String QUIET = "--bestnode.ui.open-browser=false";

	static final String LABEL = "ch.fahsel.bestnode.client";

	static final String RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run";

	static final String RUN_VALUE = "BestNode client";

	/** {@code HKEY_CURRENT_USER}, a sign-extended 32-bit value on 64-bit Windows. */
	private static final long HKEY_CURRENT_USER = 0x80000001;

	private static final int REG_SZ = 1;

	private static final int RRF_RT_REG_SZ = 0x2;

	private LoginItems() {
	}

	/** The systems with a login entry. */
	enum Platform {
		LINUX, WINDOWS, MACOS;

		static Optional<Platform> of(String osName) {
			String os = osName.toLowerCase(Locale.ROOT);
			if (os.startsWith("windows")) {
				return Optional.of(WINDOWS);
			}
			if (os.startsWith("mac")) {
				return Optional.of(MACOS);
			}
			return os.startsWith("linux") ? Optional.of(LINUX) : Optional.empty();
		}
	}

	/**
	 * The program the installer started the client with: the AppImage ({@code APPIMAGE}) or jpackage's launcher
	 * ({@code jpackage.app-path}); empty for the plain jar.
	 */
	static Optional<Path> launcher(Map<String, String> environment, String appPath) {
		String appImage = environment.get("APPIMAGE");
		if (appImage != null && !appImage.isBlank()) {
			return Optional.of(Path.of(appImage));
		}
		return appPath == null || appPath.isBlank() ? Optional.empty() : Optional.of(Path.of(appPath));
	}

	/** The file of the login entry, empty on Windows, whose entry is a registry value. */
	static Optional<Path> file(Platform system, Path home, Map<String, String> environment) {
		return switch (system) {
			case LINUX -> {
				String config = environment.get("XDG_CONFIG_HOME");
				Path folder = config == null || config.isBlank() ? home.resolve(".config") : Path.of(config);
				yield Optional.of(folder.resolve("autostart").resolve("bestnode-client.desktop"));
			}
			case MACOS -> Optional.of(home.resolve("Library").resolve("LaunchAgents").resolve(LABEL + ".plist"));
			case WINDOWS -> Optional.empty();
		};
	}

	/** The file's content, or the registry value on Windows. */
	static String content(Platform system, Path launcher) {
		return switch (system) {
			case LINUX -> """
					[Desktop Entry]
					Type=Application
					Name=BestNode client
					Comment=Plays chess tournaments with your engines
					Exec=%s %s
					Terminal=false
					X-GNOME-Autostart-enabled=true
					""".formatted(desktopQuoted(launcher.toString()), QUIET);
			case MACOS -> """
					<?xml version="1.0" encoding="UTF-8"?>
					<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
					<plist version="1.0">
					<dict>
					  <key>Label</key>
					  <string>%s</string>
					  <key>ProgramArguments</key>
					  <array>
					    <string>%s</string>
					    <string>%s</string>
					  </array>
					  <key>RunAtLoad</key>
					  <true/>
					</dict>
					</plist>
					""".formatted(LABEL, xml(launcher.toString()), QUIET);
			case WINDOWS -> "\"" + launcher + "\" " + QUIET;
		};
	}

	/** Whether the entry exists. */
	static boolean exists(Platform system, Optional<Path> file) throws LoginItemException {
		return system == Platform.WINDOWS ? windowsValue().isPresent() : file.map(Files::isRegularFile).orElse(false);
	}

	/** The entry as it stands: the file's content, or the registry value on Windows; empty when there is none. */
	static Optional<String> read(Platform system, Optional<Path> file) throws LoginItemException {
		if (system == Platform.WINDOWS) {
			return windowsValue();
		}
		if (file.isEmpty() || !Files.isRegularFile(file.get())) {
			return Optional.empty();
		}
		try {
			return Optional.of(Files.readString(file.get()));
		}
		catch (IOException ex) {
			throw new LoginItemException("the login entry " + file.get() + " cannot be read: " + ex.getMessage());
		}
	}

	/**
	 * The program an entry starts, read back from what {@link #content} wrote; empty when it names none the client
	 * wrote.
	 */
	static Optional<Path> target(Platform system, String content) {
		return switch (system) {
			case WINDOWS -> content.startsWith("\"") && content.indexOf('"', 1) > 1
					? Optional.of(Path.of(content.substring(1, content.indexOf('"', 1)))) : Optional.empty();
			case LINUX -> content.lines()
				.filter(line -> line.startsWith("Exec=\""))
				.findFirst()
				.flatMap(line -> desktopUnquoted(line.substring("Exec=".length())))
				.map(Path::of);
			case MACOS -> {
				int array = content.indexOf("<array>");
				int start = array < 0 ? -1 : content.indexOf("<string>", array);
				int end = start < 0 ? -1 : content.indexOf("</string>", start);
				yield end < 0 ? Optional.empty()
						: Optional.of(Path.of(unxml(content.substring(start + "<string>".length(), end))));
			}
		};
	}

	/** Writes the Windows entry, or removes it with {@code null}. */
	static void windows(String command) throws LoginItemException {
		try (Arena arena = Arena.ofConfined()) {
			Linker linker = Linker.nativeLinker();
			SymbolLookup advapi32 = SymbolLookup.libraryLookup("advapi32", arena);
			MemorySegment key = arena.allocateFrom(RUN_KEY, StandardCharsets.UTF_16LE);
			MemorySegment value = arena.allocateFrom(RUN_VALUE, StandardCharsets.UTF_16LE);
			int status;
			if (command == null) {
				MethodHandle delete = linker.downcallHandle(advapi32.findOrThrow("RegDeleteKeyValueW"),
						FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
								ValueLayout.ADDRESS));
				status = (int) delete.invokeExact(MemorySegment.ofAddress(HKEY_CURRENT_USER), key, value);
				// 2: ERROR_FILE_NOT_FOUND, nothing to remove
				status = status == 2 ? 0 : status;
			}
			else {
				MemorySegment data = arena.allocateFrom(command, StandardCharsets.UTF_16LE);
				MethodHandle set = linker.downcallHandle(advapi32.findOrThrow("RegSetKeyValueW"),
						FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
								ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
				status = (int) set.invokeExact(MemorySegment.ofAddress(HKEY_CURRENT_USER), key, value, REG_SZ, data,
						(int) data.byteSize());
			}
			if (status != 0) {
				throw new LoginItemException("Windows refused the login entry (error " + status + ")");
			}
		}
		catch (LoginItemException ex) {
			throw ex;
		}
		catch (Throwable ex) {
			throw new LoginItemException("Windows has no registry calls for the login entry: " + ex);
		}
	}

	private static Optional<String> windowsValue() throws LoginItemException {
		try (Arena arena = Arena.ofConfined()) {
			Linker linker = Linker.nativeLinker();
			SymbolLookup advapi32 = SymbolLookup.libraryLookup("advapi32", arena);
			MethodHandle get = linker.downcallHandle(advapi32.findOrThrow("RegGetValueW"),
					FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
							ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
							ValueLayout.ADDRESS));
			MemorySegment data = arena.allocate(4096);
			MemorySegment size = arena.allocate(ValueLayout.JAVA_INT);
			size.set(ValueLayout.JAVA_INT, 0, 4096);
			int status = (int) get.invokeExact(MemorySegment.ofAddress(HKEY_CURRENT_USER),
					arena.allocateFrom(RUN_KEY, StandardCharsets.UTF_16LE),
					arena.allocateFrom(RUN_VALUE, StandardCharsets.UTF_16LE), RRF_RT_REG_SZ, MemorySegment.NULL, data,
					size);
			return status == 0 ? Optional.of(data.getString(0, StandardCharsets.UTF_16LE)) : Optional.empty();
		}
		catch (Throwable ex) {
			throw new LoginItemException("Windows has no registry calls for the login entry: " + ex);
		}
	}

	/** A path in a desktop entry's {@code Exec}, quoted as the specification asks. */
	static String desktopQuoted(String path) {
		StringBuilder quoted = new StringBuilder("\"");
		for (char c : path.toCharArray()) {
			if (c == '"' || c == '`' || c == '$' || c == '\\') {
				quoted.append('\\');
			}
			if (c == '%') {
				quoted.append('%');
			}
			quoted.append(c);
		}
		return quoted.append('"').toString();
	}

	/** The path at the start of a desktop entry's {@code Exec}, as {@link #desktopQuoted} quoted it. */
	private static Optional<String> desktopUnquoted(String exec) {
		StringBuilder path = new StringBuilder();
		for (int i = 1; i < exec.length(); i++) {
			char c = exec.charAt(i);
			if (c == '"') {
				return Optional.of(path.toString());
			}
			if ((c == '\\' || c == '%') && i + 1 < exec.length()) {
				i++;
				c = exec.charAt(i);
			}
			path.append(c);
		}
		return Optional.empty();
	}

	private static String unxml(String text) {
		return text.replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
	}

	private static String xml(String text) {
		return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}

	/** The system refused the login entry. */
	static final class LoginItemException extends Exception {

		private static final long serialVersionUID = 1L;

		LoginItemException(String message) {
			super(message);
		}
	}
}
