package ch.fahsel.bestnode.client.catalogue;

import ch.fahsel.bestnode.client.engine.CatalogueEntry;
import ch.fahsel.bestnode.client.engine.EngineExitedException;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.play.Games;
import ch.fahsel.bestnode.client.reactive.LocalMachine;
import ch.fahsel.bestnode.client.settings.ClientSettings;
import ch.fahsel.bestnode.client.settings.Measurements;
import ch.fahsel.bestnode.client.settings.Processor;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.client.settings.SettingsConflictException;
import ch.fahsel.bestnode.client.settings.SettingsNotFoundException;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * Installs, updates and steps back catalogue engines, one after another (F25, server ADR 0039). An install picks the
 * first build that fits this machine, downloads it into {@code .partial}, checks it, unpacks the program into
 * {@code <folder>/<id>/<version>/}, writes the engine into the configuration and only then starts it: the
 * measurement (F22) is its test. A build that dies of an illegal instruction is removed and the next build is tried;
 * an engine that fails otherwise, or reports another {@code id name}, is removed with its files. The work is cancelled
 * when the client stops.
 */
@Component
public class Installs implements SmartLifecycle {

	private static final Logger LOG = LoggerFactory.getLogger(Installs.class);

	private static final String PARTIAL = ".partial";

	private final Catalogue catalogue;

	private final Downloads downloads;

	private final LocalMachine machine;

	private final Settings settings;

	private final Measurements measurements;

	private final Games games;

	private final CatalogueProperties properties;

	private final Clock clock = Clock.systemUTC();

	private final Sinks.Many<Job> jobs = Sinks.many().unicast().onBackpressureBuffer();

	private final Sinks.Many<Instant> changed = Sinks.many().multicast().directBestEffort();

	/** Where each catalogue engine's last job stands, by its catalogue id. */
	private final Map<String, InstallView> views = new ConcurrentHashMap<>();

	private final AtomicLong order = new AtomicLong();

	/** What cancels each catalogue engine's job while it waits or downloads, by catalogue id. */
	private final Map<String, Sinks.Empty<Void>> cancels = new ConcurrentHashMap<>();

	private volatile Disposable running;

	public Installs(Catalogue catalogue, Downloads downloads, LocalMachine machine, Settings settings,
			Measurements measurements, Games games, CatalogueProperties properties) {
		this.catalogue = catalogue;
		this.downloads = downloads;
		this.machine = machine;
		this.settings = settings;
		this.measurements = measurements;
		this.games = games;
		this.properties = properties;
	}

	/**
	 * Installs the catalogue engines, after the jobs asked for before.
	 *
	 * @throws SettingsConflictException when one of them is installed already or being installed
	 * @throws SettingsNotFoundException when the catalogue has no engine of an id
	 */
	public Mono<Void> install(List<String> ids) {
		return catalogue.engines().doOnNext(all -> {
			for (String id : ids) {
				CatalogueEngine engine = all.stream()
					.filter(each -> each.id().equals(id))
					.findFirst()
					.orElseThrow(() -> new SettingsNotFoundException("client.notInCatalogue", "id", id));
				if (installed(id).isPresent()) {
					throw new SettingsConflictException("client.installedAlready", "engine", engine.name());
				}
				if (busy(id)) {
					throw new SettingsConflictException("client.beingInstalled", "engine", engine.name());
				}
			}
			ids.stream().distinct().forEach(id -> ask(new Job(Kind.INSTALL, id, null)));
		}).then();
	}

	/**
	 * Updates a catalogue engine to the catalogue's version, keeping its key, after the jobs asked for before.
	 *
	 * @throws SettingsNotFoundException when no engine has the key or it is not from the catalogue
	 */
	public void update(String key) {
		ask(new Job(Kind.UPDATE, catalogueId(key), key));
	}

	/**
	 * Switches a catalogue engine back to the version before its last update.
	 *
	 * @throws SettingsNotFoundException when no engine has the key, it is not from the catalogue, or has no previous
	 *         version
	 */
	public void stepBack(String key) {
		EngineProperties.Engine engine = engine(key);
		if (engine.catalogue() == null || engine.catalogue().previous() == null) {
			throw new SettingsNotFoundException("client.noPreviousOf", "engine", key);
		}
		ask(new Job(Kind.STEP_BACK, engine.catalogue().id(), key));
	}

	/** Deletes the files of a catalogue engine that is no longer configured; nothing for another engine. */
	public Mono<Void> deleteFiles(String catalogueId) {
		return Mono.defer(() -> !CatalogueEngine.validId(catalogueId) || installed(catalogueId).isPresent()
				|| busy(catalogueId) ? Mono.empty()
				: machine.deleteTree(properties.folder().resolve(catalogueId)));
	}

	/** The bytes a catalogue engine's files take, 0 when it has none. */
	public Mono<Long> size(String catalogueId) {
		if (!CatalogueEngine.validId(catalogueId)) {
			return Mono.error(new SettingsNotFoundException("client.notInCatalogue", "id", catalogueId));
		}
		return machine.size(properties.folder().resolve(catalogueId));
	}

	/** The catalogue's engines as this machine sees them: whether a build fits, whether installed, the last job. */
	public Mono<List<CatalogueView>> view() {
		Processor processor = settings.processor();
		return catalogue.engines().map(all -> all.stream().map(engine -> {
			List<CatalogueEngine.Build> fitting = engine.fitting(processor);
			Optional<EngineProperties.Engine> installed = installed(engine.id());
			return new CatalogueView(engine.id(), engine.name(), engine.version(), engine.description(),
					engine.licence(), engine.licenceUrl().toString(), engine.source().toString(), engine.recommended(),
					fitting.isEmpty() ? null : fitting.getFirst().name(),
					fitting.isEmpty() ? 0 : fitting.getFirst().size(),
					installed.map(EngineProperties.Engine::name).orElse(null),
					installed.map(each -> each.catalogue().version()).orElse(null),
					installed.map(each -> !each.catalogue().version().equals(engine.version())).orElse(false),
					views.get(engine.id()));
		}).toList());
	}

	/** The jobs that ran or run, in the order they were asked for. */
	public List<InstallView> jobs() {
		return views.values().stream().sorted(Comparator.comparingLong(InstallView::order)).toList();
	}

	/** A tick whenever a job is asked for or moves on. */
	public Flux<Instant> changes() {
		return changed.asFlux();
	}

	/**
	 * Cancels the jobs that wait or download (F25: leaving the setup cancels its downloads); a job that unpacks or
	 * tests its engine already ends as it would.
	 */
	public void cancel() {
		views.values()
			.stream()
			.filter(view -> view.state() == State.QUEUED || view.state() == State.DOWNLOADING)
			.map(view -> cancels.get(view.id()))
			.filter(Objects::nonNull)
			.forEach(Sinks.Empty::tryEmitEmpty);
	}

	/** Whether a job waits or runs. */
	public boolean busy() {
		return views.values().stream().anyMatch(view -> !view.state().ended());
	}

	@Override
	public void start() {
		Path partial = properties.folder().resolve(PARTIAL);
		running = machine.deleteTree(partial)
			.onErrorResume(error -> {
				LOG.warn("{} could not be emptied: {}", partial, error.toString());
				return Mono.empty();
			})
			.thenMany(jobs.asFlux().concatMap(this::run))
			.subscribe(ignored -> {
			}, error -> LOG.error("Installing engines failed: {}", error.getMessage(), error));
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
		// after the measurements, before the web UI
		return Integer.MIN_VALUE + 2100;
	}

	/**
	 * Asks for the job, unless the catalogue engine has one that waits or runs: the check and the claim are one step,
	 * so that a second request at the same moment is refused.
	 *
	 * @throws SettingsConflictException when the engine has a job that has not ended
	 */
	private void ask(Job job) {
		InstallView queued = new InstallView(order.incrementAndGet(), job.id(), job.kind(), State.QUEUED, null, 0, 0,
				job.key(), null);
		InstallView now = views.compute(job.id(),
				(id, before) -> before == null || before.state().ended() ? queued : before);
		if (now != queued) {
			throw new SettingsConflictException("client.beingUpdated", "engine", job.id());
		}
		cancels.put(job.id(), Sinks.empty());
		changed();
		synchronized (jobs) {
			jobs.tryEmitNext(job);
		}
	}

	private Mono<Void> run(Job job) {
		return catalogue.engine(job.id())
			.flatMap(found -> found.map(Mono::just)
				.orElseGet(() -> Mono.error(new CatalogueException("the catalogue has no engine " + job.id()))))
			.flatMap(engine -> switch (job.kind()) {
				case INSTALL -> install(engine);
				case UPDATE -> update(engine, job.key());
				case STEP_BACK -> stepBack(engine, job.key());
			})
			.doOnSuccess(key -> {
				state(job.id(), view -> view.with(State.DONE, null).withKey(key));
				LOG.info("{}: {} done", job.kind().label(), job.id());
			})
			.onErrorResume(error -> {
				LOG.warn("{} of {} failed: {}", job.kind().label(), job.id(), error.getMessage());
				state(job.id(), view -> view.with(State.FAILED, error.getMessage()));
				return Mono.empty();
			})
			.then();
	}

	/** Installs the first build that runs here, as a new engine; emits its key. */
	private Mono<String> install(CatalogueEngine engine) {
		List<CatalogueEngine.Build> builds = engine.fitting(settings.processor());
		if (builds.isEmpty()) {
			return Mono.error(new CatalogueException("this computer cannot run any build of " + engine.name()));
		}
		return withLibraries(engine, builds).flatMap(found -> tryBuilds(engine, found, 0, null));
	}

	/**
	 * The builds whose shared libraries this computer has, in their order; fails naming the libraries of the first
	 * build when none is left, before anything is downloaded.
	 */
	private Mono<List<CatalogueEngine.Build>> withLibraries(CatalogueEngine engine,
			List<CatalogueEngine.Build> builds) {
		List<String> libraries = builds.stream().flatMap(build -> build.libraries().stream()).distinct().toList();
		return machine.missingLibraries(libraries).flatMap(missing -> {
			List<CatalogueEngine.Build> found = builds.stream()
				.filter(build -> build.libraries().stream().noneMatch(missing::contains))
				.toList();
			if (!found.isEmpty()) {
				return Mono.just(found);
			}
			List<String> lacking = builds.getFirst().libraries().stream().filter(missing::contains).toList();
			boolean one = lacking.size() == 1;
			return Mono.error(new CatalogueException(engine.name() + " needs the system "
					+ (one ? "library " : "libraries ") + String.join(", ", lacking)
					+ ", which this computer does not have; install " + (one ? "it" : "them")
					+ " with the system's package manager and try again"));
		});
	}

	/**
	 * Installs the build, or with an illegal instruction the next ones.
	 *
	 * @param original the engine updated as it was before, {@code null} for a new engine
	 */
	private Mono<String> tryBuilds(CatalogueEngine engine, List<CatalogueEngine.Build> builds, int index,
			EngineProperties.Engine original) {
		CatalogueEngine.Build build = builds.get(index);
		return tryBuild(engine, build, original).onErrorResume(EngineExitedException.class, exited -> {
			if (!exited.illegalInstruction()) {
				return Mono.error(exited);
			}
			if (index + 1 >= builds.size()) {
				return Mono.error(new CatalogueException("this processor cannot run any build of " + engine.name()));
			}
			LOG.info("The {} build of {} needs instructions this processor lacks; trying {}", build.name(),
					engine.name(), builds.get(index + 1).name());
			return tryBuilds(engine, builds, index + 1, original);
		});
	}

	private Mono<String> tryBuild(CatalogueEngine engine, CatalogueEngine.Build build,
			EngineProperties.Engine original) {
		String updated = original == null ? null : original.name();
		Path folder = properties.folder().resolve(engine.id()).resolve(engine.version());
		Path program = folder.resolve(build.fileName());
		Path download = properties.folder().resolve(PARTIAL).resolve(engine.id() + "-" + build.name());
		LOG.info("Downloading the {} build of {} {} from {}", build.name(), engine.name(), engine.version(),
				build.url());
		state(engine.id(), view -> view.downloading(build.name(), 0, build.size()));
		Mono<Path> downloaded = downloads.download(build, download,
				bytes -> state(engine.id(), view -> view.downloading(build.name(), bytes, build.size())));
		Mono<Path> cancelled = Mono.defer(() -> cancels.getOrDefault(engine.id(), Sinks.empty()).asMono())
			.then(Mono.error(() -> new CatalogueException("cancelled")));
		Mono<Path> unpacked = Mono.firstWithSignal(downloaded, cancelled)
			.doOnSuccess(done -> state(engine.id(), view -> view.with(State.UNPACKING, null)))
			.flatMap(file -> machine.unpack(file, build.archiveKind(), build.executable(), program)
				.onErrorResume(error -> deleteFolder(engine, folder, original).then(Mono.error(error))));
		return unpacked.flatMap(file -> configure(engine, build, file, updated))
			.flatMap(key -> test(engine, key).thenReturn(key)
				.onErrorResume(error -> undo(engine, key, original, folder).then(Mono.error(error))));
	}

	/** Writes the engine into the configuration before it is started for the first time; emits its key. */
	private Mono<String> configure(CatalogueEngine engine, CatalogueEngine.Build build, Path program, String updated) {
		var key = new AtomicReference<String>(updated);
		return settings.update(current -> {
			if (updated == null) {
				key.set(current.newEngineKey());
				return current.withEngine(new EngineProperties.Engine(key.get(), program.toString(), engine.options(),
						new CatalogueEntry(engine.id(), engine.version(), build.name())));
			}
			return current.withEngine(updated, before -> before.withCatalogue(program.toString(),
					new CatalogueEntry(engine.id(), engine.version(), build.name(), before.command(),
							before.catalogue().version())));
		}).map(changed -> key.get());
	}

	/** Measures the engine (F22), which starts it, and checks its {@code id name}. */
	private Mono<Void> test(CatalogueEngine engine, String key) {
		state(engine.id(), view -> view.with(State.TESTING, null).withKey(key));
		return measurements.measureNow(key).then(Mono.defer(() -> {
			String idName = games.idName(key).orElse("");
			if (!idName.startsWith(engine.idName())) {
				return Mono.error(new CatalogueException(engine.name() + " reported itself as \"" + idName
						+ "\" instead of \"" + engine.idName() + "\"; it was removed"));
			}
			LOG.info("{} {} is installed as {}", engine.name(), engine.version(), key);
			return Mono.empty();
		}));
	}

	/**
	 * Takes a failed build back: a new engine is removed, an updated one is configured as it was before; the new
	 * version's folder is deleted.
	 */
	private Mono<Void> undo(CatalogueEngine engine, String key, EngineProperties.Engine original, Path folder) {
		return settings.update(current -> {
			if (current.engine(key).isEmpty()) {
				return current;
			}
			return original == null ? current.withoutEngine(key) : current.withEngine(key, after -> original);
		}).then(deleteFolder(engine, folder, original)).onErrorResume(error -> {
			LOG.warn("{} could not be taken back: {}", engine.name(), error.toString());
			return Mono.empty();
		});
	}

	/**
	 * Deletes a failed version's folder, unless the engine as it was before still uses it: after a step back, an update
	 * to the same version again goes to the folder its previous version lives in.
	 */
	private Mono<Void> deleteFolder(CatalogueEngine engine, Path folder, EngineProperties.Engine original) {
		boolean used = original != null && (inside(original.command(), folder)
				|| original.catalogue() != null && inside(original.catalogue().previous(), folder));
		return used ? Mono.empty() : machine.deleteTree(folder).onErrorResume(error -> {
			LOG.warn("{}'s folder {} could not be deleted: {}", engine.name(), folder, error.toString());
			return Mono.empty();
		});
	}

	private static boolean inside(String command, Path folder) {
		return command != null && Path.of(command).toAbsolutePath().normalize()
			.startsWith(folder.toAbsolutePath().normalize());
	}

	/** Downloads the catalogue's version next to the installed one and switches to it; keeps the one before. */
	private Mono<String> update(CatalogueEngine engine, String key) {
		EngineProperties.Engine before = engine(key);
		if (before.catalogue().version().equals(engine.version())) {
			return Mono.error(new SettingsConflictException("client.atVersion", "engine", engine.name(), "version", engine.version()));
		}
		List<CatalogueEngine.Build> builds = engine.fitting(settings.processor());
		if (builds.isEmpty()) {
			return Mono.error(new CatalogueException("this computer cannot run any build of " + engine.name() + " "
					+ engine.version()));
		}
		String older = before.catalogue().previousVersion();
		return withLibraries(engine, builds).flatMap(found -> tryBuilds(engine, found, 0, before))
			.flatMap(done -> older == null || older.equals(engine.version()) ? Mono.just(done)
					: machine.deleteTree(properties.folder().resolve(engine.id()).resolve(older)).thenReturn(done));
	}

	/** Switches back to the version before the last update, which is kept until the next one. */
	private Mono<String> stepBack(CatalogueEngine engine, String key) {
		state(engine.id(), view -> view.with(State.TESTING, null));
		return settings.update(current -> current.withEngine(key, now -> {
			CatalogueEntry entry = now.catalogue();
			if (entry == null || entry.previous() == null) {
				throw new SettingsNotFoundException("client.noPreviousOf", "engine", key);
			}
			return now.withCatalogue(entry.previous(), new CatalogueEntry(entry.id(), entry.previousVersion(), null,
					now.command(), entry.version()));
		})).then(measurements.measureNow(key)).thenReturn(key);
	}

	private Optional<EngineProperties.Engine> installed(String catalogueId) {
		return settings.current()
			.engines()
			.stream()
			.filter(engine -> engine.catalogue() != null && engine.catalogue().id().equals(catalogueId))
			.findFirst();
	}

	private boolean busy(String catalogueId) {
		InstallView view = views.get(catalogueId);
		return view != null && !view.state().ended();
	}

	private EngineProperties.Engine engine(String key) {
		ClientSettings current = settings.current();
		return current.engine(key).orElseThrow(() -> new SettingsNotFoundException("client.noEngine", "name", key));
	}

	private String catalogueId(String key) {
		EngineProperties.Engine engine = engine(key);
		if (engine.catalogue() == null) {
			throw new SettingsNotFoundException("client.notFromCatalogue", "engine", key);
		}
		return engine.catalogue().id();
	}

	private void state(String id, UnaryOperator<InstallView> change) {
		views.computeIfPresent(id, (ignored, view) -> change.apply(view));
		changed();
	}

	private void changed() {
		changed.tryEmitNext(clock.instant());
	}

	/** What the UI asked for. */
	private record Job(Kind kind, String id, String key) {
	}

	/** The kinds of job, written in lower case in JSON. */
	public enum Kind {

		@JsonProperty("install")
		INSTALL("Installing"),

		@JsonProperty("update")
		UPDATE("Updating"),

		@JsonProperty("step-back")
		STEP_BACK("Stepping back");

		private final String label;

		Kind(String label) {
			this.label = label;
		}

		String label() {
			return label;
		}
	}

	/** Where a job stands, written in lower case in JSON. */
	public enum State {

		@JsonProperty("queued")
		QUEUED,

		@JsonProperty("downloading")
		DOWNLOADING,

		@JsonProperty("unpacking")
		UNPACKING,

		@JsonProperty("testing")
		TESTING,

		@JsonProperty("done")
		DONE,

		@JsonProperty("failed")
		FAILED;

		public boolean ended() {
			return this == DONE || this == FAILED;
		}
	}

	/**
	 * A catalogue engine's last job.
	 *
	 * @param order when it was asked for, among the jobs
	 * @param id the catalogue id
	 * @param kind install, update or step back
	 * @param state where it stands
	 * @param build the build being downloaded or tested
	 * @param bytes the bytes downloaded
	 * @param total the bytes of the download
	 * @param key the engine's key once it is configured
	 * @param failure why it failed
	 */
	public record InstallView(long order, String id, Kind kind, State state, String build, long bytes, long total,
			String key, String failure) {

		InstallView with(State changed, String why) {
			return new InstallView(order, id, kind, changed, build, bytes, total, key, why);
		}

		InstallView withKey(String changed) {
			return new InstallView(order, id, kind, state, build, bytes, total, Objects.requireNonNullElse(changed, key),
					failure);
		}

		InstallView downloading(String changedBuild, long changedBytes, long changedTotal) {
			return new InstallView(order, id, kind, State.DOWNLOADING, changedBuild, changedBytes, changedTotal, key,
					null);
		}
	}

	/**
	 * A catalogue engine as the web UI shows it.
	 *
	 * @param id the catalogue id
	 * @param name its name
	 * @param version the catalogue's version
	 * @param description one sentence
	 * @param licence its SPDX licence
	 * @param licenceUrl its licence
	 * @param source its source
	 * @param recommended whether the wizard ticks it
	 * @param build the build this machine would get, {@code null} when none fits
	 * @param size that build's download size
	 * @param installedKey the key of the engine installed from it, {@code null} when none is
	 * @param installedVersion that engine's version
	 * @param updatable whether the installed version is not the catalogue's
	 * @param job its last job, {@code null} before one
	 */
	public record CatalogueView(String id, String name, String version, String description, String licence,
			String licenceUrl, String source, boolean recommended, String build, long size, String installedKey,
			String installedVersion, boolean updatable, InstallView job) {
	}
}
