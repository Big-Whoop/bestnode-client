package ch.fahsel.bestnode.client.ui;

import ch.fahsel.bestnode.client.ApplicationExit;
import ch.fahsel.bestnode.client.i18n.Text;
import ch.fahsel.bestnode.client.reactive.LocalMachine;
import ch.fahsel.bestnode.client.selfplay.SelfPlayProperties;
import ch.fahsel.bestnode.client.settings.Settings;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.json.JacksonJsonDecoder;
import org.springframework.http.codec.json.JacksonJsonEncoder;
import org.springframework.http.server.reactive.HttpHandler;
import org.springframework.http.server.reactive.ReactorHttpHandlerAdapter;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.server.HandlerStrategies;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Starts the web UI (F10, ADR 1003) when the client starts, unless it plays self-play: it takes the lock next to
 * the settings file, listens on {@code bestnode.ui.address} and {@code bestnode.ui.port}, writes the address (beyond
 * loopback with this start's key) to {@code ui-key} next to the settings file, logs it and opens the default browser on it.
 * Beyond loopback the browsers it let in are remembered across starts through {@code ui-session} next to it. When
 * another client already holds the lock, it opens the browser on that client's UI instead and exits with 0.
 */
@Component
public class UiServer implements SmartLifecycle {

	private static final Logger LOG = LoggerFactory.getLogger(UiServer.class);

	private final UiProperties properties;

	private final SelfPlayProperties selfPlay;

	private final Settings settings;

	private final LocalMachine machine;

	private final ApplicationExit exit;

	private final UiAccess access;

	private final UiApi api;

	private final HandlerStrategies strategies;

	private volatile Disposable running;

	private volatile boolean started;

	private volatile int port = -1;

	/** Where the web UI listens, once it does. */
	private final Sinks.One<URI> address = Sinks.one();

	public UiServer(UiProperties properties, SelfPlayProperties selfPlay, Settings settings, LocalMachine machine,
			ApplicationExit exit, UiApi api, JsonMapper json) {
		this.properties = properties;
		this.selfPlay = selfPlay;
		this.settings = settings;
		this.machine = machine;
		this.exit = exit;
		this.access = new UiAccess(Clock.systemUTC(), !properties.loopback());
		this.api = api;
		this.strategies = HandlerStrategies.builder().codecs(codecs -> {
			codecs.defaultCodecs().jacksonJsonEncoder(new JacksonJsonEncoder(json));
			codecs.defaultCodecs().jacksonJsonDecoder(new JacksonJsonDecoder(json));
		}).build();
	}

	@Override
	public void start() {
		started = true;
		if (selfPlay.enabled()) {
			LOG.info("Self-play: the web UI is not started");
			return;
		}
		Path folder = settings.file().getParent();
		Path lock = folder.resolve("ui.lock");
		Path keyFile = folder.resolve("ui-key");
		Path sessionFile = folder.resolve("ui-session");
		running = machine.lock(lock)
			.flatMap(ours -> ours ? remembered(sessionFile).then(serve(keyFile, sessionFile)) : handOver(keyFile))
			.subscribe(ignored -> {
			}, error -> {
				if (portInUse(error)) {
					LOG.error("The web UI cannot listen on {}:{}, another program uses the port; set bestnode.ui.port",
							properties.address().getHostAddress(), properties.port());
				}
				else {
					LOG.error("The web UI failed: {}", error.getMessage(), error);
				}
				exit.exit(1);
			});
	}

	@Override
	public void stop() {
		started = false;
		Disposable subscription = running;
		if (subscription != null) {
			subscription.dispose();
		}
	}

	@Override
	public boolean isRunning() {
		return started;
	}

	/** The port the UI listens on, -1 before it does; for tests with port 0. */
	public int port() {
		return port;
	}

	/** This start's key; for tests. */
	String key() {
		return access.key();
	}

	/** Who is let in; for tests. */
	UiAccess access() {
		return access;
	}

	/**
	 * Takes the session of the browsers let in at earlier starts from {@code ui-session} next to the settings file, or
	 * makes and saves one; only beyond loopback, where browsers need one (Peter, 2026-12-16).
	 */
	private Mono<Void> remembered(Path sessionFile) {
		if (!access.keyNeeded()) {
			return Mono.empty();
		}
		return machine.read(sessionFile).flatMap(saved -> {
			Optional<String> session = saved.map(String::strip).filter(UiAccess::wellFormed);
			if (session.isPresent()) {
				return Mono.just(session.get());
			}
			if (saved.isPresent()) {
				LOG.warn("{} is not a session the client made; a new one forgets every browser let in before", sessionFile);
			}
			String made = UiAccess.newSession();
			return machine.replace(sessionFile, () -> made).thenReturn(made);
		}).doOnNext(access::remember).then();
	}

	/** {@code POST /api/browsers/forget} forgets every browser but the one that asks, which gets the new session. */
	private RouterFunction<ServerResponse> browsers(Path sessionFile) {
		return RouterFunctions.route()
			.POST("/api/browsers/forget", request -> {
				if (!access.keyNeeded()) {
					return UiGuard.problem(HttpStatus.CONFLICT, Text.of("client.loopback"), request);
				}
				String made = UiAccess.newSession();
				// taken while the file is written, under the machine's lock, so that two forgets at once leave the
				// session in memory and in the file the same
				return machine.replace(sessionFile, () -> {
					access.remember(made);
					return made;
				})
					.doOnSuccess(ignored -> LOG.info("The web UI forgot every browser but the one that asked"))
					.then(Mono.defer(() -> ServerResponse.noContent().cookie(access.sessionCookie(made)).build()))
					.onErrorResume(error -> {
						LOG.error("The web UI could not forget the browsers: {}", error.getMessage(), error);
						return UiGuard.problem(HttpStatus.INTERNAL_SERVER_ERROR,
								Text.of("client.sessionNotSaved", "problem", String.valueOf(error.getMessage())), request);
					});
			})
			.build();
	}

	private Mono<Void> serve(Path keyFile, Path sessionFile) {
		// The UI's files are read once, so a new build that replaces the jar of a running client leaves them served.
		return machine.classPathFiles("static").flatMap(files -> {
			if (!files.containsKey("index.html")) {
				LOG.warn("The web UI's files are missing from this build (static/index.html); only its API answers");
			}
			HttpHandler handler = RouterFunctions.toHttpHandler(
					browsers(sessionFile).and(api.routes(files)).filter(new UiGuard(access)), strategies);
			HttpServer server = HttpServer.create()
				.bindAddress(() -> new InetSocketAddress(properties.address(), properties.port()))
				.handle(new ReactorHttpHandlerAdapter(handler));
			return Mono.usingWhen(server.bind(), bound -> listening(bound, keyFile).then(Mono.never()),
					bound -> Mono.fromRunnable(bound::dispose));
		});
	}

	/** The web UI's address on this machine, with the start's key where it needs one, once it listens. */
	public Mono<URI> address() {
		return address.asMono();
	}

	/**
	 * Opens the web UI in the default browser, on the setup wizard while nothing is set up (F25), else on the page the
	 * fragment names (F29's tray icon); emits false when no browser can be opened.
	 *
	 * @param fragment {@code #/servers?ask=disconnect}, or empty for the start page
	 */
	public Mono<Boolean> open(String fragment) {
		return address().flatMap(local -> {
			URI page = URI.create(local + (firstRun() ? "#/setup" : fragment));
			return machine.browse(page).flatMap(opened -> opened ? Mono.just(true) : linkShown(page));
		});
	}

	/**
	 * Shows the address in a window when no browser could be opened (Peter, 2026-12-16; ADR 1010), and logs it where
	 * no window can be shown either. Emits false: the browser did not open.
	 */
	private Mono<Boolean> linkShown(URI page) {
		return machine.showLink(page).doOnNext(shown -> {
			if (shown) {
				LOG.info("No browser can be opened on this machine; a window shows the web UI's address {}", page);
			}
			else {
				LOG.info("No browser can be opened on this machine; the web UI is at {}", page);
			}
		}).thenReturn(false);
	}

	private Mono<Void> listening(DisposableServer bound, Path keyFile) {
		port = bound.port();
		// on loopback the UI needs no key (Peter, 2026-12-12); beyond it the browser comes in with this start's key
		URI local = URI.create("http://localhost:" + port + "/" + (access.keyNeeded() ? "?key=" + access.key() : ""));
		address.tryEmitValue(local);
		Mono<List<String>> names = properties.loopback() ? Mono.just(List.of())
				: Mono.zip(machine.hostName(), machine.addresses()).map(found -> {
					List<String> all = new ArrayList<>(found.getT2());
					all.add(found.getT1());
					all.addAll(properties.allowedHosts());
					return all;
				});
		return names.doOnNext(extra -> {
			access.bound(port, extra);
			LOG.info("The web UI is at {}", local);
			if (settings.container() && !properties.loopback()) {
				// F31: the container's own addresses are not where a browser reaches it; the published port is
				LOG.info("The web UI listens on {} inside the container; the address above is the published port's, "
						+ "with this start's key. Publish the port on 127.0.0.1 only unless the network is trusted.",
						properties.address().getHostAddress());
			}
			else if (!properties.loopback()) {
				LOG.warn("The web UI listens on {} and is reachable from the network over plain HTTP: whoever reads the "
						+ "traffic can take its key and make this client start programs. Use it only in a trusted network.",
						properties.address().getHostAddress());
				extra.stream().filter(name -> !name.equals("?")).distinct()
					.forEach(name -> LOG.info("The web UI is at http://{}:{}/?key={}",
							name.contains(":") ? "[" + name + "]" : name, port, access.key()));
			}
		})
			.then(machine.replace(keyFile, local::toString))
			.then(properties.openBrowser() ? open("") : Mono.just(true))
			.then();
	}

	/** Whether the settings have no engine and no server: the browser opens on the setup wizard then (F25). */
	private boolean firstRun() {
		return settings.current().engines().isEmpty() && settings.current().servers().isEmpty();
	}

	private Mono<Void> handOver(Path keyFile) {
		return machine.read(keyFile).flatMap(address -> {
			if (address.isEmpty()) {
				LOG.error("Another BestNode client with the settings {} is starting; try again", settings.file());
				exit.exit(1);
				return Mono.<Void>empty();
			}
			LOG.info("A BestNode client with the settings {} already runs; opening its web UI", settings.file());
			return machine.browse(URI.create(address.get().strip())).doOnNext(opened -> {
				if (!opened) {
					LOG.info("Its web UI is at {}", address.get().strip());
				}
				exit.exit(0);
			}).then();
		});
	}

	private static boolean portInUse(Throwable error) {
		for (Throwable cause = error; cause != null; cause = cause.getCause()) {
			if (cause instanceof BindException
					|| String.valueOf(cause.getMessage()).contains("Address already in use")) {
				return true;
			}
		}
		return false;
	}
}
