package ch.fahsel.bestnode.client.ui;

import ch.fahsel.bestnode.client.catalogue.Installs;
import ch.fahsel.bestnode.client.i18n.Messages;
import ch.fahsel.bestnode.client.i18n.Text;
import ch.fahsel.bestnode.client.i18n.Translatable;
import ch.fahsel.bestnode.client.update.Updates;
import ch.fahsel.bestnode.client.engine.AutoJoinProperties;
import ch.fahsel.bestnode.client.engine.CatalogueEntry;
import ch.fahsel.bestnode.client.engine.EngineException;
import ch.fahsel.bestnode.client.engine.EngineInfo;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.ShownNames;
import ch.fahsel.bestnode.client.engine.UciOption;
import ch.fahsel.bestnode.client.link.ConnectionState;
import ch.fahsel.bestnode.client.link.Connections;
import ch.fahsel.bestnode.client.link.LimitsUnavailableException;
import ch.fahsel.bestnode.client.link.ServerLink;
import ch.fahsel.bestnode.client.play.Games;
import ch.fahsel.bestnode.client.reactive.LocalMachine;
import ch.fahsel.bestnode.client.settings.InvalidInputException;
import ch.fahsel.bestnode.client.settings.ClientSettings;
import ch.fahsel.bestnode.client.settings.Hardware;
import ch.fahsel.bestnode.client.settings.Measurements;
import ch.fahsel.bestnode.client.settings.Processor;
import ch.fahsel.bestnode.client.play.LimitsProperties;
import ch.fahsel.bestnode.client.settings.ServersProperties;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.client.settings.SettingsConflictException;
import ch.fahsel.bestnode.client.settings.SettingsNotFoundException;
import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.Limits;
import ch.fahsel.bestnode.protocol.LimitsChange;
import ch.fahsel.bestnode.protocol.LimitsCheck;
import ch.fahsel.bestnode.protocol.LimitsImpact;
import ch.fahsel.bestnode.protocol.LimitsState;
import ch.fahsel.bestnode.protocol.Lowering;
import ch.fahsel.bestnode.protocol.Message;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import ch.fahsel.bestnode.client.settings.Share;
import java.util.Arrays;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.core.codec.CodecException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.server.RequestPredicate;
import org.springframework.web.reactive.function.server.RequestPredicates;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import org.springframework.web.server.ServerWebInputException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** The JSON API and the event stream of the web UI (spec F10, "HTTP API of the UI"), and its static files. */
@Component
class UiApi {

	/** The login item of a client in a container (F31): there is none. */
	private static final LocalMachine.LoginItem IN_A_CONTAINER = new LocalMachine.LoginItem(false, false,
			Text.of("client.loginItem.container"), null);

	private static final Logger LOG = LoggerFactory.getLogger(UiApi.class);

	private static final RequestPredicate READ = RequestPredicates.method(HttpMethod.GET)
		.or(RequestPredicates.method(HttpMethod.HEAD));

	private static final Duration HEARTBEAT = Duration.ofSeconds(15);

	private static final Duration LOAD_INTERVAL = Duration.ofMillis(500);

	/** The wizard's auto-join: standard chess, any time, MultiPV, pondering, format and owner (F25). */
	private static final AutoJoinProperties BROADEST = new AutoJoinProperties(true, List.of("standard"), null, null,
			null, "any", List.of(), null, List.of());

	/** How often the catalogue's progress is sent at most (F25). */
	private static final Duration CATALOGUE_INTERVAL = Duration.ofMillis(250);

	/** The length of a new engine's key (F23). */
	private final Settings settings;

	private final EngineOptions options;

	private final LocalMachine machine;

	private final LogTail log;

	private final UiProperties properties;

	private final Connections connections;

	private final Games games;

	private final Measurements measurements;

	private final Installs installs;

	private final SetupProperties setup;

	private final Quit quit;

	private final Updates updates;

	private final ServerLink link;

	UiApi(Settings settings, EngineOptions options, LocalMachine machine, LogTail log, UiProperties properties,
			Connections connections, Games games, Measurements measurements, Installs installs, SetupProperties setup,
			Quit quit, Updates updates, ServerLink link) {
		this.link = link;
		this.updates = updates;
		this.installs = installs;
		this.setup = setup;
		this.quit = quit;
		this.games = games;
		this.measurements = measurements;
		this.settings = settings;
		this.options = options;
		this.machine = machine;
		this.log = log;
		this.properties = properties;
		this.connections = connections;
	}

	/**
	 * The API and the UI's files.
	 *
	 * @param files the UI's static files by their path, read into memory at start, so that they are still served
	 *        when a new build replaces the jar of a running client
	 */
	RouterFunction<ServerResponse> routes(Map<String, byte[]> files) {
		return RouterFunctions.route()
			.GET("/api/ping", request -> ServerResponse.noContent().build())
			.GET("/api/settings", request -> ok(view(settings.current())))
			.POST("/api/engines", this::addEngine)
			.PUT("/api/engines/{name}", this::changeEngine)
			.DELETE("/api/engines/{name}", this::removeEngine)
			.POST("/api/engines/{name}/enabled", this::enableEngine)
			.POST("/api/engines/{name}/update", this::updateEngine)
			.POST("/api/engines/{name}/previous", this::previousEngine)
			.GET("/api/catalogue", request -> installs.view().flatMap(UiApi::ok))
			.GET("/api/catalogue/{id}/size", request -> installs.size(request.pathVariable("id"))
				.flatMap(bytes -> ok(new SizeView(bytes))))
			.POST("/api/catalogue/install", this::install)
			.POST("/api/catalogue/cancel", request -> Mono.fromRunnable(installs::cancel)
				.then(ServerResponse.accepted().build()))
			.GET("/api/setup", this::setupView)
			.PUT("/api/setup/share", this::saveShare)
			.PUT("/api/setup/play", this::savePlaySetup)
			.PUT("/api/login-item", this::saveLoginItem)
			.PUT("/api/tray", this::saveTray)
			.PUT("/api/language", this::saveLanguage)
			.PUT("/api/servers/{id}/connect-at-start", this::saveConnectAtStart)
			.POST("/api/quit", request -> Mono.fromRunnable(quit::ask).then(ServerResponse.accepted().build()))
			.GET("/api/update", request -> ok(updates.view()))
			.POST("/api/update/check", request -> Mono.fromRunnable(updates::checkNow)
				.then(ServerResponse.accepted().build()))
			.POST("/api/update/install", request -> Mono.fromRunnable(updates::install)
				.then(ServerResponse.accepted().build()))
			.POST("/api/update/previous", request -> Mono.fromRunnable(updates::stepBack)
				.then(ServerResponse.accepted().build()))
			.PUT("/api/update/automatic", request -> request.bodyToMono(EnabledBody.class)
				.flatMap(body -> updates.automatic(body.enabled()))
				.flatMap(UiApi::ok))
			.GET("/api/engines/{name}/options", this::knownOptions)
			.POST("/api/engines/{name}/options/read", this::readOptions)
			.PUT("/api/engines/{name}/options", this::saveOptions)
			.POST("/api/servers", this::addServer)
			.PUT("/api/servers/{id}", this::changeServer)
			.DELETE("/api/servers/{id}", this::removeServer)
			.POST("/api/servers/{id}/connect", this::connect)
			.POST("/api/servers/{id}/authorize", this::authorize)
			.POST("/api/servers/{id}/sign-in", this::signIn)
			.POST("/api/disconnect", this::disconnect)
			.POST("/api/games/{gameId}/{color}/release", this::release)
			.PUT("/api/play", this::savePlay)
			.POST("/api/play/limits/check", this::checkLimits)
			.DELETE("/api/play/lowering", this::keepLimits)
			.POST("/api/play/measure", this::measureAgain)
			.GET("/api/files", this::files)
			.GET("/api/events", request -> ServerResponse.ok()
				.contentType(MediaType.TEXT_EVENT_STREAM)
				.body(BodyInserters.fromServerSentEvents(events())))
			.route(RequestPredicates.path("/").and(READ), request -> file(files, "index.html"))
			.route(RequestPredicates.path("/**").and(READ), request -> file(files, request.path().substring(1)))
			.build()
			.filter((request, next) -> next.handle(request).onErrorResume(error -> failure(error, request)));
	}

	private static Mono<ServerResponse> file(Map<String, byte[]> files, String path) {
		byte[] content = files.get(path);
		if (content == null) {
			return ServerResponse.notFound().build();
		}
		return ServerResponse.ok()
			.contentType(MediaTypeFactory.getMediaType(path).orElse(MediaType.APPLICATION_OCTET_STREAM))
			.bodyValue(content);
	}

	/** Adds an engine under a new key of {@value ClientSettings#KEY_LENGTH} random characters (F23), and answers with the key. */
	private Mono<ServerResponse> addEngine(ServerRequest request) {
		var key = new AtomicReference<String>();
		return unlocked().then(request.bodyToMono(EngineBody.class)).flatMap(body -> settings.update(current -> {
			key.set(current.newEngineKey());
			EngineProperties.Engine engine = body.engine(key.get(), true, Map.of());
			checkDisplayName(current, engine);
			return current.withEngine(engine);
		})).doOnNext(changed -> measure(changed, key.get()))
			.flatMap(changed -> created(new AddedView(key.get(), view(changed))));
	}

	/**
	 * Refuses a display name that another engine of this client is shown under, ignoring case (F23).
	 *
	 * @throws IllegalArgumentException naming the other engine
	 */
	private void checkDisplayName(ClientSettings current, EngineProperties.Engine engine) {
		if (engine.displayName() == null) {
			return;
		}
		List<EngineProperties.Engine> others = current.engines()
			.stream()
			.filter(other -> !other.name().equals(engine.name()))
			.toList();
		ShownNames.of(others, games::idName).values().stream()
			.map(ShownNames.Shown::name)
			.filter(shown -> shown.equalsIgnoreCase(engine.displayName()))
			.findFirst()
			.ifPresent(shown -> {
				throw new InvalidInputException("client.nameTaken", "name", shown);
			});
	}

	private Mono<ServerResponse> changeEngine(ServerRequest request) {
		String name = request.pathVariable("name");
		return unlocked().then(request.bodyToMono(EngineBody.class)).flatMap(body -> {
			// read and changed in one step, so that options saved in between are kept
			var seen = new AtomicReference<EngineProperties.Engine>();
			var made = new AtomicReference<EngineProperties.Engine>();
			return settings.update(current -> {
				EngineProperties.Engine was = current.engine(name)
					.orElseThrow(() -> new SettingsNotFoundException("client.noEngine", "name", name));
				EngineProperties.Engine changed = body
					.engine(name, body.enabled() == null ? was.enabled() : body.enabled(), was.options(), was)
					.withAutoJoin(was.autoJoin())
					// stale by its digest if the command, arguments or folder changed (F22)
					.withFootprint(was.footprint());
				checkDisplayName(current, changed);
				seen.set(was);
				made.set(changed);
				return current.withEngine(name, engine -> changed);
			}).doOnNext(changed -> {
				EngineProperties.Engine before = seen.get();
				EngineProperties.Engine after = made.get();
				if (!before.command().equals(after.command()) || !before.arguments().equals(after.arguments())
						|| !Objects.equals(before.workingDirectory(), after.workingDirectory())) {
					options.forget(name);
					games.forget(name);
				}
				measure(changed, name);
			});
		}).flatMap(changed -> ok(view(changed)));
	}

	private Mono<ServerResponse> removeEngine(ServerRequest request) {
		String name = request.pathVariable("name");
		boolean files = request.queryParam("files").map(Boolean::parseBoolean).orElse(false);
		var removed = new AtomicReference<EngineProperties.Engine>();
		return unlocked().then(settings.update(current -> {
			removed.set(current.engine(name).orElse(null));
			return current.withoutEngine(name);
		}))
			.doOnNext(changed -> {
				options.forget(name);
				games.forget(name);
			})
			// a catalogue engine's files, when its owner asked for that (F25)
			.flatMap(changed -> files && removed.get() != null && removed.get().catalogue() != null
					? installs.deleteFiles(removed.get().catalogue().id()).thenReturn(changed) : Mono.just(changed))
			.flatMap(changed -> ok(view(changed)));
	}

	/** Whether the client starts at login; never in a container, whose restart policy starts it (F31). */
	private Mono<LocalMachine.LoginItem> loginItem() {
		return settings.container() ? Mono.just(IN_A_CONTAINER) : machine.loginItem();
	}

	private Mono<LocalMachine.LoginItem> loginItem(boolean on) {
		return settings.container() ? Mono.just(IN_A_CONTAINER) : machine.loginItem(on);
	}

	/** What the setup wizard starts from (F25). */
	private Mono<ServerResponse> setupView(ServerRequest request) {
		return Mono.zip(machine.hostName(), loginItem()).flatMap(found -> {
			ClientSettings current = settings.current();
			return ok(new SetupView(found.getT1(),
					setup.defaultServer() == null ? null : setup.defaultServer().toString(),
					current.engines().isEmpty() && current.servers().isEmpty(), current.connectAtStart(),
					Share.of(current.limits(), settings.hardware()).orElse(null),
					Arrays.stream(Share.values())
						.collect(Collectors.toMap(share -> share.name().toLowerCase(Locale.ROOT),
								share -> share.limits(current.limits(), settings.hardware()))),
					LoginItemView.of(found.getT2(), request)));
		});
	}

	/** Step 2: sets the hard limits to one of the three choices (F25). */
	private Mono<ServerResponse> saveShare(ServerRequest request) {
		return unlocked().then(request.bodyToMono(ShareBody.class)).flatMap(body -> {
			if (body.share() == null) {
				throw new InvalidInputException("client.share");
			}
			return settings.update(current -> current.withLimitsSetOffline(body.share().limits(current.limits(),
					settings.hardware())));
		}).flatMap(changed -> ok(view(changed)));
	}

	/**
	 * Step 4 (F25): auto-join with the broadest criteria for the engines named, connect at start, start at login. The
	 * wizard connects afterwards with Connect, which waits for the measurements.
	 */
	private Mono<ServerResponse> savePlaySetup(ServerRequest request) {
		return unlocked().then(request.bodyToMono(PlaySetupBody.class)).flatMap(body -> settings.update(current -> {
			ClientSettings changed = current;
			for (String key : body.autoJoin() == null ? List.<String>of() : body.autoJoin()) {
				changed = changed.withEngine(key, engine -> engine.withAutoJoin(BROADEST));
			}
			return changed.withConnectAtStart(body.connectAtStart());
		}).flatMap(changed -> body.startAtLogin() == null ? Mono.just(changed)
				: loginItem(body.startAtLogin()).thenReturn(changed)))
			.flatMap(changed -> ok(view(changed)));
	}

	/** Starts the client at login, or no longer (F25). */
	private Mono<ServerResponse> saveLoginItem(ServerRequest request) {
		return request.bodyToMono(EnabledBody.class).flatMap(body -> loginItem(body.enabled()))
			.flatMap(item -> ok(LoginItemView.of(item, request)));
	}

	/** Shows the tray icon, or no longer (F29); not locked while connected, since it changes nothing of the play. */
	private Mono<ServerResponse> saveTray(ServerRequest request) {
		return request.bodyToMono(EnabledBody.class)
			.flatMap(body -> settings.update(current -> current.withTray(body.enabled())))
			.flatMap(changed -> ok(view(changed)));
	}

	/**
	 * Chooses the language of the web UI and the tray, or Automatic with {@code null} (F48); not locked while
	 * connected, since it changes nothing of the play.
	 */
	private Mono<ServerResponse> saveLanguage(ServerRequest request) {
		return request.bodyToMono(LanguageBody.class).flatMap(body -> {
			String language = body.language() == null ? "" : body.language().strip();
			if (!language.isEmpty() && !Messages.BUNDLED.has(language)) {
				throw new InvalidInputException("client.noLanguage", "language", language);
			}
			return settings.update(current -> current.withLanguage(body.language()));
		}).flatMap(changed -> ok(view(changed)));
	}

	/** Connects to this server after start, or to none (F25); one server at most. */
	private Mono<ServerResponse> saveConnectAtStart(ServerRequest request) {
		String id = request.pathVariable("id");
		return request.bodyToMono(EnabledBody.class)
			.flatMap(body -> settings.update(current -> {
				current.server(id).orElseThrow(() -> new SettingsNotFoundException("client.noServer", "id", id));
				return current.withConnectAtStart(body.enabled() ? id : id.equals(current.connectAtStart()) ? null
						: current.connectAtStart());
			}))
			.flatMap(changed -> ok(view(changed)));
	}

	/** Installs catalogue engines (F25); the progress comes as {@code catalogue} events. */
	private Mono<ServerResponse> install(ServerRequest request) {
		return unlocked().then(request.bodyToMono(InstallBody.class))
			.flatMap(body -> installs.install(body.ids() == null ? List.of() : body.ids()))
			.then(ServerResponse.accepted().build());
	}

	/** Updates a catalogue engine to the catalogue's version (F25). */
	private Mono<ServerResponse> updateEngine(ServerRequest request) {
		String name = request.pathVariable("name");
		return unlocked().then(Mono.fromRunnable(() -> installs.update(name))).then(ServerResponse.accepted().build());
	}

	/** Switches a catalogue engine back to its previous version (F25). */
	private Mono<ServerResponse> previousEngine(ServerRequest request) {
		String name = request.pathVariable("name");
		return unlocked().then(Mono.fromRunnable(() -> installs.stepBack(name)))
			.then(ServerResponse.accepted().build());
	}

	private Mono<ServerResponse> enableEngine(ServerRequest request) {
		String name = request.pathVariable("name");
		return unlocked().then(request.bodyToMono(EnabledBody.class))
			.flatMap(body -> settings.update(current -> current.withEngine(name, engine -> engine.withEnabled(body.enabled()))))
			.doOnNext(changed -> measure(changed, name))
			.flatMap(changed -> ok(view(changed)));
	}

	private Mono<ServerResponse> knownOptions(ServerRequest request) {
		String name = request.pathVariable("name");
		EngineProperties.Engine engine = engine(name);
		return options.known(name).map(info -> ok(optionsView(engine, info)))
			.orElseGet(() -> ServerResponse.noContent().build());
	}

	private Mono<ServerResponse> readOptions(ServerRequest request) {
		String name = request.pathVariable("name");
		return options.read(name).flatMap(info -> ok(optionsView(engine(name), info)));
	}

	private Mono<ServerResponse> saveOptions(ServerRequest request) {
		String name = request.pathVariable("name");
		return unlocked().then(request.bodyToMono(OptionsBody.class)).flatMap(body -> {
			EngineInfo info = options.known(name)
				.orElseThrow(() -> new SettingsConflictException("client.readOptionsFirst"));
			Map<String, String> keep = EngineOptions.toKeep(info, body.options() == null ? Map.of() : body.options());
			return settings.update(current -> current.withEngine(name, engine -> engine.withOptions(keep)))
				.doOnNext(changed -> measure(changed, name))
				.map(changed -> optionsView(changed.engine(name).orElseThrow(), info));
		}).flatMap(UiApi::ok);
	}

	/**
	 * Saves the Play tab (F22): the limits, the pick, the engines' order and their auto-join criteria, all or nothing.
	 * It measures nothing: an engine is measured when it is added or enabled and when its command or options change,
	 * and all of them on request. Chess960 is refused for an engine whose options were read and lack
	 * {@code UCI_Chess960}.
	 */
	private Mono<ServerResponse> savePlay(ServerRequest request) {
		return Mono.defer(() -> locked() ? request.bodyToMono(PlayBody.class).flatMap(this::changeLimits)
				: savePlayOffline(request));
	}

	private Mono<ServerResponse> savePlayOffline(ServerRequest request) {
		return unlocked().then(idle()).then(request.bodyToMono(PlayBody.class)).flatMap(body -> {
			Map<String, AutoJoinProperties> criteria = body.autoJoin() == null ? Map.of() : body.autoJoin();
			criteria.forEach((name, autoJoin) -> {
				if (autoJoin == null) {
					throw new InvalidInputException("client.autoJoinEmpty", "engine", name);
				}
				autoJoin.problem().ifPresent(problem -> {
					throw new InvalidInputException("client.autoJoinProblem", "engine", name, "problem", problem);
				});
				boolean chess960 = options.known(name).map(info -> capabilities(info).contains("Chess960")).orElse(true);
				if (autoJoin.wantsChess960() && !chess960) {
					throw new InvalidInputException("client.noChess960", "engine", name);
				}
			});
			return settings.update(current -> {
				criteria.keySet().forEach(name -> current.engine(name)
					.orElseThrow(() -> new InvalidInputException("client.noEngine", "name", name)));
				LimitsBody limits = body.limits() == null ? new LimitsBody(null, null, null) : body.limits();
				ClientSettings changed = current.withLimitsSetOffline(new LimitsProperties(current.limits().announced(),
						limits.threads(), limits.memoryGb(), limits.autoJoinPercent(), body.autoJoinPick()));
				if (body.order() != null) {
					changed = changed.withOrder(body.order());
				}
				for (var entry : criteria.entrySet()) {
					changed = changed.withEngine(entry.getKey(), engine -> engine.withAutoJoin(entry.getValue()));
				}
				return changed;
			});
		}).flatMap(changed -> ok(view(changed)));
	}

	/**
	 * Changes the limits while connected (F44, ADR 0060 of bestnode-server): only the limits may differ from the
	 * settings; the server applies a raise and a lowering that everything committed fits at once, and a lowering that
	 * does not only with the owner's choice. The limits set are saved once the server took them.
	 */
	private Mono<ServerResponse> changeLimits(PlayBody body) {
		return changeable().then(Mono.defer(() -> {
			ClientSettings current = settings.current();
			lockedPartProblem(body, current).ifPresent(problem -> {
				LOG.info("Refusing to change {} while connected", problem);
				throw new SettingsConflictException("client.lockedEngines");
			});
			LimitsProperties changed = limitsOf(body.limits(), current);
			Limits target = settings.resolved(changed);
			Lowering.When when = body.when() == null || body.when().isBlank() ? null : when(body.when());
			return link.limits(id -> new LimitsChange(id, target, when, body.endGames(), body.impact()))
				.flatMap(answer -> switch (answer) {
					case LimitsState ignored -> settings.update(before -> before.withLimits(changed))
						.flatMap(saved -> ok(view(saved)));
					case LimitsImpact impact -> refused(impact);
					default -> Mono.error(new LimitsUnavailableException("client.serverAnswered", "answer", answer.getClass().getSimpleName()));
				});
		}));
	}

	/** What lowering the limits to these costs now (F44); offline nothing. */
	private Mono<ServerResponse> checkLimits(ServerRequest request) {
		return request.bodyToMono(LimitsBody.class).flatMap(body -> {
			if (!link.limitsChangeable()) {
				return ok(new CheckView(false, null));
			}
			Limits target = settings.resolved(limitsOf(body, settings.current()));
			return link.limits(id -> new LimitsCheck(id, target)).flatMap(answer -> answer instanceof LimitsImpact impact
					&& impact.refused() == null ? ok(new CheckView(impact.lowering(), impact))
							: answer instanceof LimitsImpact impact ? refused(impact)
									: Mono.error(new LimitsUnavailableException("client.serverAnswered", "answer", answer.getClass().getSimpleName())));
		});
	}

	/**
	 * Ends the pending lowering (F44): the limits before it are set again, as the server takes them, and saved as the
	 * limits set.
	 */
	private Mono<ServerResponse> keepLimits(ServerRequest request) {
		return changeable().then(Mono.defer(() -> {
			Settings.InForce live = settings.inForce().orElseThrow(() -> new LimitsUnavailableException("client.notConnected"));
			if (live.lowering() == null) {
				throw new SettingsConflictException("client.noLowering");
			}
			Limits from = loweringFrom(live);
			return link.limits(id -> new LimitsChange(id, from, null, List.of(), null)).flatMap(answer -> switch (answer) {
				case LimitsState state -> settings.update(before -> before.withLimits(settings.settable(state.current())))
					.flatMap(saved -> ok(view(saved)));
				case LimitsImpact impact -> refused(impact);
				default -> Mono.error(new LimitsUnavailableException("client.serverAnswered", "answer", answer.getClass().getSimpleName()));
			});
		}));
	}

	/** Completes when the limits can be changed while connected: the server speaks protocol 0.17 or later (F44). */
	private Mono<Void> changeable() {
		return Mono.defer(() -> link.limitsChangeable() ? Mono.empty()
				: Mono.error(new SettingsConflictException("client.locked")));
	}

	/** The limits in force before the pending lowering: remembered for the server, else those in force. */
	private Limits loweringFrom(Settings.InForce live) {
		return settings.current()
			.serverLimits()
			.of(live.server())
			.filter(known -> known.lowering() != null)
			.map(known -> known.limits(live.current().autoJoinPick()))
			.orElse(live.current());
	}

	/** A change the server did not take: 409 with its fresh impact, for the dialog. */
	private static Mono<ServerResponse> refused(LimitsImpact impact) {
		return ServerResponse.status(HttpStatus.CONFLICT)
			.contentType(MediaType.APPLICATION_JSON)
			.bodyValue(new RefusedView(impact.refused() == null ? "the lowering needs a choice" : impact.refused(),
					impact.lowering(), impact));
	}

	/** The limits of the body with the number of announced engines and the pick as set. */
	private static LimitsProperties limitsOf(LimitsBody body, ClientSettings current) {
		LimitsBody limits = body == null ? new LimitsBody(null, null, null) : body;
		return new LimitsProperties(current.limits().announced(), limits.threads(), limits.memoryGb(),
				limits.autoJoinPercent(), current.limits().autoJoinPick());
	}

	/** What of the Play tab apart from the limits differs from the settings, which are locked while connected. */
	private static Optional<String> lockedPartProblem(PlayBody body, ClientSettings current) {
		if (body.autoJoinPick() != null && !body.autoJoinPick().isBlank()
				&& Limits.AutoJoinPick.of(body.autoJoinPick().strip()).orElse(null) != current.limits().pick()) {
			return Optional.of("the pick");
		}
		if (body.order() != null && !body.order().equals(current.engines().stream().map(EngineProperties.Engine::name).toList())) {
			return Optional.of("the order");
		}
		if (body.autoJoin() != null) {
			for (var entry : body.autoJoin().entrySet()) {
				AutoJoinProperties saved = current.engine(entry.getKey())
					.map(EngineProperties.Engine::autoJoin)
					.orElse(null);
				AutoJoinProperties shown = saved == null ? AutoJoinProperties.off() : saved;
				if (!Objects.equals(entry.getValue(), shown) && !Objects.equals(entry.getValue(), saved)) {
					return Optional.of("auto-join of " + entry.getKey());
				}
			}
		}
		return Optional.empty();
	}

	private static Lowering.When when(String value) {
		return switch (value.strip()) {
			case "now" -> Lowering.When.NOW;
			case "after-games" -> Lowering.When.AFTER_GAMES;
			case "after-tournaments" -> Lowering.When.AFTER_TOURNAMENTS;
			default -> throw new InvalidInputException("client.when", "value", value);
		};
	}

	/**
	 * Measures every enabled engine again, also those whose footprint is current (F22): for an engine whose use changed
	 * without a change the client sees, such as a new network file it loads.
	 */
	private Mono<ServerResponse> measureAgain(ServerRequest request) {
		return unlocked().then(idle())
			.then(Mono.fromRunnable(measurements::measureEnabledAgain))
			.then(Mono.defer(() -> ServerResponse.accepted()
				.contentType(MediaType.APPLICATION_JSON)
				.bodyValue(view(settings.current()))));
	}

	/**
	 * Completes when the configuration may change: not while connected (F22), so that the server always has what the
	 * client measured and announced.
	 */
	private Mono<Void> unlocked() {
		return Mono.defer(() -> locked()
				? Mono.error(new SettingsConflictException("client.locked"))
				: Mono.empty());
	}

	/**
	 * Completes while no measurement runs (F22): the Play tab is not saved again, and the client does not connect,
	 * before the engines are measured.
	 */
	private Mono<Void> idle() {
		return Mono.defer(() -> measurements.measuring()
				? Mono.error(new SettingsConflictException("client.measuring"))
				: installs.busy()
						? Mono.error(new SettingsConflictException("client.installing"))
						: Mono.empty());
	}

	/** Whether the client is connected or on its way to or from a server (F22). */
	private boolean locked() {
		ConnectionState.Phase phase = connections.state().phase();
		return phase != ConnectionState.Phase.OFFLINE && phase != ConnectionState.Phase.REFUSED
				&& phase != ConnectionState.Phase.LOST;
	}

	/** Measures the engine after it was saved, if it is enabled (F22). */
	private void measure(ClientSettings changed, String name) {
		changed.engine(name)
			.filter(EngineProperties.Engine::enabled)
			.ifPresent(engine -> measurements.measure(List.of(name)));
	}

	private Mono<ServerResponse> addServer(ServerRequest request) {
		return request.bodyToMono(ServerBody.class)
			.flatMap(body -> settings.update(current -> current.withServer(body.server(null))))
			.flatMap(changed -> created(view(changed)));
	}

	private Mono<ServerResponse> changeServer(ServerRequest request) {
		String id = request.pathVariable("id");
		return request.bodyToMono(ServerBody.class).flatMap(body -> {
			ServersProperties.Server before = settings.current().server(id)
				.orElseThrow(() -> new SettingsNotFoundException("client.noServer", "id", id));
			if (!id.equals(body.id()) && connections.holds(id)) {
				return Mono.error(new SettingsConflictException("client.connectedRename", "id", id));
			}
			return settings.update(current -> current.withServer(id, body.server(before)));
		}).flatMap(changed -> ok(view(changed)));
	}

	private Mono<ServerResponse> removeServer(ServerRequest request) {
		String id = request.pathVariable("id");
		if (connections.holds(id)) {
			return Mono.error(new SettingsConflictException("client.connectedFirst", "id", id));
		}
		return settings.update(current -> current.withoutServer(id)).flatMap(changed -> ok(view(changed)));
	}

	private Mono<ServerResponse> connect(ServerRequest request) {
		String id = request.pathVariable("id");
		return idle().then(Mono.fromRunnable(() -> connections.connect(id))).then(ServerResponse.accepted().build());
	}

	/** Asks the server for a new token, approved in the browser, and saves it without connecting (F25). */
	private Mono<ServerResponse> signIn(ServerRequest request) {
		String id = request.pathVariable("id");
		return Mono.fromRunnable(() -> connections.signIn(id)).then(ServerResponse.accepted().build());
	}

	/** Asks the server for a new token, approved in the browser, and connects with it (F05). */
	private Mono<ServerResponse> authorize(ServerRequest request) {
		String id = request.pathVariable("id");
		return idle().then(Mono.fromRunnable(() -> connections.authorize(id))).then(ServerResponse.accepted().build());
	}

	private Mono<ServerResponse> disconnect(ServerRequest request) {
		return request.bodyToMono(DisconnectBody.class)
			.defaultIfEmpty(new DisconnectBody("now"))
			.doOnNext(body -> connections.disconnect("after-games".equals(body.when())))
			.then(ServerResponse.accepted().build());
	}

	/** The owner ends a seat held by an admin's pause (F24): its engine quits; the game continues later. */
	private Mono<ServerResponse> release(ServerRequest request) {
		UUID gameId;
		Color color;
		try {
			gameId = UUID.fromString(request.pathVariable("gameId"));
			color = Color.valueOf(request.pathVariable("color").toUpperCase(Locale.ROOT));
		}
		catch (IllegalArgumentException ex) {
			return UiGuard.problem(HttpStatus.NOT_FOUND, Text.of("client.noSeat"), request);
		}
		return games.release(gameId, color, "released by the client's owner") ? ServerResponse.accepted().build()
				: UiGuard.problem(HttpStatus.NOT_FOUND, Text.of("client.notHeld"), request);
	}

	private Mono<ServerResponse> files(ServerRequest request) {
		Path folder = request.queryParam("path").filter(path -> !path.isBlank()).map(UiApi::path).orElse(machine.home());
		boolean executables = request.queryParam("executables").map(Boolean::parseBoolean).orElse(false);
		Path absolute = folder.toAbsolutePath().normalize();
		return machine.list(absolute).map(entries -> new FilesView(absolute.toString(),
				Optional.ofNullable(absolute.getParent()).map(Path::toString).orElse(null),
				executables ? entries.stream().filter(entry -> entry.directory() || entry.executable()).toList() : entries))
			.flatMap(UiApi::ok);
	}

	private Flux<ServerSentEvent<Object>> events() {
		Flux<ServerSentEvent<Object>> current = Flux.just(event("log", log.lines()));
		Flux<ServerSentEvent<Object>> changes = Flux.merge(
				Flux.merge(settings.changes(), measurements.changes().map(tick -> settings.current()),
						connections.states().map(state -> settings.current()))
					.map(changed -> event("settings", view(changed))),
				connections.states().map(state -> event("connection", state)),
				connections.games().map(playing -> event("games", playing)),
				connections.notices().map(notice -> event("maintenance", notice)),
				Flux.interval(Duration.ZERO, LOAD_INTERVAL).map(tick -> games.load()).distinctUntilChanged()
					.map(load -> event("load", load)),
				log.added().map(line -> event("logline", line)),
				updates.changes().sample(CATALOGUE_INTERVAL).map(update -> event("update", update)),
				installs.changes()
					.sample(CATALOGUE_INTERVAL)
					.concatMap(tick -> installs.view())
					.map(catalogue -> event("catalogue", catalogue)),
				Flux.interval(HEARTBEAT).map(tick -> ServerSentEvent.<Object>builder().comment("heartbeat").build()));
		return current.concatWith(changes);
	}

	private static ServerSentEvent<Object> event(String name, Object data) {
		return ServerSentEvent.<Object>builder(data).event(name).build();
	}

	private EngineProperties.Engine engine(String name) {
		return settings.current().engine(name).orElseThrow(() -> new SettingsNotFoundException("client.noEngine", "name", name));
	}

	private SettingsView view(ClientSettings current) {
		Map<String, ShownNames.Shown> shown = ShownNames.of(current.engines(), games::idName);
		List<EngineView> engines = current.engines().stream().map(engine -> {
			Optional<EngineInfo> info = options.known(engine.name());
			ShownNames.Shown name = shown.get(engine.name());
			return new EngineView(engine.name(), engine.displayName(), name.name(), name.collidesWith(),
					games.idName(engine.name()).orElse(null), engine.enabled(), engine.command(), engine.arguments(),
					engine.workingDirectory() == null ? null : engine.workingDirectory().toString(), engine.options(),
					info.map(EngineInfo::author).orElse(null),
					info.map(UiApi::capabilities).orElse(List.of()), games.games(engine.name()),
					info.map(known -> spinDefault(known, "Threads")).orElse(null),
					info.map(known -> spinDefault(known, "Hash")).orElse(null),
					engine.autoJoin() == null ? AutoJoinProperties.off() : engine.autoJoin(), measurements.view(engine),
					engine.catalogue());
		}).toList();
		List<ServerView> servers = current.servers().stream()
			.map(server -> new ServerView(server.id(), server.url().toString(), server.name(), server.token() != null,
					format(server.connectTimeout())))
			.toList();
		Hardware hardware = settings.hardware();
		Processor processor = settings.processor();
		Limits limits = current.limits().limits(hardware.cores(), hardware.memoryMb());
		var machineView = new MachineView(hardware.physicalCores(), hardware.logicalCpus(), hardware.memoryMb(),
				limits.threads(), limits.memoryMb(), limits.autoJoinPercent(), limits.pickOrDefault().value(),
				limits.autoJoined().threads(), limits.autoJoined().memoryMb(), processor.name(), processor.os().label(),
				processor.arch().label(), List.copyOf(processor.features()), settings.container());
		return new SettingsView(settings.file().toString(), engines, current.limits(), servers,
				new UiView(properties.port(), properties.address().getHostAddress(), properties.loopback()),
				machineView, measurements.progress(), locked(), current.tray(), current.connectAtStart(),
				current.language(), link.limitsChangeable(), settings.inForce().map(Settings.InForce::current).orElse(null),
				settings.inForce().filter(live -> live.lowering() != null).map(this::loweringView).orElse(null));
	}

	private LoweringView loweringView(Settings.InForce live) {
		Lowering lowering = live.lowering();
		return new LoweringView(lowering.limits(),
				lowering.when() == Lowering.When.AFTER_GAMES ? "after-games" : "after-tournaments",
				lowering.tournaments() == null ? List.of()
						: lowering.tournaments().stream().map(Lowering.Tournament::name).toList(),
				loweringFrom(live));
	}

	/** What a tournament may ask of an engine: MultiPV up to its maximum, Ponder and Chess960 (F14). */
	private static List<String> capabilities(EngineInfo info) {
		List<String> capabilities = new ArrayList<>();
		info.option("MultiPV")
			.filter(UciOption.Spin.class::isInstance)
			.map(UciOption.Spin.class::cast)
			.ifPresent(spin -> capabilities.add("MultiPV " + spin.max()));
		info.option("Ponder").filter(UciOption.Check.class::isInstance).ifPresent(option -> capabilities.add("Ponder"));
		info.option("UCI_Chess960")
			.filter(UciOption.Check.class::isInstance)
			.ifPresent(option -> capabilities.add("Chess960"));
		return List.copyOf(capabilities);
	}

	private static OptionsView optionsView(EngineProperties.Engine engine, EngineInfo info) {
		List<String> unknown = new ArrayList<>();
		engine.options().keySet().forEach(name -> {
			if (info.option(name).isEmpty()) {
				unknown.add(name);
			}
		});
		return new OptionsView(info.name(), info.author(), info.options().stream().map(EngineOptions::view).toList(),
				engine.options(), unknown);
	}

	private static Mono<ServerResponse> ok(Object body) {
		return ServerResponse.ok().contentType(MediaType.APPLICATION_JSON).bodyValue(body);
	}

	private static Mono<ServerResponse> created(Object body) {
		return ServerResponse.status(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON).bodyValue(body);
	}

	private static Mono<ServerResponse> failure(Throwable error, ServerRequest request) {
		return switch (error) {
			case SettingsNotFoundException ex -> UiGuard.problem(HttpStatus.NOT_FOUND, said(ex), request);
			case SettingsConflictException ex -> UiGuard.problem(HttpStatus.CONFLICT, said(ex), request);
			case LimitsUnavailableException ex -> UiGuard.problem(HttpStatus.SERVICE_UNAVAILABLE, said(ex), request);
			case LocalMachine.LoginItemRefusedException ex -> UiGuard.problem(HttpStatus.CONFLICT, said(ex), request);
			case EngineException ex -> UiGuard.problem(HttpStatus.UNPROCESSABLE_CONTENT, said(ex), request);
			case IllegalArgumentException ex -> UiGuard.problem(HttpStatus.BAD_REQUEST, said(ex), request);
			case ServerWebInputException ex -> UiGuard.problem(HttpStatus.BAD_REQUEST, Text.of("client.unreadable"), request);
			case CodecException ex -> UiGuard.problem(HttpStatus.BAD_REQUEST, Text.of("client.unreadable"), request);
			default -> {
				LOG.error("The UI's request failed: {}", error.getMessage(), error);
				yield UiGuard.problem(HttpStatus.INTERNAL_SERVER_ERROR,
						Text.of("client.failed", "problem", String.valueOf(error.getMessage())), request);
			}
		};
	}

	/**
	 * What an error says: its text by key where it has one, else its message as it is, which stays English (deep
	 * errors such as an engine's own output, F48).
	 */
	private static Text said(Throwable error) {
		return error instanceof Translatable translatable ? translatable.text()
				: Text.of("client.problem", "problem", String.valueOf(error.getMessage()));
	}

	private static Path path(String text) {
		try {
			return Path.of(text);
		}
		catch (InvalidPathException ex) {
			throw new InvalidInputException("client.notPath", "path", text);
		}
	}

	private static String format(Duration duration) {
		return duration.toMillis() % 1000 == 0 ? duration.toSeconds() + "s" : duration.toMillis() + "ms";
	}

	/** An engine as the form sends it; an empty display name shows it under its UCI name (F23). */
	record EngineBody(String displayName, String command, List<String> arguments, String workingDirectory,
			Boolean enabled) {

		EngineProperties.Engine engine(String key, boolean enabledByDefault, Map<String, String> options) {
			return engine(key, enabledByDefault, options, null);
		}

		/** With the catalogue entry of the engine it changes, kept only while the command stays the same (F25). */
		EngineProperties.Engine engine(String key, boolean enabledByDefault, Map<String, String> options,
				EngineProperties.Engine was) {
			String shown = displayName == null || displayName.isBlank() ? null : displayName.strip();
			String problem = shown == null ? null : EngineProperties.displayNameProblem(shown);
			if (problem != null) {
				throw new InvalidInputException("client.nameProblem", "problem", problem);
			}
			List<String> cleanArguments = arguments == null ? List.of()
					: arguments.stream().filter(argument -> !argument.isBlank()).toList();
			Path directory = workingDirectory == null || workingDirectory.isBlank() ? null : path(workingDirectory.strip());
			return new EngineProperties.Engine(key, command == null ? null : command.strip(), cleanArguments, directory,
					options, enabled == null ? enabledByDefault : enabled, null, shown, null,
					was != null && command != null && command.strip().equals(was.command()) ? was.catalogue() : null);
		}
	}

	/**
	 * Whether the client starts at login (F25), its reason in the language of the request (F48).
	 *
	 * @param available whether it can be set here
	 * @param enabled whether the entry exists
	 * @param reason why it cannot be set, {@code null} when it can
	 * @param location the file or registry value of the entry
	 */
	record LoginItemView(boolean available, boolean enabled, String reason, String location) {

		static LoginItemView of(LocalMachine.LoginItem item, ServerRequest request) {
			return new LoginItemView(item.available(), item.enabled(), item.reason() == null ? null
					: item.reason().in(Messages.BUNDLED.of(request.headers().asHttpHeaders())), item.location());
		}
	}

	/** @param language a language with a file, {@code null} for Automatic (F48) */
	record LanguageBody(String language) {
	}

	record EnabledBody(boolean enabled) {
	}

	record OptionsBody(Map<String, String> options) {
	}

	/** A server as the form sends it; without a token the stored one is kept unless {@code clearToken}. */
	record ServerBody(String id, String url, String name, String token, Boolean clearToken, String connectTimeout) {

		ServersProperties.Server server(ServersProperties.Server before) {
			URI uri;
			try {
				uri = url == null || url.isBlank() ? null : new URI(url.strip());
			}
			catch (URISyntaxException ex) {
				throw new InvalidInputException("client.notUrl", "url", url);
			}
			Duration timeout;
			try {
				timeout = connectTimeout == null || connectTimeout.isBlank() ? Duration.ofSeconds(10)
						: DurationStyle.detectAndParse(connectTimeout.strip().toLowerCase(Locale.ROOT));
			}
			catch (IllegalArgumentException ex) {
				throw new InvalidInputException("client.notDuration", "value", connectTimeout);
			}
			String keptToken = token != null && !token.isBlank() ? token.strip()
					: Boolean.TRUE.equals(clearToken) || before == null ? null : before.token();
			return new ServersProperties.Server(id, uri, name, keptToken, timeout);
		}
	}

	/** The limits as the Play tab sends them; empty means automatic (F22). */
	record LimitsBody(Integer threads, Double memoryGb, Integer autoJoinPercent) {
	}

	/**
	 * The Play tab as it is saved (F22).
	 *
	 * @param limits the hard limits
	 * @param autoJoinPick {@code first}, {@code round-robin} or {@code random}; empty for {@code first}
	 * @param order every engine once, in the order they are listed and announced
	 * @param autoJoin the auto-join criteria by engine; an engine left out keeps its criteria
	 */
	record PlayBody(LimitsBody limits, String autoJoinPick, List<String> order,
			Map<String, AutoJoinProperties> autoJoin, String when, List<UUID> endGames, UUID impact) {

		PlayBody(LimitsBody limits, String autoJoinPick, List<String> order, Map<String, AutoJoinProperties> autoJoin) {
			this(limits, autoJoinPick, order, autoJoin, null, null, null);
		}
	}

	/**
	 * What lowering the limits costs (F44).
	 *
	 * @param lowering whether the lowering needs a choice: what is committed does not fit it
	 * @param impact the server's answer, {@code null} offline
	 */
	record CheckView(boolean lowering, LimitsImpact impact) {
	}

	/**
	 * A change of the limits the server did not take (F44).
	 *
	 * @param message why
	 * @param lowering whether the impact holds the choices of a lowering
	 * @param impact the fresh impact
	 */
	record RefusedView(String message, boolean lowering, LimitsImpact impact) {
	}

	/**
	 * A pending lowering (F44).
	 *
	 * @param limits the limits it lowers to
	 * @param when {@code after-games} or {@code after-tournaments}
	 * @param tournaments the tournaments it waits for
	 * @param from the limits before it
	 */
	record LoweringView(Limits limits, String when, List<String> tournaments, Limits from) {
	}

	record DisconnectBody(String when) {
	}

	/**
	 * @param limits the limits as set, empty where automatic
	 * @param measuring the measurement that runs, {@code null} while none does (F22)
	 * @param locked whether the configuration is locked because the client is connected (F22)
	 * @param tray whether the client shows its icon in the tray or menu bar (F29)
	 * @param connectAtStart the id of the server the client connects to after start, {@code null} for none (F25)
	 * @param language the language chosen for the web UI and the tray, {@code null} for Automatic (F48)
	 * @param limitsChangeable whether the limits may be changed while connected (F44)
	 * @param inForce the limits in force on the server while connected, {@code null} offline (F44)
	 * @param lowering the lowering pending there, {@code null} for none (F44)
	 */
	record SettingsView(String file, List<EngineView> engines, LimitsProperties limits, List<ServerView> servers,
			UiView ui, MachineView machine, Measurements.Progress measuring, boolean locked, boolean tray,
			String connectAtStart, String language, boolean limitsChangeable, Limits inForce, LoweringView lowering) {
	}

	/**
	 * The machine (F20) and the hard limits that apply on it, automatic values resolved (F22).
	 *
	 * @param physicalCores the physical cores, {@code null} when not known
	 * @param logicalCpus all hardware threads
	 * @param memoryMb the memory in MB, 0 when not known
	 * @param threads the threads limit that applies
	 * @param limitMemoryMb the memory limit that applies, in MB
	 * @param autoJoinPercent the auto-join share that applies
	 * @param autoJoinPick the pick that applies
	 * @param shareThreads the auto-join share of the threads
	 * @param shareMemoryMb the auto-join share of the memory, in MB
	 * @param processor the processor's name, {@code null} where the system does not tell it (F25)
	 * @param os the operating system, {@code linux}, {@code windows}, {@code macos} or {@code other}
	 * @param arch the architecture, {@code x86-64}, {@code arm64} or {@code other}
	 * @param features the instruction set levels and features (F25)
	 * @param container whether this machine is a container: its CPUs and memory are what the container may use (F31)
	 */
	record MachineView(Integer physicalCores, int logicalCpus, long memoryMb, int threads, long limitMemoryMb,
			int autoJoinPercent, String autoJoinPick, int shareThreads, long shareMemoryMb, String processor, String os,
			String arch, List<String> features, boolean container) {
	}

	/**
	 * A configured engine; {@code capabilities} are what a tournament may ask of it, such as {@code MultiPV 500},
	 * {@code Ponder} and {@code Chess960}, empty until the engine has been read; {@code autoJoin} its criteria, off
	 * when it has none (F21); {@code footprint} where its measurement stands (F22).
	 *
	 * @param key its key, never shown (F23)
	 * @param displayName the name its owner gave it, {@code null} to follow the UCI name
	 * @param shownName the name it is shown and announced under
	 * @param collidesWith the default name it shares with another engine of this client, {@code null} if none
	 * @param idName its UCI {@code id name} when it was read last, {@code null} before
	 * @param catalogue the catalogue entry it was installed from, {@code null} for an engine added by hand (F25)
	 */
	record EngineView(String key, String displayName, String shownName, String collidesWith, String idName,
			boolean enabled, String command, List<String> arguments, String workingDirectory,
			Map<String, String> options, String idAuthor, List<String> capabilities, int games,
			Long defaultThreads, Long defaultHashMb, AutoJoinProperties autoJoin,
			Measurements.FootprintView footprint, CatalogueEntry catalogue) {
	}

	/**
	 * What the setup wizard starts from (F25).
	 *
	 * @param hostName this computer's name, proposed as the client's name on the server
	 * @param defaultServer the server's site proposed when the link names none, {@code null} for none
	 * @param firstRun whether the settings have no engine and no server, so that the wizard opens by itself
	 * @param connectAtStart the server connected to after start, {@code null} for none
	 * @param share the choice the saved limits are, {@code null} when they are none
	 * @param shares each choice's limits on this machine
	 * @param loginItem whether the client starts at login, and whether that can be set
	 */
	record SetupView(String hostName, String defaultServer, boolean firstRun, String connectAtStart, Share share,
			Map<String, LimitsProperties> shares, LoginItemView loginItem) {
	}

	record ShareBody(Share share) {
	}

	/**
	 * @param autoJoin the keys of the engines that join tournaments by themselves with the broadest criteria
	 * @param connectAtStart the server to connect to after start, {@code null} for none
	 * @param startAtLogin whether the client starts at login, {@code null} to leave it
	 */
	record PlaySetupBody(List<String> autoJoin, String connectAtStart, Boolean startAtLogin) {
	}

	/** Which catalogue engines to install (F25). */
	record InstallBody(List<String> ids) {
	}

	/** The bytes of files. */
	record SizeView(long bytes) {
	}

	/** The engine's default of a spin option such as {@code Threads}, {@code null} when it has none (F20). */
	private static Long spinDefault(EngineInfo info, String optionName) {
		return info.options()
			.stream()
			.filter(option -> option.name().equalsIgnoreCase(optionName))
			.findFirst()
			.map(option -> option instanceof UciOption.Spin spin ? spin.defaultValue() : null)
			.orElse(null);
	}

	/** The settings after an engine was added, and the key it was given (F23). */
	record AddedView(String key, SettingsView settings) {
	}

	record ServerView(String id, String url, String name, boolean tokenSet, String connectTimeout) {
	}

	record UiView(int port, String address, boolean loopback) {
	}

	record OptionsView(String idName, String idAuthor, List<EngineOptions.OptionView> options,
			Map<String, String> configured, List<String> unknown) {
	}

	record FilesView(String path, String parent, List<LocalMachine.Entry> entries) {
	}
}
