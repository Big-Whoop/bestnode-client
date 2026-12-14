package ch.fahsel.bestnode.client.ui;

import ch.fahsel.bestnode.client.engine.AutoJoinProperties;
import ch.fahsel.bestnode.client.engine.EngineException;
import ch.fahsel.bestnode.client.engine.EngineInfo;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.ShownNames;
import ch.fahsel.bestnode.client.engine.UciOption;
import ch.fahsel.bestnode.client.link.Connections;
import ch.fahsel.bestnode.client.play.Games;
import ch.fahsel.bestnode.client.reactive.LocalMachine;
import ch.fahsel.bestnode.client.settings.ClientSettings;
import ch.fahsel.bestnode.client.settings.Hardware;
import ch.fahsel.bestnode.client.play.LimitsProperties;
import ch.fahsel.bestnode.client.settings.ServersProperties;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.client.settings.SettingsConflictException;
import ch.fahsel.bestnode.client.settings.SettingsNotFoundException;
import ch.fahsel.bestnode.protocol.Color;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.SecureRandom;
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

	private static final Logger LOG = LoggerFactory.getLogger(UiApi.class);

	private static final RequestPredicate READ = RequestPredicates.method(HttpMethod.GET)
		.or(RequestPredicates.method(HttpMethod.HEAD));

	private static final Duration HEARTBEAT = Duration.ofSeconds(15);

	private static final Duration LOAD_INTERVAL = Duration.ofMillis(500);

	/** The length of a new engine's key (F23). */
	static final int KEY_LENGTH = 8;

	private static final String KEY_CHARACTERS = "abcdefghijklmnopqrstuvwxyz0123456789";

	private static final SecureRandom RANDOM = new SecureRandom();

	private final Settings settings;

	private final EngineOptions options;

	private final LocalMachine machine;

	private final LogTail log;

	private final UiProperties properties;

	private final Connections connections;

	private final Games games;

	UiApi(Settings settings, EngineOptions options, LocalMachine machine, LogTail log, UiProperties properties,
			Connections connections, Games games) {
		this.games = games;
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
			.GET("/api/engines/{name}/options", this::knownOptions)
			.POST("/api/engines/{name}/options/read", this::readOptions)
			.PUT("/api/engines/{name}/options", this::saveOptions)
			.PUT("/api/engines/{name}/auto-join", this::saveAutoJoin)
			.POST("/api/servers", this::addServer)
			.PUT("/api/servers/{id}", this::changeServer)
			.DELETE("/api/servers/{id}", this::removeServer)
			.POST("/api/servers/{id}/connect", this::connect)
			.POST("/api/servers/{id}/authorize", this::authorize)
			.POST("/api/disconnect", this::disconnect)
			.POST("/api/games/{gameId}/{color}/release", this::release)
			.PUT("/api/limits", this::changeLimits)
			.GET("/api/files", this::files)
			.GET("/api/events", request -> ServerResponse.ok()
				.contentType(MediaType.TEXT_EVENT_STREAM)
				.body(BodyInserters.fromServerSentEvents(events())))
			.route(RequestPredicates.path("/").and(READ), request -> file(files, "index.html"))
			.route(RequestPredicates.path("/**").and(READ), request -> file(files, request.path().substring(1)))
			.build()
			.filter((request, next) -> next.handle(request).onErrorResume(UiApi::failure));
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

	/** Adds an engine under a new key of {@value #KEY_LENGTH} random characters (F23), and answers with the key. */
	private Mono<ServerResponse> addEngine(ServerRequest request) {
		var key = new AtomicReference<String>();
		return request.bodyToMono(EngineBody.class).flatMap(body -> settings.update(current -> {
			key.set(newKey(current));
			EngineProperties.Engine engine = body.engine(key.get(), true, Map.of());
			checkDisplayName(current, engine);
			return current.withEngine(engine);
		})).flatMap(changed -> created(new AddedView(key.get(), view(changed))));
	}

	/** A key no engine of this client has: {@value #KEY_LENGTH} characters {@code [a-z0-9]} (F23). */
	private static String newKey(ClientSettings current) {
		String key;
		do {
			key = RANDOM.ints(KEY_LENGTH, 0, KEY_CHARACTERS.length())
				.mapToObj(index -> String.valueOf(KEY_CHARACTERS.charAt(index)))
				.collect(Collectors.joining());
		}
		while (current.engine(key).isPresent());
		return key;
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
				throw new IllegalArgumentException("another engine of this client is called " + shown);
			});
	}

	private Mono<ServerResponse> changeEngine(ServerRequest request) {
		String name = request.pathVariable("name");
		return request.bodyToMono(EngineBody.class).flatMap(body -> {
			// read and changed in one step, so that options saved in between are kept
			var seen = new AtomicReference<EngineProperties.Engine>();
			var made = new AtomicReference<EngineProperties.Engine>();
			return settings.update(current -> {
				EngineProperties.Engine was = current.engine(name)
					.orElseThrow(() -> new SettingsNotFoundException("no engine named " + name));
				EngineProperties.Engine changed = body
					.engine(name, body.enabled() == null ? was.enabled() : body.enabled(), was.options())
					.withAutoJoin(was.autoJoin());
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
			});
		}).flatMap(changed -> ok(view(changed)));
	}

	private Mono<ServerResponse> removeEngine(ServerRequest request) {
		String name = request.pathVariable("name");
		return settings.update(current -> current.withoutEngine(name))
			.doOnNext(changed -> {
				options.forget(name);
				games.forget(name);
			})
			.flatMap(changed -> ok(view(changed)));
	}

	private Mono<ServerResponse> enableEngine(ServerRequest request) {
		String name = request.pathVariable("name");
		return request.bodyToMono(EnabledBody.class)
			.flatMap(body -> settings.update(current -> current.withEngine(name, engine -> engine.withEnabled(body.enabled()))))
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
		return request.bodyToMono(OptionsBody.class).flatMap(body -> {
			EngineInfo info = options.known(name)
				.orElseThrow(() -> new SettingsConflictException("read the engine's options first"));
			Map<String, String> keep = EngineOptions.toKeep(info, body.options() == null ? Map.of() : body.options());
			return settings.update(current -> current.withEngine(name, engine -> engine.withOptions(keep)))
				.map(changed -> optionsView(changed.engine(name).orElseThrow(), info));
		}).flatMap(UiApi::ok);
	}

	/**
	 * Saves an engine's auto-join criteria (F21); they reach the connected servers at once. Chess960 is refused for an
	 * engine whose options were read and lack {@code UCI_Chess960}.
	 */
	private Mono<ServerResponse> saveAutoJoin(ServerRequest request) {
		String name = request.pathVariable("name");
		return request.bodyToMono(AutoJoinProperties.class).flatMap(body -> {
			body.problem().ifPresent(problem -> {
				throw new IllegalArgumentException("auto-join." + problem);
			});
			boolean chess960 = options.known(name).map(info -> capabilities(info).contains("Chess960")).orElse(true);
			if (body.wantsChess960() && !chess960) {
				throw new IllegalArgumentException("auto-join.variants: " + name
						+ " has no option UCI_Chess960, so it cannot play Chess960");
			}
			return settings.update(current -> current.withEngine(name, engine -> engine.withAutoJoin(body)));
		}).flatMap(changed -> ok(view(changed)));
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
				.orElseThrow(() -> new SettingsNotFoundException("no server with the id " + id));
			if (!id.equals(body.id()) && connections.holds(id)) {
				return Mono.error(new SettingsConflictException("the server " + id + " is connected; disconnect to rename it"));
			}
			return settings.update(current -> current.withServer(id, body.server(before)));
		}).flatMap(changed -> ok(view(changed)));
	}

	private Mono<ServerResponse> removeServer(ServerRequest request) {
		String id = request.pathVariable("id");
		if (connections.holds(id)) {
			return Mono.error(new SettingsConflictException("the server " + id + " is connected; disconnect first"));
		}
		return settings.update(current -> current.withoutServer(id)).flatMap(changed -> ok(view(changed)));
	}

	private Mono<ServerResponse> connect(ServerRequest request) {
		String id = request.pathVariable("id");
		return Mono.fromRunnable(() -> connections.connect(id)).then(ServerResponse.accepted().build());
	}

	/** Asks the server for a new token, approved in the browser, and connects with it (F05). */
	private Mono<ServerResponse> authorize(ServerRequest request) {
		String id = request.pathVariable("id");
		return Mono.fromRunnable(() -> connections.authorize(id)).then(ServerResponse.accepted().build());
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
			return UiGuard.problem(HttpStatus.NOT_FOUND, "no such seat");
		}
		return games.release(gameId, color, "released by the client's owner") ? ServerResponse.accepted().build()
				: UiGuard.problem(HttpStatus.NOT_FOUND, "the seat is not held");
	}

	private Mono<ServerResponse> changeLimits(ServerRequest request) {
		return request.bodyToMono(LimitsBody.class)
			.flatMap(body -> settings.update(current -> current
				.withLimits(new LimitsProperties(current.limits().announced(), body.loaded(), body.busy()))))
			.flatMap(changed -> ok(view(changed)));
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
				settings.changes().map(changed -> event("settings", view(changed))),
				connections.states().map(state -> event("connection", state)),
				connections.games().map(playing -> event("games", playing)),
				Flux.interval(Duration.ZERO, LOAD_INTERVAL).map(tick -> games.load()).distinctUntilChanged()
					.map(load -> event("load", load)),
				log.added().map(line -> event("logline", line)),
				Flux.interval(HEARTBEAT).map(tick -> ServerSentEvent.<Object>builder().comment("heartbeat").build()));
		return current.concatWith(changes);
	}

	private static ServerSentEvent<Object> event(String name, Object data) {
		return ServerSentEvent.<Object>builder(data).event(name).build();
	}

	private EngineProperties.Engine engine(String name) {
		return settings.current().engine(name).orElseThrow(() -> new SettingsNotFoundException("no engine named " + name));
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
					info.map(UiApi::capabilities).orElse(List.of()), engine.parallel(), games.games(engine.name()),
					info.map(known -> spinDefault(known, "Threads")).orElse(null),
					info.map(known -> spinDefault(known, "Hash")).orElse(null),
					engine.autoJoin() == null ? AutoJoinProperties.off() : engine.autoJoin());
		}).toList();
		List<ServerView> servers = current.servers().stream()
			.map(server -> new ServerView(server.id(), server.url().toString(), server.name(), server.token() != null,
					format(server.connectTimeout())))
			.toList();
		Hardware hardware = settings.hardware();
		var machineView = new MachineView(hardware.physicalCores(), hardware.logicalCpus(), hardware.memoryMb(),
				current.limits().loaded(hardware.cores()), current.limits().busy(hardware.cores()));
		return new SettingsView(settings.file().toString(), engines, current.limits(), servers,
				new UiView(properties.port(), properties.address().getHostAddress(), properties.loopback()),
				machineView);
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

	private static Mono<ServerResponse> failure(Throwable error) {
		return switch (error) {
			case SettingsNotFoundException ex -> UiGuard.problem(HttpStatus.NOT_FOUND, ex.getMessage());
			case SettingsConflictException ex -> UiGuard.problem(HttpStatus.CONFLICT, ex.getMessage());
			case EngineException ex -> UiGuard.problem(HttpStatus.UNPROCESSABLE_CONTENT, ex.getMessage());
			case IllegalArgumentException ex -> UiGuard.problem(HttpStatus.BAD_REQUEST, ex.getMessage());
			case ServerWebInputException ex -> UiGuard.problem(HttpStatus.BAD_REQUEST, "the request cannot be read");
			case CodecException ex -> UiGuard.problem(HttpStatus.BAD_REQUEST, "the request cannot be read");
			default -> {
				LOG.error("The UI's request failed: {}", error.getMessage(), error);
				yield UiGuard.problem(HttpStatus.INTERNAL_SERVER_ERROR, "the client failed: " + error.getMessage());
			}
		};
	}

	private static Path path(String text) {
		try {
			return Path.of(text);
		}
		catch (InvalidPathException ex) {
			throw new IllegalArgumentException("not a path: " + text, ex);
		}
	}

	private static String format(Duration duration) {
		return duration.toMillis() % 1000 == 0 ? duration.toSeconds() + "s" : duration.toMillis() + "ms";
	}

	/** An engine as the form sends it; an empty display name shows it under its UCI name (F23). */
	record EngineBody(String displayName, String command, List<String> arguments, String workingDirectory,
			Boolean enabled, Integer parallel) {

		EngineProperties.Engine engine(String key, boolean enabledByDefault, Map<String, String> options) {
			String shown = displayName == null || displayName.isBlank() ? null : displayName.strip();
			String problem = shown == null ? null : EngineProperties.displayNameProblem(shown);
			if (problem != null) {
				throw new IllegalArgumentException("the name " + problem);
			}
			List<String> cleanArguments = arguments == null ? List.of()
					: arguments.stream().filter(argument -> !argument.isBlank()).toList();
			Path directory = workingDirectory == null || workingDirectory.isBlank() ? null : path(workingDirectory.strip());
			return new EngineProperties.Engine(key, command == null ? null : command.strip(), cleanArguments, directory,
					options, enabled == null ? enabledByDefault : enabled, parallel, null, shown);
		}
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
				throw new IllegalArgumentException("url is not a URL: " + url, ex);
			}
			Duration timeout;
			try {
				timeout = connectTimeout == null || connectTimeout.isBlank() ? Duration.ofSeconds(10)
						: DurationStyle.detectAndParse(connectTimeout.strip().toLowerCase(Locale.ROOT));
			}
			catch (IllegalArgumentException ex) {
				throw new IllegalArgumentException("connect-timeout is not a duration such as 10s: " + connectTimeout, ex);
			}
			String keptToken = token != null && !token.isBlank() ? token.strip()
					: Boolean.TRUE.equals(clearToken) || before == null ? null : before.token();
			return new ServersProperties.Server(id, uri, name, keptToken, timeout);
		}
	}

	/** The limits as the form sends them; empty means automatic (F20). */
	record LimitsBody(Integer loaded, Integer busy) {
	}

	record DisconnectBody(String when) {
	}

	record SettingsView(String file, List<EngineView> engines, LimitsProperties limits, List<ServerView> servers,
			UiView ui, MachineView machine) {
	}

	/**
	 * The machine (F20) and the limits that apply on it, automatic values resolved.
	 *
	 * @param physicalCores the physical cores, {@code null} when not known
	 * @param logicalCpus all hardware threads
	 * @param memoryMb the memory in MB, 0 when not known
	 * @param loaded the {@code loaded} limit that applies
	 * @param busy the {@code busy} limit that applies
	 */
	record MachineView(Integer physicalCores, int logicalCpus, long memoryMb, int loaded, int busy) {
	}

	/**
	 * A configured engine; {@code capabilities} are what a tournament may ask of it, such as {@code MultiPV 500},
	 * {@code Ponder} and {@code Chess960}, empty until the engine has been read; {@code autoJoin} its criteria, off
	 * when it has none (F21).
	 *
	 * @param key its key, never shown (F23)
	 * @param displayName the name its owner gave it, {@code null} to follow the UCI name
	 * @param shownName the name it is shown and announced under
	 * @param collidesWith the default name it shares with another engine of this client, {@code null} if none
	 * @param idName its UCI {@code id name} when it was read last, {@code null} before
	 */
	record EngineView(String key, String displayName, String shownName, String collidesWith, String idName,
			boolean enabled, String command, List<String> arguments, String workingDirectory,
			Map<String, String> options, String idAuthor, List<String> capabilities, Integer parallel,
			int games, Long defaultThreads, Long defaultHashMb, AutoJoinProperties autoJoin) {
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
