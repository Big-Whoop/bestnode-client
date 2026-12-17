package ch.fahsel.bestnode.client.reactive;

import ch.fahsel.bestnode.client.i18n.Text;
import ch.fahsel.bestnode.client.i18n.Translatable;
import io.netty.resolver.AddressResolver;
import io.netty.resolver.AddressResolverGroup;
import io.netty.resolver.InetNameResolver;
import io.netty.util.concurrent.EventExecutor;
import io.netty.util.concurrent.Promise;
import java.awt.AWTError;
import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystems;
import java.nio.file.InvalidPathException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

/**
 * The blocking calls on this machine other than the processes' pipes: files, folders, the host name, the
 * network addresses, the names of other hosts, the default browser and the window that shows the web UI's address
 * when no browser opens. They run on virtual threads (ADR 1002, ADR 1003, ADR 1006, ADR 1007, ADR 1010). Closing it, as
 * Spring does with the context, disposes them and releases the locks it holds.
 */
@SchedulerWrapper
@Component
public final class LocalMachine implements AutoCloseable {

	private static final Logger LOG = LoggerFactory.getLogger(LocalMachine.class);

	/**
	 * How long the desktop portal may take to answer: it starts on demand, which takes a moment on a cold login, and
	 * it may first ask the user which application opens the address.
	 */
	private static final Duration PORTAL_TIMEOUT = Duration.ofSeconds(60);

	private static final Set<PosixFilePermission> OWNER_ONLY = PosixFilePermissions.fromString("rw-------");

	private final Scheduler scheduler = Schedulers.fromExecutorService(Executors.newVirtualThreadPerTaskExecutor(),
			"bestnode-local");

	private final AddressResolverGroup<InetSocketAddress> hostNames = new SystemResolverGroup(this);

	/** The stamp of a command that is not a file. */
	public static final String UNKNOWN = "unknown";

	private final List<FileChannel> locks = Collections.synchronizedList(new ArrayList<>());

	private final LinkWindow linkWindow = new LinkWindow(System.getenv());

	/** Writes a new file, with the directories it needs; fails if the file exists. Emits its path. */
	public Mono<Path> write(Path file, String content) {
		return Mono.fromCallable(() -> {
			createParent(file);
			return Files.writeString(file, content, StandardOpenOption.CREATE_NEW);
		}).subscribeOn(scheduler);
	}

	/**
	 * Replaces a file with the content, readable only by the user where the file system has POSIX permissions:
	 * written to a temporary file next to it, then moved over it. Replacements are made one at a time, and the
	 * content is taken only when it is this one's turn, so the last replacement always writes the latest content.
	 */
	public Mono<Path> replace(Path file, Supplier<String> content) {
		return Mono.fromCallable(() -> {
			synchronized (this) {
				createParent(file);
				Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
				Files.deleteIfExists(temporary);
				Files.createFile(temporary);
				ownerOnly(temporary);
				Files.writeString(temporary, content.get(), StandardOpenOption.TRUNCATE_EXISTING);
				try {
					return Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING,
							StandardCopyOption.ATOMIC_MOVE);
				}
				catch (AtomicMoveNotSupportedException ex) {
					return Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
				}
			}
		}).subscribeOn(scheduler);
	}

	/**
	 * Every file under a folder of the class path, read into memory, by its path below the folder ({@code
	 * index.html}, {@code assets/index.js}). Read once, a running client keeps them when a new build replaces its
	 * jar (classes not loaded yet are lost then all the same: run the client from a copy of the jar).
	 *
	 * @param folder the folder, e.g. {@code static}
	 */
	public Mono<Map<String, byte[]>> classPathFiles(String folder) {
		return Mono.fromCallable(() -> {
			String root = "/" + folder + "/";
			Map<String, byte[]> files = new TreeMap<>();
			for (Resource resource : new PathMatchingResourcePatternResolver().getResources("classpath:" + folder + "/**")) {
				String url = resource.getURL().toString();
				int at = url.lastIndexOf(root);
				if (at >= 0 && !url.endsWith("/") && resource.isReadable()) {
					try (var in = resource.getInputStream()) {
						files.put(url.substring(at + root.length()), in.readAllBytes());
					}
				}
			}
			return Map.copyOf(files);
		}).subscribeOn(scheduler);
	}

	/** The content of a file, empty if it does not exist. */
	public Mono<Optional<String>> read(Path file) {
		return Mono.fromCallable(() -> Files.isRegularFile(file) ? Optional.of(Files.readString(file))
				: Optional.<String>empty()).subscribeOn(scheduler);
	}

	/**
	 * Takes an exclusive lock on the file, creating it, and holds it until this machine is closed. Emits false
	 * when another process holds it. Never waits for the lock.
	 */
	public Mono<Boolean> lock(Path file) {
		return Mono.fromCallable(() -> {
			createParent(file);
			FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
			FileLock lock;
			try {
				lock = channel.tryLock();
			}
			catch (OverlappingFileLockException ex) {
				// held by this very process, e.g. by another application context
				lock = null;
			}
			if (lock == null) {
				channel.close();
				return false;
			}
			locks.add(channel);
			return true;
		}).subscribeOn(scheduler);
	}

	/**
	 * The entries of a folder, folders first, then by name; hidden entries are left out. Reads no file.
	 *
	 * @throws NotAFolderException (as the error) when the path is not a folder
	 */
	public Mono<List<Entry>> list(Path folder) {
		return Mono.fromCallable(() -> {
			if (!Files.isDirectory(folder)) {
				throw new NotAFolderException(folder);
			}
			List<Entry> entries = new ArrayList<>();
			try (DirectoryStream<Path> stream = Files.newDirectoryStream(folder)) {
				for (Path path : stream) {
					String name = path.getFileName().toString();
					if (name.startsWith(".")) {
						continue;
					}
					boolean directory = Files.isDirectory(path);
					boolean executable = !directory && Files.isRegularFile(path) && executable(path);
					long size = directory || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) ? 0 : Files.size(path);
					entries.add(new Entry(name, path.toAbsolutePath().normalize().toString(), directory, executable, size));
				}
			}
			entries.sort(Comparator.comparing((Entry entry) -> !entry.directory())
				.thenComparing(entry -> entry.name().toLowerCase()));
			return entries;
		}).subscribeOn(scheduler);
	}

	/**
	 * The size and modification time of the file a command runs, {@code unknown} where it is not a file; a bare name
	 * is looked up on {@code PATH}, a relative path in the folder the engine runs in (F22: a footprint is stale once
	 * the engine's file changed).
	 */
	public Mono<String> stamp(String command, Path workingDirectory) {
		return Mono.fromCallable(() -> commandFile(command, workingDirectory).map(file -> {
			try {
				return Files.size(file) + " bytes, modified " + Files.getLastModifiedTime(file).toInstant();
			}
			catch (IOException ex) {
				return UNKNOWN;
			}
		}).orElse(UNKNOWN)).subscribeOn(scheduler);
	}

	/**
	 * What a process has used so far (F22): its CPU time and its peak resident memory, each where this machine tells
	 * it; the peak from Linux's {@code /proc/<pid>/status} ({@code VmHWM}).
	 */
	public Mono<ProcessUsage> usage(long pid) {
		return Mono.fromCallable(() -> {
			Duration cpu = ProcessHandle.of(pid).flatMap(handle -> handle.info().totalCpuDuration()).orElse(null);
			Path status = Path.of("/proc", Long.toString(pid), "status");
			Long peakKb = null;
			if (Files.isRegularFile(status)) {
				try {
					peakKb = peakKb(Files.readString(status));
				}
				catch (IOException ex) {
					// the process has just exited: no peak
					peakKb = null;
				}
			}
			return new ProcessUsage(cpu, peakKb);
		}).subscribeOn(scheduler);
	}

	/** The {@code VmHWM} of a {@code /proc/<pid>/status} text in kB, {@code null} when it has none. */
	public static Long peakKb(String status) {
		return status.lines()
			.filter(line -> line.startsWith("VmHWM:"))
			.map(line -> line.substring("VmHWM:".length()).replace("kB", "").strip())
			.filter(value -> value.matches("[0-9]{1,15}"))
			.map(Long::parseLong)
			.findFirst()
			.orElse(null);
	}

	private static Optional<Path> commandFile(String command, Path workingDirectory) {
		if (command == null || command.isBlank()) {
			return Optional.empty();
		}
		Path path;
		try {
			path = Path.of(command);
		}
		catch (InvalidPathException ex) {
			return Optional.empty();
		}
		if (path.isAbsolute()) {
			return Optional.of(path).filter(Files::isRegularFile);
		}
		if (path.getParent() != null) {
			return Optional.of(workingDirectory == null ? path : workingDirectory.resolve(path)).filter(Files::isRegularFile);
		}
		String searched = System.getenv("PATH");
		if (searched == null) {
			return Optional.of(path).filter(Files::isRegularFile);
		}
		return Arrays.stream(searched.split(File.pathSeparator))
			.filter(folder -> !folder.isBlank())
			.flatMap(folder -> {
				try {
					return Stream.of(Path.of(folder).resolve(command));
				}
				catch (InvalidPathException ex) {
					// e.g. a quoted entry on Windows
					return Stream.empty();
				}
			})
			.filter(Files::isRegularFile)
			.findFirst();
	}

	/**
	 * What a process has used.
	 *
	 * @param cpu its CPU time so far, {@code null} where this machine does not tell it
	 * @param peakKb its peak resident memory in kB, {@code null} where this machine does not tell it
	 */
	public record ProcessUsage(Duration cpu, Long peakKb) {
	}

	/**
	 * What this system tells about its processor (F25): Linux's {@code /proc/cpuinfo}, on Windows and macOS the answers
	 * of the system's own calls through the Foreign Function API. No program is started for it.
	 */
	public Mono<ProcessorReport> processor() {
		return Mono.fromCallable(() -> {
			String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
			if (os.startsWith("windows")) {
				return NativeProcessor.windows(System.getenv("PROCESSOR_IDENTIFIER"));
			}
			if (os.startsWith("mac")) {
				return NativeProcessor.macos();
			}
			Path cpuinfo = Path.of("/proc/cpuinfo");
			return Files.isRegularFile(cpuinfo) ? ProcessorReport.ofCpuinfo(Files.readString(cpuinfo))
					: new ProcessorReport(null, Set.of(), false, null, null, null);
		}).subscribeOn(scheduler);
	}

	/**
	 * Whether the client starts when the user logs in (F25), and whether that can be set here: only for a client
	 * started by its installer's launcher, on Linux, Windows and macOS.
	 */
	public Mono<LoginItem> loginItem() {
		return Mono.fromCallable(this::readLoginItem).subscribeOn(scheduler);
	}

	/**
	 * Writes or removes the one entry the system reads at login (F25); no program is started. Emits where it stands
	 * afterwards.
	 *
	 * @throws LoginItemRefusedException in the Mono when the entry cannot be set here or the system refused it
	 */
	public Mono<LoginItem> loginItem(boolean on) {
		return Mono.fromCallable(() -> {
			LoginItem now = readLoginItem();
			if (!now.available()) {
				throw new LoginItemRefusedException(now.reason());
			}
			LoginItems.Platform platform = LoginItems.Platform.of(System.getProperty("os.name", "")).orElseThrow();
			Path launcher = LoginItems.launcher(System.getenv(), System.getProperty("jpackage.app-path")).orElseThrow();
			Optional<Path> file = LoginItems.file(platform, home(), System.getenv());
			try {
				if (file.isEmpty()) {
					LoginItems.windows(on ? LoginItems.content(platform, launcher) : null);
				}
				else if (on) {
					createParent(file.get());
					Files.writeString(file.get(), LoginItems.content(platform, launcher));
				}
				else {
					Files.deleteIfExists(file.get());
				}
			}
			catch (LoginItems.LoginItemException ex) {
				throw new LoginItemRefusedException(ex.getMessage());
			}
			return readLoginItem();
		}).subscribeOn(scheduler);
	}

	/**
	 * Points an existing login entry (F25) at this client's launcher when the program it names is gone, as after an
	 * installation under a new name; any other entry stays as it is. Emits whether it was rewritten.
	 *
	 * @throws LoginItemRefusedException in the Mono when the entry cannot be read or written
	 */
	public Mono<Boolean> moveLoginItem() {
		return Mono.fromCallable(() -> {
			Optional<LoginItems.Platform> platform = LoginItems.Platform.of(System.getProperty("os.name", ""));
			Optional<Path> launcher = LoginItems.launcher(System.getenv(), System.getProperty("jpackage.app-path"));
			if (platform.isEmpty() || launcher.isEmpty()) {
				return false;
			}
			Optional<Path> file = LoginItems.file(platform.get(), home(), System.getenv());
			try {
				Optional<Path> named = LoginItems.read(platform.get(), file)
					.flatMap(content -> LoginItems.target(platform.get(), content));
				if (named.isEmpty() || named.get().equals(launcher.get()) || Files.exists(named.get())) {
					return false;
				}
				String content = LoginItems.content(platform.get(), launcher.get());
				if (file.isEmpty()) {
					LoginItems.windows(content);
				}
				else {
					Files.writeString(file.get(), content);
				}
				LOG.info("The login entry started {}, which is gone; it starts {} now", named.get(), launcher.get());
				return true;
			}
			catch (LoginItems.LoginItemException ex) {
				throw new LoginItemRefusedException(ex.getMessage());
			}
		}).subscribeOn(scheduler);
	}

	private LoginItem readLoginItem() {
		Optional<LoginItems.Platform> platform = LoginItems.Platform.of(System.getProperty("os.name", ""));
		if (platform.isEmpty()) {
			return new LoginItem(false, false, Text.of("client.loginItem.noSystem"), null);
		}
		Optional<Path> launcher = LoginItems.launcher(System.getenv(), System.getProperty("jpackage.app-path"));
		Optional<Path> file = LoginItems.file(platform.get(), home(), System.getenv());
		String where = file.map(Path::toString)
			.orElse("HKEY_CURRENT_USER\\" + LoginItems.RUN_KEY + " \"" + LoginItems.RUN_VALUE + "\"");
		boolean set;
		try {
			set = LoginItems.exists(platform.get(), file);
		}
		catch (LoginItems.LoginItemException ex) {
			return new LoginItem(false, false, Text.of("client.problem", "problem", String.valueOf(ex.getMessage())), where);
		}
		if (launcher.isEmpty()) {
			return new LoginItem(false, set, Text.of("client.loginItem.jar"), where);
		}
		return new LoginItem(true, set, null, where);
	}

	/**
	 * Whether the client starts at login (F25).
	 *
	 * @param available whether it can be set here
	 * @param enabled whether the entry exists
	 * @param reason why it cannot be set, {@code null} when it can; put into the reader's language by the web UI (F48)
	 * @param location the file or registry value of the entry
	 */
	public record LoginItem(boolean available, boolean enabled, Text reason, String location) {
	}

	/** The login entry cannot be set here, or the system refused it (F25). */
	public static final class LoginItemRefusedException extends IllegalStateException implements Translatable {

		private static final long serialVersionUID = 1L;

		private final transient Text text;

		/** The system's own words, passed on as they are. */
		public LoginItemRefusedException(String message) {
			this(Text.of("client.problem", "problem", String.valueOf(message)));
		}

		/** By a text of the language files (F48); the message is the English text. */
		public LoginItemRefusedException(Text text) {
			super(text.english());
			this.text = text;
		}

		@Override
		public Text text() {
			return text;
		}
	}

	/** Appends the chunks to the file, creating it and its folders (F25: a download, written as it arrives). */
	public Mono<Void> append(Path file, List<byte[]> chunks) {
		return Mono.fromCallable(() -> {
			createParent(file);
			try (var out = Files.newOutputStream(file, StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
				for (byte[] chunk : chunks) {
					out.write(chunk);
				}
			}
			return file;
		}).subscribeOn(scheduler).then();
	}

	/**
	 * Deletes a file or a folder with everything in it; links are deleted, never followed. Nothing happens when it
	 * does not exist.
	 */
	public Mono<Void> deleteTree(Path path) {
		return Mono.fromCallable(() -> {
			if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
				try (Stream<Path> paths = Files.walk(path)) {
					for (Path each : paths.sorted(Comparator.reverseOrder()).toList()) {
						Files.deleteIfExists(each);
					}
				}
			}
			return path;
		}).subscribeOn(scheduler).then();
	}

	/** The bytes of the files under a folder, 0 when it does not exist. */
	public Mono<Long> size(Path folder) {
		return Mono.fromCallable(() -> {
			if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
				return 0L;
			}
			try (Stream<Path> paths = Files.walk(folder)) {
				long total = 0;
				for (Path each : paths.filter(each -> Files.isRegularFile(each, LinkOption.NOFOLLOW_LINKS)).toList()) {
					total += Files.size(each);
				}
				return total;
			}
		}).subscribeOn(scheduler);
	}

	/**
	 * Takes the entry out of the archive into the target file, makes it executable for the user where the file
	 * system has POSIX permissions, and deletes the archive (F25). Emits the target.
	 *
	 * @see Archives
	 */
	public Mono<Path> unpack(Path archive, Archives.Kind kind, String entry, Path target) {
		return Mono.fromCallable(() -> {
			createParent(target);
			Archives.extract(archive, kind, entry, target);
			Files.deleteIfExists(archive);
			if (Files.getFileStore(target).supportsFileAttributeView("posix")) {
				Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("rwxr-xr-x"));
			}
			return target;
		}).subscribeOn(scheduler);
	}

	/**
	 * Moves a file over another, creating the target's folders, atomically where the file system can (F25: a verified
	 * download into its place). Emits the target.
	 *
	 * @param executable whether the target is made executable for the user where the file system has POSIX
	 *        permissions
	 */
	public Mono<Path> move(Path from, Path to, boolean executable) {
		return Mono.fromCallable(() -> {
			createParent(to);
			if (executable && Files.getFileStore(from).supportsFileAttributeView("posix")) {
				Files.setPosixFilePermissions(from, PosixFilePermissions.fromString("rwxr-xr-x"));
			}
			try {
				return Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			}
			catch (AtomicMoveNotSupportedException ex) {
				return Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
			}
		}).subscribeOn(scheduler);
	}

	/** Writes a small file, replacing it, with the folders it needs (F25: the update's markers). */
	public Mono<Path> mark(Path file, String content) {
		return Mono.fromCallable(() -> {
			createParent(file);
			return Files.writeString(file, content);
		}).subscribeOn(scheduler);
	}

	/**
	 * The shared libraries of the list the dynamic linker would not find on this machine (F25), for programs of this
	 * JVM's architecture: on Linux a library counts as present when the linker's cache {@code /etc/ld.so.cache} has
	 * it in a 64-bit folder of this architecture, or it lies in one of those folders. {@code LD_LIBRARY_PATH} is not
	 * looked at (the client does not set it for engines). On other systems the list does not apply.
	 */
	public Mono<List<String>> missingLibraries(List<String> libraries) {
		if (libraries.isEmpty() || !System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux")) {
			return Mono.just(List.of());
		}
		return Mono.fromCallable(() -> {
			Path cache = Path.of("/etc/ld.so.cache");
			String cached = Files.isReadable(cache)
					? new String(Files.readAllBytes(cache), java.nio.charset.StandardCharsets.ISO_8859_1) : "";
			String triplet = System.getProperty("os.arch", "").equals("aarch64") ? "aarch64-linux-gnu"
					: "x86_64-linux-gnu";
			// 64-bit folders only: /lib and /usr/lib hold 32-bit libraries on Fedora, a cache entry of another
			// architecture (multiarch i386) has the same name but another folder
			List<String> folders = List.of("/lib/" + triplet + "/", "/usr/lib/" + triplet + "/", "/lib64/",
					"/usr/lib64/", "/usr/local/lib/");
			return libraries.stream()
				.filter(library -> folders.stream()
					.noneMatch(folder -> cached.contains(folder + library + "\0")
							|| Files.exists(Path.of(folder, library))))
				.toList();
		}).subscribeOn(scheduler);
	}

	/** The time a file was last written, empty if it does not exist. */
	public Mono<Optional<java.time.Instant>> modified(Path file) {
		return Mono.fromCallable(() -> Files.exists(file)
				? Optional.of(Files.getLastModifiedTime(file).toInstant()) : Optional.<java.time.Instant>empty())
			.subscribeOn(scheduler);
	}

	/**
	 * Frees the threads Reactor and Reactor Netty share in this class loader (F25, client ADR 1005): called once the
	 * application context is closed, before the launcher starts another version of the client in this JVM, so that
	 * nothing of this version keeps running. Its own scheduler ends with {@link #close()}.
	 */
	public void releaseSharedThreads() {
		reactor.netty.http.HttpResources.disposeLoopsAndConnections();
		Schedulers.shutdownNow();
	}

	/** The user's home folder. */
	public Path home() {
		return Path.of(System.getProperty("user.home"));
	}

	/** This machine's name, {@code ?} when it has none it can tell. */
	public Mono<String> hostName() {
		return Mono.fromCallable(LocalMachine::lookUpHostName).subscribeOn(scheduler);
	}

	/**
	 * Resolves host names for Reactor Netty's clients the way the operating system does, as the browser does, on
	 * this class's virtual threads (ADR 1006). Netty's own DNS resolver reads the name servers itself and asks
	 * them directly, which fails on some machines (Windows with a VPN or with only IPv6 name servers, for example)
	 * where the system's resolver works.
	 */
	public AddressResolverGroup<InetSocketAddress> hostNames() {
		return hostNames;
	}

	/** The addresses of the network interfaces that are up, without loopback, as text without zone. */
	public Mono<List<String>> addresses() {
		return Mono.fromCallable(() -> {
			List<String> addresses = new ArrayList<>();
			for (NetworkInterface face : Collections.list(NetworkInterface.getNetworkInterfaces())) {
				if (!face.isUp() || face.isLoopback()) {
					continue;
				}
				for (InetAddress address : Collections.list(face.getInetAddresses())) {
					String text = address.getHostAddress();
					int zone = text.indexOf('%');
					addresses.add(zone < 0 ? text : text.substring(0, zone));
				}
			}
			return addresses;
		}).onErrorResume(SocketException.class, ex -> Mono.just(List.of())).subscribeOn(scheduler);
	}

	/**
	 * Opens the address in the default browser: with Java's {@code Desktop}, else on Linux through the XDG desktop
	 * portal (ADR 1007). Emits false when this machine has no desktop to open it on.
	 */
	public Mono<Boolean> browse(URI address) {
		Mono<Boolean> desktop = Mono.fromCallable(() -> {
			try {
				if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
					LOG.debug("Java's Desktop cannot open a browser on this machine");
					return false;
				}
				Desktop.getDesktop().browse(address);
				return true;
			}
			catch (IOException | RuntimeException | AWTError | LinkageError ex) {
				// without a display, for one, Desktop throws an AWTError: the portal may still open it
				LOG.debug("Java's Desktop could not open a browser", ex);
				return false;
			}
		});
		return desktop.flatMap(opened -> opened || !linux() ? Mono.just(opened) : portal(address))
			.subscribeOn(scheduler);
	}

	/**
	 * Asks the desktop portal. Every failure is an answer of the portal's, so that a cancel by the timeout, which closes
	 * the connection under a running call, leaves no error for Reactor to drop.
	 */
	private Mono<Boolean> portal(URI address) {
		Optional<Path> bus = DesktopPortal.sessionBus(System.getenv());
		if (bus.isEmpty()) {
			LOG.debug("No session bus to ask the desktop portal on");
			return Mono.just(false);
		}
		return DesktopPortal.open("unix:path=" + bus.get(), address)
			.map(answer -> {
				if (!answer.opened()) {
					LOG.info("The desktop portal did not open the browser: {}", answer.reason());
				}
				return answer.opened();
			})
			.subscribeOn(scheduler)
			.timeout(PORTAL_TIMEOUT, Mono.fromSupplier(() -> {
				LOG.info("The desktop portal did not answer within {}", PORTAL_TIMEOUT);
				return false;
			}));
	}

	/**
	 * Shows the address in a small window, for a desktop on which no browser could be opened (ADR 1010). Emits false
	 * when this machine has no display for it either.
	 */
	public Mono<Boolean> showLink(URI address) {
		return linkWindow.show(address).subscribeOn(scheduler).publishOn(scheduler);
	}

	private static boolean linux() {
		return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("linux");
	}

	@Override
	public void close() {
		synchronized (locks) {
			for (FileChannel channel : locks) {
				try {
					channel.close();
				}
				catch (IOException ex) {
					throw new UncheckedIOException(ex);
				}
			}
			locks.clear();
		}
		linkWindow.close();
		hostNames.close();
		scheduler.dispose();
	}

	private static void createParent(Path file) throws IOException {
		Path parent = file.toAbsolutePath().getParent();
		if (parent != null) {
			Files.createDirectories(parent);
		}
	}

	private static void ownerOnly(Path file) throws IOException {
		if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
			Files.setPosixFilePermissions(file, OWNER_ONLY);
		}
	}

	private static boolean executable(Path path) {
		String name = path.getFileName().toString().toLowerCase();
		boolean windows = System.getProperty("os.name", "").toLowerCase().startsWith("windows");
		return windows ? name.endsWith(".exe") || name.endsWith(".bat") || name.endsWith(".cmd") : Files.isExecutable(path);
	}

	private void lookUp(String host, Promise<InetAddress> promise) {
		scheduler.schedule(() -> {
			try {
				promise.trySuccess(InetAddress.getByName(host));
			}
			// Anything else would leave the promise open, and the connect timeout starts only after the lookup.
			catch (UnknownHostException | RuntimeException ex) {
				promise.tryFailure(ex);
			}
		});
	}

	private void lookUpAll(String host, Promise<List<InetAddress>> promise) {
		scheduler.schedule(() -> {
			try {
				promise.trySuccess(Arrays.asList(InetAddress.getAllByName(host)));
			}
			catch (UnknownHostException | RuntimeException ex) {
				promise.tryFailure(ex);
			}
		});
	}

	private static String lookUpHostName() {
		try {
			return InetAddress.getLocalHost().getHostName();
		}
		catch (UnknownHostException ex) {
			return "?";
		}
	}

	/** The resolvers of {@link #hostNames()}, one for each of Netty's event loops (ADR 1006). */
	@SchedulerWrapper
	private static final class SystemResolverGroup extends AddressResolverGroup<InetSocketAddress> {

		private final LocalMachine machine;

		SystemResolverGroup(LocalMachine machine) {
			this.machine = machine;
		}

		@Override
		protected AddressResolver<InetSocketAddress> newResolver(EventExecutor executor) {
			return new SystemNameResolver(executor, machine).asAddressResolver();
		}
	}

	/** Asks the operating system for a host's addresses on the machine's virtual threads; never waits itself. */
	@SchedulerWrapper
	private static final class SystemNameResolver extends InetNameResolver {

		private final LocalMachine machine;

		SystemNameResolver(EventExecutor executor, LocalMachine machine) {
			super(executor);
			this.machine = machine;
		}

		@Override
		protected void doResolve(String host, Promise<InetAddress> promise) {
			machine.lookUp(host, promise);
		}

		@Override
		protected void doResolveAll(String host, Promise<List<InetAddress>> promise) {
			machine.lookUpAll(host, promise);
		}
	}

	/**
	 * An entry of a folder.
	 *
	 * @param name its name
	 * @param path its absolute path
	 * @param directory whether it is a folder
	 * @param executable whether it is a file this user may run
	 * @param size its size in bytes, 0 for a folder
	 */
	public record Entry(String name, String path, boolean directory, boolean executable, long size) {
	}

	/** The path to list is not a folder. */
	public static final class NotAFolderException extends IllegalArgumentException {

		public NotAFolderException(Path path) {
			super(path + " is not a folder");
		}
	}
}
