package ch.fahsel.bestnode.launcher;

import java.awt.AWTError;
import java.awt.EventQueue;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.jar.JarFile;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * The installed client's entry point (F25, server ADR 0041, client ADR 1005): a small program of its own, not part of
 * the client application and not under its rules. It starts the newest client jar under the app folder that was
 * verified, fits this Java runtime and is not marked broken, else the jar bundled with the installation, each in a
 * class loader of its own in this JVM: no process is started and nothing in the installation is written.
 * <p>
 * Its main thread then waits for the running client to ask for a switch ({@link #switchVersion}), lets it close
 * itself, and starts the version chosen then. A version that throws while starting, or that was started before and
 * never wrote {@value #STARTED}, is marked {@value #BROKEN} and the next one is started.
 * <p>
 * The folder of a version {@code <app>/<version>/} holds {@value #JAR}, {@value #VERIFIED} (its SHA-256, written by the
 * client after it checked the download against the signed manifest), {@value #RUNTIME} (the Java feature version it
 * needs), and the markers {@value #TRIED}, {@value #STARTED} and {@value #BROKEN} (the reason).
 * <p>
 * Which version runs is the client's choice, never the launcher's: {@code <app>/}{@value #CURRENT} names it (written
 * by the client when it installs a version, goes back, or undoes one). A downloaded version that was not chosen is
 * not started. When the chosen version cannot run, the launcher takes the newest one that started before, then the
 * installation's own jar. A version that ends before it wrote {@value #STARTED}, also by a Quit in its first minutes,
 * counts as broken (client ADR 1005).
 */
public final class Launcher {

	public static final String JAR = "bestnode-client.jar";

	public static final String VERIFIED = "verified";

	public static final String RUNTIME = "runtime";

	public static final String TRIED = "tried";

	public static final String STARTED = "started";

	public static final String BROKEN = "broken";

	/** The file naming the version the client chose to run, {@value #BUNDLED} for the installation's own jar. */
	public static final String CURRENT = "current";

	/** The system property with the version the launcher started; {@code bundled} for the installation's jar. */
	public static final String VERSION_PROPERTY = "bestnode.launcher.version";

	/** The system property with the app folder. */
	public static final String FOLDER_PROPERTY = "bestnode.launcher.folder";

	/** The system property with the installation's jar, set by the installer ({@code $APPDIR}). */
	public static final String BUNDLED_PROPERTY = "bestnode.launcher.bundled";

	public static final String BUNDLED = "bundled";

	static final String UNPACKED = "unpacked";

	private static final String BOOT_CLASSES = "BOOT-INF/classes/";

	private static final String BUILD_INFO = "META-INF/build-info.properties";

	private static final Logger LOG = Logger.getLogger(Launcher.class.getName());

	private static final BlockingQueue<Runnable> SWITCHES = new LinkedBlockingQueue<>();

	/** What closes the running client; run on the JVM's shutdown, since the clients register no hook of their own. */
	private static volatile Runnable running;

	private final Path folder;

	private final Path bundled;

	private final String bundledVersion;

	private final int runtime;

	Launcher(Path folder, Path bundled, String bundledVersion, int runtime) {
		this.folder = folder;
		this.bundled = bundled;
		this.bundledVersion = bundledVersion;
		this.runtime = runtime;
	}

	public static void main(String[] args) throws InterruptedException, IOException, URISyntaxException {
		Path bundled = bundledJar();
		String folder = System.getProperty(FOLDER_PROPERTY);
		Path app = folder != null ? Path.of(folder)
				: Path.of(System.getProperty("user.home"), ".bestnode", "app");
		Runtime.getRuntime().addShutdownHook(new Thread(() -> {
			Runnable close = running;
			if (close != null) {
				close.run();
			}
		}, "bestnode-launcher-shutdown"));
		prepareDesktop();
		new Launcher(app, bundled, versionOf(bundled).orElse("0"), Runtime.version().feature()).run(args);
	}

	/**
	 * The client uses AWT: for the tray icon on Windows and macOS (F29, client ADR 1008), for Java's {@code Desktop} and
	 * for the window with the web UI's address when no browser opens (client ADR 1010). AWT's app context and event
	 * thread outlive the client versions and keep the context class loader of the thread that first touched AWT.
	 * Touched here first, they keep the launcher's own loader and not a client version's, which would then never be
	 * released. Where AWT cannot be loaded (a Linux runtime without the X libraries) the client does without it.
	 */
	static void prepareDesktop() {
		if (GraphicsEnvironment.isHeadless()) {
			return;
		}
		try {
			// creates AWT's app context and event queue on this thread, whose context class loader is the launcher's
			EventQueue.isDispatchThread();
		}
		// AWTError or InternalError where DISPLAY names no reachable X server (a stale DISPLAY, ssh, Wayland without
		// XWayland): the client starts all the same
		catch (RuntimeException | LinkageError | AWTError | InternalError ex) {
			LOG.log(Level.FINE, "AWT could not be prepared; the client does without it then", ex);
		}
	}

	/**
	 * Tells the launcher how to close the running client when the JVM ends (Quit, logout): the clients it starts
	 * register no shutdown hook of their own, so that no hook keeps a closed version's class loader.
	 */
	public static void closeOnExit(Runnable close) {
		running = close;
	}

	/**
	 * Asks the launcher to switch to the version it chooses now (F25): called by the running client, through
	 * reflection from its own class loader, once it marked what it needs to. The launcher's main thread runs the
	 * given task, which closes the running client, and starts the chosen version.
	 *
	 * @param closeTheRunningVersion closes the running client and frees its threads
	 */
	public static void switchVersion(Runnable closeTheRunningVersion) {
		SWITCHES.add(closeTheRunningVersion);
	}

	/** Starts the client, then each version it switches to; returns only when interrupted. */
	void run(String[] args) throws InterruptedException, IOException {
		URLClassLoader retired = null;
		while (true) {
			URLClassLoader loader = startNewest(args);
			Runnable close = SWITCHES.take();
			// a second request of a version that was switched away from already is dropped
			while (retired != null && close.getClass().getClassLoader() == retired) {
				close = SWITCHES.take();
			}
			running = null;
			try {
				close.run();
			}
			catch (RuntimeException ex) {
				LOG.log(Level.WARNING, "The running client did not close cleanly", ex);
			}
			// the closed version's last threads may still be ending and load classes; its class loader is closed
			// at the next switch, the one before it now
			if (retired != null) {
				retired.close();
			}
			retired = loader;
		}
	}

	/**
	 * Starts the chosen version, else the newest one that started before, marking the ones that throw broken; the
	 * installation's jar last.
	 */
	URLClassLoader startNewest(String[] args) throws IOException {
		List<Candidate> all = candidates();
		String chosen = chosen();
		List<Candidate> order = new ArrayList<>();
		all.stream().filter(each -> each.version().equals(chosen)).forEach(order::add);
		if (!BUNDLED.equals(chosen)) {
			all.stream()
				.filter(each -> !each.version().equals(chosen) && Files.exists(each.folder().resolve(STARTED)))
				.filter(each -> chosen == null || Versions.compare(each.version(), chosen) < 0)
				.forEach(order::add);
		}
		for (Candidate candidate : order) {
			Path tried = candidate.folder().resolve(TRIED);
			if (Files.exists(tried) && !Files.exists(candidate.folder().resolve(STARTED))) {
				mark(candidate, "it did not start the last time it was tried");
				continue;
			}
			Files.writeString(tried, "");
			try {
				return start(candidate.jar(), candidate.version(), args);
			}
			catch (ReflectiveOperationException | IOException | RuntimeException | LinkageError ex) {
				LOG.log(Level.WARNING, "BestNode client " + candidate.version() + " did not start", ex);
				mark(candidate, "it did not start: " + cause(ex));
			}
		}
		removeOldUnpackings();
		try {
			return start(bundled, BUNDLED, args);
		}
		catch (ReflectiveOperationException ex) {
			throw new IllegalStateException("the installed BestNode client " + bundled + " does not start", ex);
		}
	}

	/** The version the client chose to run, {@code null} when it chose none. */
	private String chosen() throws IOException {
		Path file = folder.resolve(CURRENT);
		return Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8).strip() : null;
	}

	/** Deletes the unpacked jars of earlier installations. */
	private void removeOldUnpackings() throws IOException {
		if (!Files.isDirectory(folder)) {
			return;
		}
		try (Stream<Path> children = Files.list(folder)) {
			for (Path child : children.filter(Files::isDirectory).toList()) {
				String name = child.getFileName().toString();
				if (name.startsWith("installed-") && !name.equals("installed-" + bundledVersion)) {
					deleteTree(child);
				}
			}
		}
	}

	/** The versions under the app folder that may run, newest first. */
	List<Candidate> candidates() throws IOException {
		if (!Files.isDirectory(folder)) {
			return List.of();
		}
		List<Candidate> found = new ArrayList<>();
		try (Stream<Path> children = Files.list(folder)) {
			for (Path child : children.filter(Files::isDirectory).toList()) {
				String version = child.getFileName().toString();
				if (Versions.compare(version, bundledVersion) <= 0 || Files.exists(child.resolve(BROKEN))
						|| !verified(child) || needs(child) > runtime) {
					continue;
				}
				found.add(new Candidate(version, child, child.resolve(JAR)));
			}
		}
		found.sort(Comparator.comparing(Candidate::version, Versions::compare).reversed());
		return found;
	}

	private URLClassLoader start(Path jar, String version, String[] args) throws ReflectiveOperationException,
			IOException {
		String main;
		URL[] path;
		try (JarFile file = new JarFile(jar.toFile())) {
			var attributes = file.getManifest().getMainAttributes();
			String start = attributes.getValue("Start-Class");
			if (start != null && file.getEntry(BOOT_CLASSES) != null) {
				// a Spring Boot jar: run unpacked, since Boot's nested-jar URLs need its handlers on the system class
				// loader, which cannot see this class loader
				main = start;
				path = unpacked(jar, file, version);
			}
			else {
				main = attributes.getValue("Main-Class");
				path = new URL[] { jar.toUri().toURL() };
			}
		}
		if (main == null) {
			throw new IOException(jar + " names no Main-Class");
		}
		URLClassLoader loader = new URLClassLoader(path, ClassLoader.getPlatformClassLoader());
		System.setProperty(VERSION_PROPERTY, version);
		System.setProperty(FOLDER_PROPERTY, folder.toString());
		Thread.currentThread().setContextClassLoader(loader);
		LOG.info(() -> "Starting BestNode client " + (BUNDLED.equals(version) ? bundledVersion : version) + " from "
				+ jar);
		try {
			Method entry = loader.loadClass(main).getMethod("main", String[].class);
			entry.invoke(null, (Object) args.clone());
			return loader;
		}
		catch (InvocationTargetException ex) {
			loader.close();
			if (ex.getCause() instanceof RuntimeException runtimeException) {
				throw runtimeException;
			}
			throw ex;
		}
		catch (ReflectiveOperationException | RuntimeException ex) {
			loader.close();
			throw ex;
		}
	}

	/**
	 * The class path of a Spring Boot jar, unpacked once into the app folder ({@code <version>/unpacked/}, for the
	 * installation's jar {@code installed-<its version>/unpacked/}): its classes, then its libraries in the order of
	 * {@code classpath.idx}. A complete unpacking is marked with the jar's SHA-256.
	 */
	private URL[] unpacked(Path jar, JarFile file, String version) throws IOException {
		Path base = BUNDLED.equals(version) ? folder.resolve("installed-" + bundledVersion) : folder.resolve(version);
		Path target = base.resolve(UNPACKED);
		Path complete = target.resolve(".complete");
		String sha256 = sha256(jar);
		if (!Files.isRegularFile(complete) || !Files.readString(complete, StandardCharsets.UTF_8).strip().equals(sha256)) {
			deleteTree(target);
			Files.createDirectories(target);
			Path root = target.toAbsolutePath().normalize();
			for (var entries = file.entries(); entries.hasMoreElements();) {
				var entry = entries.nextElement();
				// the build info (the client's version) sits beside BOOT-INF in the jar; unpacked it joins the classes
				String name = entry.getName().equals(BUILD_INFO) ? BOOT_CLASSES + BUILD_INFO : entry.getName();
				if (!name.startsWith("BOOT-INF/") || entry.isDirectory()) {
					continue;
				}
				Path out = root.resolve(name).normalize();
				if (!out.startsWith(root)) {
					throw new IOException(jar + " has an entry outside its folder: " + entry.getName());
				}
				Files.createDirectories(out.getParent());
				try (InputStream in = file.getInputStream(entry)) {
					Files.copy(in, out);
				}
			}
			Files.writeString(complete, sha256, StandardCharsets.UTF_8);
		}
		List<URL> urls = new ArrayList<>();
		urls.add(target.resolve(BOOT_CLASSES).toUri().toURL());
		Path index = target.resolve("BOOT-INF/classpath.idx");
		List<String> libraries = new ArrayList<>();
		if (Files.isRegularFile(index)) {
			for (String line : Files.readAllLines(index, StandardCharsets.UTF_8)) {
				String trimmed = line.strip();
				if (trimmed.startsWith("- ")) {
					libraries.add(trimmed.substring(2).replace("\"", ""));
				}
			}
		}
		else {
			try (Stream<Path> jars = Files.list(target.resolve("BOOT-INF/lib"))) {
				jars.map(each -> "BOOT-INF/lib/" + each.getFileName()).sorted().forEach(libraries::add);
			}
		}
		for (String library : libraries) {
			urls.add(target.resolve(library).toUri().toURL());
		}
		return urls.toArray(URL[]::new);
	}

	private static void deleteTree(Path path) throws IOException {
		if (!Files.exists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
			return;
		}
		try (Stream<Path> paths = Files.walk(path)) {
			for (Path each : paths.sorted(Comparator.reverseOrder()).toList()) {
				Files.delete(each);
			}
		}
	}

	/** Whether the jar's SHA-256 is the one the client wrote after checking the download. */
	private static boolean verified(Path version) throws IOException {
		Path jar = version.resolve(JAR);
		Path verified = version.resolve(VERIFIED);
		if (!Files.isRegularFile(jar) || !Files.isRegularFile(verified)) {
			return false;
		}
		return Files.readString(verified, StandardCharsets.UTF_8).strip().equalsIgnoreCase(sha256(jar));
	}

	private static int needs(Path version) throws IOException {
		Path file = version.resolve(RUNTIME);
		if (!Files.isRegularFile(file)) {
			return Integer.MAX_VALUE;
		}
		try {
			return Integer.parseInt(Files.readString(file, StandardCharsets.UTF_8).strip());
		}
		catch (NumberFormatException ex) {
			return Integer.MAX_VALUE;
		}
	}

	private static void mark(Candidate candidate, String reason) throws IOException {
		LOG.warning(() -> "BestNode client " + candidate.version() + " is marked broken: " + reason);
		Files.writeString(candidate.folder().resolve(BROKEN), reason + "\n", StandardCharsets.UTF_8);
	}

	private static String cause(Throwable error) {
		Throwable root = error;
		while (root.getCause() != null && root.getCause() != root) {
			root = root.getCause();
		}
		return root.getClass().getSimpleName() + (root.getMessage() == null ? "" : ": " + root.getMessage());
	}

	static String sha256(Path file) throws IOException {
		try (InputStream in = Files.newInputStream(file)) {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] buffer = new byte[1 << 16];
			for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) {
				digest.update(buffer, 0, read);
			}
			return HexFormat.of().formatHex(digest.digest());
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("every Java has SHA-256", ex);
		}
	}

	/** The jar's {@code Implementation-Version}. */
	static Optional<String> versionOf(Path jar) throws IOException {
		if (!Files.isRegularFile(jar)) {
			return Optional.empty();
		}
		try (JarFile file = new JarFile(jar.toFile())) {
			return Optional.ofNullable(file.getManifest())
				.map(manifest -> manifest.getMainAttributes().getValue("Implementation-Version"));
		}
	}

	private static Path bundledJar() throws URISyntaxException {
		String set = System.getProperty(BUNDLED_PROPERTY);
		if (set != null) {
			return Path.of(set);
		}
		Path launcher = Path.of(Launcher.class.getProtectionDomain().getCodeSource().getLocation().toURI());
		return launcher.resolveSibling(JAR);
	}

	/** A version under the app folder. */
	record Candidate(String version, Path folder, Path jar) {
	}
}
