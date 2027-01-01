package ch.fahsel.bestnode.client.link;

import ch.fahsel.bestnode.protocol.Message;
import ch.fahsel.bestnode.protocol.Ping;
import ch.fahsel.bestnode.protocol.Pong;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;
import reactor.netty.http.websocket.WebsocketOutbound;
import tools.jackson.databind.json.JsonMapper;

/** A server with one WebSocket endpoint, played by the test: it sends what the test says and keeps what it gets. */
public final class FakeServer implements AutoCloseable {

	/** The nonce of the pings the server sends by itself; their pongs are not kept. */
	private static final long OWN_PING = -1;

	private final JsonMapper json = JsonMapper.builder().build();

	private final BlockingQueue<Message> received = new LinkedBlockingQueue<>();

	/** The messages to the client of the current connection; each connection gets its own. */
	private final AtomicReference<Sinks.Many<String>> outgoing = new AtomicReference<>(
			Sinks.many().unicast().onBackpressureBuffer());

	private final DisposableServer server;

	private final AtomicInteger connections = new AtomicInteger();

	private final AtomicReference<Boolean> stalling = new AtomicReference<>(false);

	private final AtomicInteger stalls = new AtomicInteger();

	private final AtomicReference<Boolean> silent = new AtomicReference<>(false);

	private final AtomicReference<WebsocketOutbound> current = new AtomicReference<>();

	/** The answers to token requests, in order, when the server gives tokens (F05); empty: it has no accounts. */
	private final BlockingQueue<String> tokenAnswers = new LinkedBlockingQueue<>();

	private final AtomicReference<Boolean> accounts = new AtomicReference<>(false);

	/** The bodies of the authorization requests and the times of the token requests. */
	private final BlockingQueue<String> authorizationRequests = new LinkedBlockingQueue<>();

	private final BlockingQueue<Long> polls = new LinkedBlockingQueue<>();

	public FakeServer() {
		server = HttpServer.create()
			.host("127.0.0.1")
			.port(0)
			.route(routes -> routes.post("/api/client-authorizations", (request, response) -> request.receive()
				.aggregate()
				.asString()
				.defaultIfEmpty("")
				.flatMap(body -> {
					if (!accounts.get()) {
						return response.status(404).send().then();
					}
					authorizationRequests.add(body);
					return response.header("Content-Type", "application/json")
						.sendString(Mono.just("{\"deviceCode\":\"device-1\",\"userCode\":\"ABCD-EFGH\","
								+ "\"verificationUri\":\"http://site/connect\","
								+ "\"verificationUriComplete\":\"http://site/connect?code=ABCD-EFGH\","
								+ "\"expiresIn\":900,\"interval\":1}"))
						.then();
				}))
				.post("/api/client-authorizations/token", (request, response) -> request.receive().then(Mono.defer(() -> {
					polls.add(System.nanoTime());
					String answer = tokenAnswers.poll();
					if (answer == null) {
						answer = "authorization_pending";
					}
					if (answer.startsWith("bn_")) {
						return response.header("Content-Type", "application/json")
							.sendString(Mono.just("{\"token\":\"" + answer + "\",\"name\":\"peter/box-3\"}"))
							.then();
					}
					return response.status(400)
						.header("Content-Type", "application/json")
						.sendString(Mono.just("{\"error\":\"" + answer + "\"}"))
						.then();
				})))
				.get("/ws/client", (request, response) -> stalling.get() ? stalled() : response.sendWebsocket(
					(in, out) -> Mono.defer(() -> {
						Sinks.Many<String> messages = connections.getAndIncrement() == 0 ? outgoing.get()
								: Sinks.many().unicast().onBackpressureBuffer();
						outgoing.set(messages);
						current.set(out);
						return Mono.firstWithSignal(out.sendString(messages.asFlux().publish(this::withPings)).then(),
							in.receive().asString().doOnNext(this::keep).then());
					}))))
			.bindNow();
	}

	public URI url() {
		return URI.create("ws://127.0.0.1:" + server.port() + "/ws/client");
	}

	public void send(Message message) {
		outgoing.get().tryEmitNext(json.writeValueAsString(message));
	}

	/**
	 * Gives tokens from now on (F05): each token request gets the next answer, an RFC 8628 error such as
	 * {@code slow_down} or a token starting with {@code bn_}; {@code authorization_pending} when none is left.
	 */
	void giveTokens(String... answers) {
		accounts.set(true);
		tokenAnswers.clear();
		tokenAnswers.addAll(java.util.List.of(answers));
		polls.clear();
		authorizationRequests.clear();
	}

	/** The next authorization request's body. */
	String nextAuthorizationRequest(Duration timeout) {
		try {
			String body = authorizationRequests.poll(timeout.toNanos(), TimeUnit.NANOSECONDS);
			if (body == null) {
				throw new AssertionError("no authorization request within " + timeout);
			}
			return body;
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AssertionError(ex);
		}
	}

	/** When the client asked for the token, by {@link System#nanoTime()}. */
	java.util.List<Long> polls() {
		return java.util.List.copyOf(polls);
	}

	/** Every connection is pinged once a second, as the real server does every 5 s, until it ends or the server is silent. */
	private Flux<String> withPings(Flux<String> messages) {
		return messages.mergeWith(Flux.interval(Duration.ofSeconds(1))
			.onBackpressureDrop()
			.filter(tick -> !silent.get())
			.map(tick -> json.writeValueAsString(new Ping(OWN_PING)))
			.takeUntilOther(messages.ignoreElements()));
	}

	private void keep(String text) {
		Message message = json.readValue(text, Message.class);
		if (!(message instanceof Pong pong && pong.nonce() == OWN_PING)) {
			received.add(message);
		}
	}

	/** Sends no pings any more, as if the network had lost the connection without telling either side, or sends them again. */
	void silent(boolean silent) {
		this.silent.set(silent);
	}

	/** Accepts connections but does not answer the upgrade to a WebSocket any more, or answers it again. */
	void stalling(boolean stalling) {
		this.stalling.set(stalling);
	}

	/** How many upgrades were left without an answer. */
	int stalls() {
		return stalls.get();
	}

	private Mono<Void> stalled() {
		return Mono.defer(() -> {
			stalls.incrementAndGet();
			return Mono.never();
		});
	}

	/** How many connections the client opened. */
	int connections() {
		return connections.get();
	}

	/** Closes the connection with a close code, as a server that refuses the client does. */
	public void refuse(int code, String reason) {
		current.get().sendClose(code, reason).subscribe();
	}

	/** Ends the connection from the server's side. */
	void hangUp() {
		outgoing.get().tryEmitComplete();
	}

	/** The next message of the given type from the client; messages of other types before it are skipped. */
	public <T extends Message> T next(Class<T> type, Duration timeout) {
		long deadline = System.nanoTime() + timeout.toNanos();
		while (true) {
			Message message;
			try {
				message = received.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new AssertionError(ex);
			}
			if (message == null) {
				throw new AssertionError("no " + type.getSimpleName() + " from the client within " + timeout);
			}
			if (type.isInstance(message)) {
				return type.cast(message);
			}
		}
	}

	@Override
	public void close() {
		server.disposeNow();
	}
}
