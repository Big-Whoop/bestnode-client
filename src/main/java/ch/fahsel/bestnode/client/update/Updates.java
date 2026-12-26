package ch.fahsel.bestnode.client.update;

import ch.fahsel.bestnode.client.catalogue.Downloads;
import ch.fahsel.bestnode.client.link.ConnectionState;
import ch.fahsel.bestnode.client.link.Connections;
import ch.fahsel.bestnode.client.link.MaintenanceNotice;
import ch.fahsel.bestnode.client.reactive.LocalMachine;
import ch.fahsel.bestnode.client.settings.Measurements;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.client.settings.SettingsConflictException;
import ch.fahsel.bestnode.protocol.Maintenance;
import java.net.URI;
import java.nio.file.Path;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongConsumer;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * The client's self-update (F25, server ADR 0041). It checks the signed manifest at start, every
 * {@code bestnode.update.interval} and at once when a server refuses this client's protocol as too old. A newer
 * version that fits this Java runtime is downloaded, checked against the manifest's SHA-256 and kept under the app
 * folder; installing it waits until no game runs (the client disconnects after the running games, as Disconnect
 * does), then asks the launcher to close this version and start the new one in the same JVM.
 * <p>
 * A version started by the launcher after an update writes {@code started} once it answers and, when the version
 * before it was connected, it signed in again (or the user disconnected it); one that does not within
 * {@code bestnode.update.start-timeout}, or that the server refused, marks itself broken and the launcher returns to
 * the previous one. Automatic installation (on unless {@code manual} exists
 * in the app folder) installs a ready version by itself, at most once a day.
 */
@Component
public class Updates implements SmartLifecycle {

	private static final Logger LOG = LoggerFactory.getLogger(Updates.class);

	/** The close code with which a server refuses a client's protocol (F02). */
	static final int PROTOCOL_REFUSED = 4002;

	static final String RECONNECT = "reconnect";

	static final String MANUAL = "manual";

	static final String LAST_AUTO = "last-automatic-install";

	static final String PARTIAL = ".partial";

	/** The file naming the version the launcher starts (client ADR 1005). */
	static final String CURRENT = "current";

	/** Marks a version the user went back from: offered, never installed by itself again. */
	static final String DECLINED = "declined";

	static final String APPIMAGE_DONE = "appimage-";

	private static final Duration AUTO_EVERY = Duration.ofDays(1);

	/** How often a client the server needs newer checks again until the version is published (F27). */
	private static final Duration NEEDED_EVERY = Duration.ofMinutes(5);

	private final Downloads downloads;

	private final LocalMachine machine;

	private final Connections connections;

	private final Settings settings;

	private final Measurements measurements;

	private final LauncherBridge launcher;

	private final UpdateProperties properties;

	private final ConfigurableApplicationContext context;

	private final String version;

	private final Path folder;

	private final List<PublicKey> keys;

	private final Clock clock = Clock.systemUTC();

	private final AtomicReference<UpdateView> view;

	private final Sinks.Many<Boolean> checks = Sinks.many().unicast().onBackpressureBuffer();

	private final Sinks.Many<Job> jobs = Sinks.many().unicast().onBackpressureBuffer();

	private final Sinks.Many<UpdateView> changes = Sinks.many().replay().latest();

	/**
	 * Why an update is installed at once, not at most once a day (F27): the version a server needs ({@code free} or
	 * {@code update} of its scheduled update), or {@link #ANY} after a refusal of this client's protocol.
	 */
	private final AtomicReference<Optional<String>> needed = new AtomicReference<>(Optional.empty());

	private static final String ANY = "";

	/** Set once a switch is under way: no second install, step back or check after it. */
	private final java.util.concurrent.atomic.AtomicBoolean switching = new java.util.concurrent.atomic.AtomicBoolean();

	private volatile Disposable running;

	public Updates(Downloads downloads, LocalMachine machine, Connections connections, Settings settings,
			Measurements measurements, LauncherBridge launcher, UpdateProperties properties,
			ConfigurableApplicationContext context, Optional<BuildProperties> build) {
		this.downloads = downloads;
		this.machine = machine;
		this.connections = connections;
		this.settings = settings;
		this.measurements = measurements;
		this.launcher = launcher;
		this.properties = properties;
		this.context = context;
		this.version = build.map(BuildProperties::getVersion).orElse("0");
		this.folder = launcher.folder()
			.orElseGet(() -> properties.folder() != null ? properties.folder()
					: machine.home().resolve(".bestnode").resolve("app"));
		this.keys = Manifest.keys(properties.publicKey());
		String checking = !properties.check() ? "checking for updates is switched off"
				: properties.url() == null ? "no update URL is configured" : null;
		this.view = new AtomicReference<>(new UpdateView(version, launcher.present(), checking, null, null, null,
				State.CURRENT, null, 0, true, null, null, null,
				// in a container a new image replaces the installation (F31): there is no installer to link
				settings.container() ? null : properties.installers()));
	}

	/** Where the update stands. */
	public UpdateView view() {
		return view.get();
	}

	/** The view, then every change. */
	public Flux<UpdateView> changes() {
		return changes.asFlux();
	}

	/** Checks for a new version now. */
	public void checkNow() {
		if (view.get().checking() != null) {
			throw new SettingsConflictException("client.problem", "problem", view.get().checking());
		}
		synchronized (checks) {
			checks.tryEmitNext(true);
		}
	}

	/**
	 * Installs the ready version once no game runs.
	 *
	 * @throws SettingsConflictException when no version is ready or this client has no launcher
	 */
	public void install() {
		UpdateView current = view.get();
		if (current.state() != State.READY) {
			throw new SettingsConflictException("client.noNewVersion");
		}
		if (!switching.compareAndSet(false, true)) {
			throw new SettingsConflictException("client.switching");
		}
		ask(new Job(false, false));
	}

	/**
	 * Switches back to the version before the update, once no game runs.
	 *
	 * @throws SettingsConflictException when there is none
	 */
	public void stepBack() {
		if (view.get().previous() == null || launcher.startedVersion().isEmpty()) {
			throw new SettingsConflictException("client.noPrevious");
		}
		if (!switching.compareAndSet(false, true)) {
			throw new SettingsConflictException("client.switching");
		}
		ask(new Job(true, false));
	}

	/** Switches automatic installation on or off. */
	public Mono<UpdateView> automatic(boolean on) {
		Path manual = folder.resolve(MANUAL);
		return (on ? machine.deleteTree(manual) : machine.mark(manual, "").then())
			.then(Mono.fromSupplier(() -> change(current -> current.withAutomatic(on))));
	}

	@Override
	public void start() {
		if (launcher.present()) {
			// the client registers no shutdown hook under the launcher (ADR 1005); the launcher's closes it
			launcher.closeOnExit(this::close);
		}
		Mono<Void> safetyNet = safetyNet().onErrorResume(error -> {
			LOG.warn("The start of this version could not be confirmed: {}", error.getMessage());
			return Mono.empty();
		});
		Flux<Void> checking = view.get().checking() != null ? Flux.empty()
				: Flux.merge(Flux.interval(Duration.ZERO, properties.interval()).map(tick -> false),
						connections.states()
							.doOnNext(state -> {
								if (state.phase() == ConnectionState.Phase.CONNECTED) {
									// the server accepts this version: nothing is needed any more (F27)
									needed.set(Optional.empty());
								}
							})
							.filter(Updates::refusedProtocol)
							.doOnNext(state -> needed.set(Optional.of(ANY)))
							.map(state -> true),
						connections.notices().filter(this::needsNewer).map(notice -> true),
						Flux.interval(NEEDED_EVERY, NEEDED_EVERY)
							.filter(tick -> needed.get().isPresent() && !neededNow(view.get().latest()))
							.map(tick -> true),
						checks.asFlux())
					.onBackpressureLatest()
					.filter(ignored -> !switching.get())
					.concatMap(ignored -> check().onErrorResume(error -> {
						LOG.warn("Checking for a new BestNode client failed: {}", error.getMessage());
						change(current -> current.failed(error.getMessage()));
						return Mono.empty();
					}), 1);
		Flux<Void> installing = jobs.asFlux().concatMap(job -> run(job).onErrorResume(error -> {
			LOG.warn("Updating the BestNode client failed: {}", error.getMessage());
			change(current -> current.failed(error.getMessage()));
			return Mono.empty();
		}));
		running = Flux.merge(readMarkers().thenMany(Flux.merge(safetyNet, checking)), installing)
			.subscribe(ignored -> {
			}, error -> LOG.error("Self-update ended: {}", error.getMessage(), error));
	}

	@Override
	public void stop() {
		Disposable subscription = running;
		if (subscription != null) {
			subscription.dispose();
		}
		running = null;
	}

	@Override
	public boolean isRunning() {
		return running != null;
	}

	@Override
	public int getPhase() {
		// after the web UI, so that "started" means the UI answers
		return Integer.MAX_VALUE - 1000;
	}

	private static boolean refusedProtocol(ConnectionState state) {
		return state.phase() == ConnectionState.Phase.REFUSED && Integer.valueOf(PROTOCOL_REFUSED).equals(state.code());
	}

	/**
	 * Whether a server's scheduled update needs a newer client than this one, now that the client gets no more game
	 * ({@code free}) or the server updates ({@code update}); notes the version for {@link #automatically()}. A
	 * notice that needs nothing newer forgets it.
	 */
	private boolean needsNewer(MaintenanceNotice.View view) {
		MaintenanceNotice notice = view.notice();
		boolean newer = notice != null && notice.client() != null && Versions.valid(notice.client())
				&& Versions.compare(notice.client(), version) > 0
				&& (notice.phase() == Maintenance.Phase.FREE || notice.phase() == Maintenance.Phase.UPDATE);
		if (newer) {
			LOG.info("{} needs BestNode client {} from {} on; checking for it now", notice.server(), notice.client(),
					notice.at());
			needed.set(Optional.of(notice.client()));
		}
		else {
			needed.updateAndGet(current -> current.filter(ANY::equals));
		}
		return newer;
	}

	/** Whether the ready version is one a server needs now (F27), so that it is installed at once. */
	private boolean neededNow(String latest) {
		return needed.get()
			.filter(wanted -> wanted.equals(ANY) || latest != null && Versions.compare(latest, wanted) >= 0)
			.isPresent();
	}

	/** What the app folder says: automatic or not, the previous version, an update undone, when this one started. */
	private Mono<Void> readMarkers() {
		return Mono.zip(machine.modified(folder.resolve(MANUAL)), versions(), startedAt())
			.doOnNext(found -> change(current -> current.withAutomatic(found.getT1().isEmpty())
				.withFolders(previous(found.getT2()), undone(found.getT2()), found.getT3().orElse(null))))
			.then();
	}

	/** The versions under the app folder. */
	private Mono<List<Folder>> versions() {
		return machine.list(folder)
			.onErrorReturn(List.of())
			.flatMapMany(Flux::fromIterable)
			.filter(entry -> entry.directory() && Versions.valid(entry.name()))
			.concatMap(entry -> {
				Path at = folder.resolve(entry.name());
				return Mono.zip(machine.read(at.resolve("broken")), machine.modified(at.resolve("verified")),
						(broken, verified) -> new Folder(entry.name(), at, broken.map(String::strip).orElse(null),
								verified.isPresent()));
			})
			.sort(Comparator.comparing(Folder::version, Versions::compare).reversed())
			.collectList();
	}

	private Mono<Optional<Instant>> startedAt() {
		return launcher.startedVersion().map(started -> machine.modified(folder.resolve(started).resolve("started")))
			.orElse(Mono.just(Optional.empty()));
	}

	/** The newest version below this one the launcher could return to. */
	private String previous(List<Folder> folders) {
		if (launcher.startedVersion().isEmpty()) {
			return null;
		}
		return folders.stream()
			.filter(each -> Versions.compare(each.version(), version) < 0 && each.broken() == null && each.verified())
			.map(Folder::version)
			.findFirst()
			.orElse(LauncherBridge.BUNDLED);
	}

	/** The newest version above this one that was undone. */
	private Undone undone(List<Folder> folders) {
		return folders.stream()
			.filter(each -> each.broken() != null && Versions.compare(each.version(), version) > 0)
			.findFirst()
			.map(each -> new Undone(each.version(), each.broken()))
			.orElse(null);
	}

	/**
	 * Confirms this version's start, or undoes it: connects again to the server the version before was connected to,
	 * and writes {@code started}; without that within the start timeout it marks itself broken and switches back.
	 */
	private Mono<Void> safetyNet() {
		Path reconnect = folder.resolve(RECONNECT);
		Optional<String> started = launcher.startedVersion();
		return machine.read(reconnect).flatMap(server -> {
			Mono<Void> again = server.map(String::strip).filter(id -> !id.isEmpty())
				.map(id -> machine.deleteTree(reconnect).then(reconnect(id)))
				.orElse(Mono.empty());
			if (started.isEmpty()) {
				return again.onErrorResume(error -> {
					LOG.warn("Connecting again after the switch failed: {}", error.getMessage());
					return Mono.empty();
				});
			}
			Path at = folder.resolve(started.get());
			return machine.modified(at.resolve("started")).flatMap(done -> done.isPresent()
					? again.onErrorResume(error -> {
						LOG.warn("Connecting again after the switch failed: {}", error.getMessage());
						return Mono.empty();
					})
					: again.timeout(startTimeout())
						.onErrorResume(java.util.concurrent.TimeoutException.class, timeout -> notBack(timeout))
						.then(machine.mark(at.resolve("started"), clock.instant().toString()))
						.then(Mono.defer(() -> {
							LOG.info("BestNode client {} started after the update", version);
							return cleanUp(started.get()).onErrorResume(error -> {
								LOG.warn("Older versions could not be deleted: {}", error.toString());
								return Mono.empty();
							});
						}))
						.then(readMarkers())
						.onErrorResume(error -> undo(at, server.orElse(null), error)));
		});
	}

	/**
	 * Connects to the server, as the version before was, and completes once it is connected; fails when the server
	 * refused this version, the connection was lost before it signed in or the server could not be reached. A
	 * disconnect by the user decides nothing: it waits for the next connect.
	 */
	private Mono<Void> reconnect(String id) {
		Mono<Void> connect = Mono.defer(() -> {
			if (!connections.state().active() && !id.equals(settings.current().connectAtStart())) {
				LOG.info("Connecting to {} again, as the version before was", id);
				connections.connect(id);
			}
			return Mono.empty();
		});
		Mono<Void> measured = Flux.concat(Mono.just(Instant.EPOCH), measurements.changes())
			.filter(tick -> !measurements.measuring())
			.next()
			.then();
		return measured.then(connect)
			.then(connections.states()
				.filter(state -> id.equals(state.server()))
				// a disconnect by the user decides nothing: the version is judged by the next connect, or not at all
				.filter(state -> state.phase() == ConnectionState.Phase.CONNECTED
						|| (!state.active() && !state.disconnectedByUser()))
				.next()
				.flatMap(state -> state.phase() == ConnectionState.Phase.CONNECTED ? Mono.<Void>empty()
						: Mono.error(new UpdateException("it could not connect to " + id + " again: " + state.reason()))));
	}

	/**
	 * How long a new version has to sign in again: the start timeout, after the wait for a server's update (F27) when
	 * the server told one, since the server is not there to sign in to before {@code reconnectAt}.
	 */
	private Duration startTimeout() {
		Instant now = clock.instant();
		return connections.notice()
			.map(notice -> notice.reconnectAt())
			.filter(now::isBefore)
			.map(reconnectAt -> Duration.between(now, reconnectAt).plus(properties.startTimeout()))
			.orElse(properties.startTimeout());
	}

	/**
	 * The start timeout passed while the client still tries to reach the server: the server is not back (an update
	 * that takes longer, a server down), which is no fault of this version, so its start counts, as it does when the
	 * user disconnected and did not connect again; a refusal or an incompatible server ends the connection instead
	 * and undoes it.
	 */
	private Mono<Void> notBack(java.util.concurrent.TimeoutException timeout) {
		if (connections.state().phase() == ConnectionState.Phase.RECONNECTING) {
			LOG.info("The server is not back yet; the start of BestNode client {} counts, it keeps reconnecting",
					version);
			return Mono.empty();
		}
		if (connections.state().disconnectedByUser()) {
			LOG.info("The user disconnected and did not connect again; the start of BestNode client {} counts",
					version);
			return Mono.empty();
		}
		return Mono.error(timeout);
	}

	private Mono<Void> undo(Path at, String server, Throwable error) {
		String reason = error instanceof java.util.concurrent.TimeoutException
				? "it did not sign in again within " + properties.startTimeout().toSeconds() + " s"
				: error.getMessage();
		LOG.warn("BestNode client {} is undone: {}", version, reason);
		switching.set(true);
		return machine.mark(at.resolve("broken"), reason)
			.then(server == null ? Mono.empty() : machine.mark(folder.resolve(RECONNECT), server))
			.then(versions())
			.flatMap(folders -> choose(previous(folders)))
			.then(Mono.fromRunnable(this::switchVersion));
	}

	/** Deletes all but this version and the one before; of broken ones only the marker stays. */
	private Mono<Void> cleanUp(String current) {
		return versions().flatMapMany(folders -> {
			String keep = previous(folders);
			return Flux.fromIterable(folders)
				.filter(each -> !each.version().equals(current) && !each.version().equals(keep))
				.concatMap(each -> each.broken() != null
						? machine.deleteTree(each.path().resolve(Launcherfiles.JAR))
							.then(machine.deleteTree(each.path().resolve("unpacked")))
						: machine.deleteTree(each.path()));
		}).then();
	}

	/** Fetches and verifies the manifest; downloads a newer version that fits; installs it when automatic. */
	private Mono<Void> check() {
		Instant started = clock.instant();
		change(current -> current.checked(started, current.latest(), current.notes()).with(State.CHECKING, null));
		return downloads.fetch(properties.url(), Manifest.MAX_BYTES)
			.map(bytes -> Manifest.verified(bytes, keys))
			.flatMap(manifest -> java(manifest).thenReturn(manifest))
			.flatMap(manifest -> {
				Instant now = started;
				if (Versions.compare(manifest.version(), version) <= 0) {
					change(current -> current.checked(now, null, null).with(State.CURRENT, null));
					return Mono.empty();
				}
				change(current -> current.checked(now, manifest.version(), manifest.notes()));
				LOG.info("BestNode client {} is available (this is {})", manifest.version(), version);
				Path at = folder.resolve(manifest.version());
				if (manifest.runtime() > Runtime.version().feature()) {
					return newRuntime(manifest);
				}
				return machine.read(at.resolve("broken")).flatMap(broken -> {
					if (broken.isPresent()) {
						change(current -> current.with(State.UNDONE, broken.get().strip()));
						return Mono.empty();
					}
					if (!launcher.present()) {
						change(current -> current.with(State.AVAILABLE, null));
						return Mono.empty();
					}
					return prepare(manifest, at).then(Mono.defer(this::automatically));
				});
			});
	}

	/**
	 * Tells when the installation's own Java is older than the one the newest release brings along, for its security
	 * fixes: the self-update replaces only the jar (server ADR 0069). An AppImage that already runs the newest release
	 * replaces its own file, for the next start; elsewhere the web UI links the installer or, in a container, asks for the new image.
	 */
	private Mono<Void> java(Manifest manifest) {
		Runtime.Version running = Runtime.version();
		// without the launcher the Java is the user's own, not an installation's
		if (!launcher.present() || !manifest.newerJavaThan(running)) {
			change(current -> current.withJava(null));
			return Mono.empty();
		}
		OutdatedJava outdated = new OutdatedJava(numbers(running), numbers(manifest.java()), false);
		if (view.get().java() == null) {
			LOG.warn("This installation runs on Java {}; release {} brings Java {} with its security fixes",
					outdated.running(), manifest.version(), outdated.latest());
		}
		if (manifest.runtime() > running.feature()) {
			// the release itself asks for the new installation
			return Mono.empty();
		}
		Mono<Boolean> replaced = proven(manifest).flatMap(proven -> proven && replacesItself(manifest)
				? replaceImage(manifest, bytes -> {
				}).thenReturn(true) : Mono.just(false)).onErrorResume(error -> {
			LOG.warn("The AppImage could not be replaced for its newer Java: {}", error.getMessage());
			return Mono.just(false);
		});
		return replaced
			.doOnNext(done -> change(current -> current.withJava(
					new OutdatedJava(outdated.running(), outdated.latest(), done))))
			.then();
	}

	/**
	 * Whether the release runs here and its start is confirmed: an AppImage replaced before that could not be undone,
	 * as the launcher takes no version older than the one the file brings along.
	 */
	private Mono<Boolean> proven(Manifest manifest) {
		if (Versions.compare(manifest.version(), version) != 0) {
			return Mono.just(false);
		}
		return Mono.justOrEmpty(launcher.startedVersion())
			.flatMap(started -> machine.modified(folder.resolve(started).resolve("started")).map(Optional::isPresent))
			.defaultIfEmpty(true);
	}

	private static String numbers(Runtime.Version version) {
		return version.version().stream().map(String::valueOf).collect(Collectors.joining("."));
	}

	/** Downloads and checks the jar, unless it is there already. */
	private Mono<Void> prepare(Manifest manifest, Path at) {
		Path jar = at.resolve(Launcherfiles.JAR);
		return machine.read(at.resolve("verified")).flatMap(verified -> {
			if (verified.map(String::strip).filter(manifest.jar().sha256()::equals).isPresent()) {
				change(current -> current.with(State.READY, null));
				return Mono.empty();
			}
			Path partial = folder.resolve(PARTIAL).resolve(manifest.version() + ".jar");
			change(current -> current.downloading(0, manifest.jar().size()));
			return downloads.download(manifest.jar().url(), manifest.jar().sha256(), manifest.jar().size(), partial,
					bytes -> change(current -> current.downloading(bytes, manifest.jar().size())))
				.flatMap(file -> machine.move(file, jar, false))
				.then(machine.mark(at.resolve("runtime"), Integer.toString(manifest.runtime())))
				.then(machine.mark(at.resolve("verified"), manifest.jar().sha256()))
				.doOnSuccess(done -> {
					LOG.info("BestNode client {} is downloaded and verified", manifest.version());
					change(current -> current.with(State.READY, null));
				})
				.then();
		});
	}

	/**
	 * A release that needs a newer Java runtime: an AppImage replaces its own file, for the next start; elsewhere the
	 * web UI links the new installer.
	 */
	private Mono<Void> newRuntime(Manifest manifest) {
		if (!replacesItself(manifest)) {
			change(current -> current.with(State.NEEDS_INSTALLER, null));
			return Mono.empty();
		}
		long size = appImage(manifest).size();
		return replaceImage(manifest, bytes -> change(current -> current.downloading(bytes, size)))
			.then(Mono.fromRunnable(() -> change(current -> current.with(State.NEXT_START, null))));
	}

	/** Whether this client runs from an AppImage that the release has too, and installs updates by itself. */
	private boolean replacesItself(Manifest manifest) {
		return ownImage(System.getenv(), Path.of(System.getProperty("java.home"))) && appImage(manifest) != null
				&& view.get().automatic();
	}

	/** Whether {@code APPIMAGE} is this client's: a terminal that is an AppImage hands its own down to its programs. */
	static boolean ownImage(Map<String, String> environment, Path javaHome) {
		String mounted = environment.get("APPDIR");
		return environment.get("APPIMAGE") != null && mounted != null && !mounted.isBlank()
				&& javaHome.startsWith(Path.of(mounted));
	}

	private static Manifest.Download appImage(Manifest manifest) {
		String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
		return manifest.appImages().get(arch.equals("amd64") ? "x86_64" : arch.equals("arm64") ? "aarch64" : arch);
	}

	/** Replaces the running AppImage's file with the release's, once per release; it runs from the next start. */
	private Mono<Void> replaceImage(Manifest manifest, LongConsumer progress) {
		Manifest.Download download = appImage(manifest);
		Path done = folder.resolve(APPIMAGE_DONE + manifest.version());
		Path target = Path.of(System.getenv("APPIMAGE"));
		Path partial = target.resolveSibling(target.getFileName() + ".new");
		return machine.modified(done).flatMap(replaced -> {
			if (replaced.isPresent()) {
				return Mono.empty();
			}
			progress.accept(0);
			return downloads.download(download.url(), download.sha256(), download.size(), partial, progress)
				.flatMap(file -> machine.move(file, target, true))
				.flatMap(moved -> machine.mark(done, download.sha256()))
				.doOnSuccess(marked -> LOG.info("The AppImage {} is replaced by BestNode client {}; it runs from the next start",
						target, manifest.version()))
				.then();
		});
	}

	/** Installs a ready version by itself when automatic installation is on, at most once a day. */
	private Mono<Void> automatically() {
		if (!view.get().automatic() || view.get().state() != State.READY) {
			return Mono.empty();
		}
		String latest = view.get().latest();
		return Mono.zip(machine.modified(folder.resolve(LAST_AUTO)),
				machine.modified(folder.resolve(latest).resolve(DECLINED))).flatMap(found -> {
			boolean now = neededNow(latest);
			if (!now && found.getT1().isPresent() && found.getT1().get().plus(AUTO_EVERY).isAfter(clock.instant())
					|| found.getT2().isPresent()) {
				return Mono.empty();
			}
			if (!switching.compareAndSet(false, true)) {
				return Mono.empty();
			}
			LOG.info("Installing BestNode client {} automatically once no game runs{}", latest,
					now ? ", as the server needs it" : "");
			ask(new Job(false, true));
			return Mono.empty();
		});
	}

	private void ask(Job job) {
		synchronized (jobs) {
			jobs.tryEmitNext(job);
		}
	}

	/** Waits until no game runs, notes the server to connect to again, and switches. */
	private Mono<Void> run(Job job) {
		if (!launcher.present()) {
			return Mono.error(new UpdateException("only the installed client can install updates"));
		}
		ConnectionState before = connections.state();
		// a server that refused this client's protocol is connected to again with the new version (F27)
		String server = before.active() || refusedProtocol(before) ? before.server() : null;
		change(current -> current.with(State.INSTALLING, null));
		Mono<Void> drained = Mono.defer(() -> {
			if (!connections.state().active()) {
				return Mono.empty();
			}
			LOG.info("Disconnecting after the running games to switch versions");
			connections.disconnect(true);
			return Flux.merge(connections.games().doOnNext(games -> change(current -> current.waiting(games.size())))
				.then(Mono.<ConnectionState>empty()), connections.states().filter(state -> !state.active()))
				.next()
				.then();
		});
		String from = launcher.startedVersion().orElse(null);
		String target = job.back() ? view.get().previous() : view.get().latest();
		Mono<Void> marked = (job.back() && from != null
				? machine.mark(folder.resolve(from).resolve(DECLINED), clock.instant().toString()).then()
				: target != null ? machine.deleteTree(folder.resolve(target).resolve(DECLINED)) : Mono.<Void>empty())
			.then(choose(target));
		// a held game is waited for with its engine, one the server is away from as well (F53)
		Mono<Void> undisturbed = job.automatic() ? connections.undisturbed() : Mono.empty();
		return undisturbed.then(drained).then(marked)
			.then(server == null ? Mono.empty() : machine.mark(folder.resolve(RECONNECT), server).then())
			.then(job.automatic() ? machine.mark(folder.resolve(LAST_AUTO), clock.instant().toString()).then()
					: Mono.empty())
			.then(Mono.<Void>fromRunnable(this::switchVersion))
			.doOnError(error -> switching.set(false));
	}

	/** Forgets a switch the launcher did not carry out; tests' launchers do not close the client. */
	void switchNotCarriedOut() {
		switching.set(false);
	}

	/** Names the version the launcher starts next. */
	private Mono<Void> choose(String target) {
		if (target == null) {
			return Mono.error(new UpdateException("there is no version to switch to"));
		}
		return machine.mark(folder.resolve(CURRENT), target).then();
	}

	/** Asks the launcher to close this version and start the one it chooses now. */
	private void switchVersion() {
		LOG.info("Switching from BestNode client {}", version);
		launcher.switchVersion(this::close);
	}

	/** Closes this client and frees its shared threads, on the launcher's thread. */
	private void close() {
		context.close();
		machine.releaseSharedThreads();
	}

	private UpdateView change(UnaryOperator<UpdateView> change) {
		UpdateView changed = view.updateAndGet(change);
		changes.tryEmitNext(changed);
		return changed;
	}

	/** An install or a step back, by hand or automatic. */
	private record Job(boolean back, boolean automatic) {
	}

	private record Folder(String version, Path path, String broken, boolean verified) {
	}

	/** The launcher's file names, as the launcher writes and reads them. */
	private static final class Launcherfiles {

		static final String JAR = "bestnode-client.jar";

		private Launcherfiles() {
		}
	}

	/** Where an update stands, written in lower case in JSON. */
	public enum State {

		/** This is the newest version, or none was checked yet. */
		@JsonProperty("current")
		CURRENT,

		@JsonProperty("checking")
		CHECKING,

		/** A newer version exists; the plain jar is updated by hand. */
		@JsonProperty("available")
		AVAILABLE,

		@JsonProperty("downloading")
		DOWNLOADING,

		/** A newer version is downloaded and verified. */
		@JsonProperty("ready")
		READY,

		/** It is being installed, after the running games. */
		@JsonProperty("installing")
		INSTALLING,

		/** The newer version needs a new installation (a newer Java runtime). */
		@JsonProperty("needs-installer")
		NEEDS_INSTALLER,

		/** The AppImage was replaced; the new version runs from the next start. */
		@JsonProperty("next-start")
		NEXT_START,

		/** The newer version was installed and undone. */
		@JsonProperty("undone")
		UNDONE,

		@JsonProperty("failed")
		FAILED
	}

	/**
	 * A newer version that was installed and undone.
	 *
	 * @param version its version
	 * @param reason why
	 */
	public record Undone(String version, String reason) {
	}

	/**
	 * The installation's Java, older than the newest release's.
	 *
	 * @param running its version, {@code 25.0.5}
	 * @param latest the version the newest release brings along, {@code 25.0.5.1}
	 * @param nextStart whether the AppImage was replaced, so that the newer Java runs from the next start
	 */
	public record OutdatedJava(String running, String latest, boolean nextStart) {
	}

	/**
	 * The self-update as the web UI shows it.
	 *
	 * @param version this client's version
	 * @param installable whether this client can install updates (started by the installation's launcher)
	 * @param checking why it does not check, {@code null} when it does
	 * @param lastCheck when it last checked
	 * @param latest the newest version, when newer than this one
	 * @param notes that version's release notes
	 * @param state where it stands
	 * @param failure why the last check or install failed
	 * @param runningGames the games an install waits for
	 * @param automatic whether ready versions are installed by themselves
	 * @param previous the version "Use previous version" returns to, {@code bundled} for the installation's own
	 * @param undone the newest version that was undone
	 * @param updatedAt when this version started after an update
	 * @param installers where new installations are, {@code null} in a container, where a new image is pulled (F31)
	 * @param bytes the bytes downloaded
	 * @param total the bytes of the download
	 * @param java the installation's Java when the newest release brings a newer one, else {@code null}
	 */
	public record UpdateView(String version, boolean installable, String checking, Instant lastCheck, String latest,
			URI notes, State state, String failure, int runningGames, boolean automatic, String previous, Undone undone,
			Instant updatedAt, URI installers, long bytes, long total, OutdatedJava java) {

		UpdateView(String version, boolean installable, String checking, Instant lastCheck, String latest, URI notes,
				State state, String failure, int runningGames, boolean automatic, String previous, Undone undone,
				Instant updatedAt, URI installers) {
			this(version, installable, checking, lastCheck, latest, notes, state, failure, runningGames, automatic,
					previous, undone, updatedAt, installers, 0, 0, null);
		}

		UpdateView with(State changed, String why) {
			return new UpdateView(version, installable, checking, lastCheck, latest, notes, changed, why, runningGames,
					automatic, previous, undone, updatedAt, installers, bytes, total, java);
		}

		UpdateView failed(String why) {
			return with(State.FAILED, why);
		}

		UpdateView checked(Instant at, String newest, URI newestNotes) {
			return new UpdateView(version, installable, checking, at, newest, newestNotes, state, failure, runningGames,
					automatic, previous, undone, updatedAt, installers, bytes, total, java);
		}

		UpdateView downloading(long changedBytes, long changedTotal) {
			return new UpdateView(version, installable, checking, lastCheck, latest, notes, State.DOWNLOADING, null,
					runningGames, automatic, previous, undone, updatedAt, installers, changedBytes, changedTotal,
					java);
		}

		UpdateView waiting(int games) {
			return new UpdateView(version, installable, checking, lastCheck, latest, notes, state, failure, games,
					automatic, previous, undone, updatedAt, installers, bytes, total, java);
		}

		UpdateView withAutomatic(boolean on) {
			return new UpdateView(version, installable, checking, lastCheck, latest, notes, state, failure,
					runningGames, on, previous, undone, updatedAt, installers, bytes, total, java);
		}

		UpdateView withJava(OutdatedJava outdated) {
			return new UpdateView(version, installable, checking, lastCheck, latest, notes, state, failure,
					runningGames, automatic, previous, undone, updatedAt, installers, bytes, total, outdated);
		}

		UpdateView withFolders(String changedPrevious, Undone changedUndone, Instant changedUpdatedAt) {
			return new UpdateView(version, installable, checking, lastCheck, latest, notes, state, failure,
					runningGames, automatic, changedPrevious, changedUndone, changedUpdatedAt, installers, bytes, total, java);
		}
	}
}
