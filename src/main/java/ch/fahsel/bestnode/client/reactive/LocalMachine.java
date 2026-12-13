package ch.fahsel.bestnode.client.reactive;

import java.awt.Desktop;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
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
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

/**
 * The blocking calls on this machine other than the processes' pipes: files, folders, the host name, the
 * network addresses and the default browser. They run on virtual threads (ADR 1002, ADR 1003). Closing it, as
 * Spring does with the context, disposes them and releases the locks it holds.
 */
@SchedulerWrapper
@Component
public final class LocalMachine implements AutoCloseable {

	private static final Set<PosixFilePermission> OWNER_ONLY = PosixFilePermissions.fromString("rw-------");

	private final Scheduler scheduler = Schedulers.fromExecutorService(Executors.newVirtualThreadPerTaskExecutor(),
			"bestnode-local");

	private final List<FileChannel> locks = Collections.synchronizedList(new ArrayList<>());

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

	/** The user's home folder. */
	public Path home() {
		return Path.of(System.getProperty("user.home"));
	}

	/** This machine's name, {@code ?} when it has none it can tell. */
	public Mono<String> hostName() {
		return Mono.fromCallable(LocalMachine::lookUpHostName).subscribeOn(scheduler);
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

	/** Opens the address in the default browser. Emits false when this machine has no desktop to open it on. */
	public Mono<Boolean> browse(URI address) {
		return Mono.fromCallable(() -> {
			try {
				if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
					return false;
				}
				Desktop.getDesktop().browse(address);
				return true;
			}
			catch (UnsupportedOperationException | IOException | LinkageError ex) {
				return false;
			}
		}).subscribeOn(scheduler);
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

	private static String lookUpHostName() {
		try {
			return InetAddress.getLocalHost().getHostName();
		}
		catch (UnknownHostException ex) {
			return "?";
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
