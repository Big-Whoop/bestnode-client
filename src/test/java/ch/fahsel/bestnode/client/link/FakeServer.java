package ch.fahsel.bestnode.client.link;

import ch.fahsel.bestnode.protocol.Message;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;
import reactor.netty.http.websocket.WebsocketOutbound;
import tools.jackson.databind.json.JsonMapper;

/** A server with one WebSocket endpoint, played by the test: it sends what the test says and keeps what it gets. */
final class FakeServer implements AutoCloseable {

	private final JsonMapper json = JsonMapper.builder().build();

	private final BlockingQueue<Message> received = new LinkedBlockingQueue<>();

	/** The messages to the client of the current connection; each connection gets its own. */
	private final AtomicReference<Sinks.Many<String>> outgoing = new AtomicReference<>(
			Sinks.many().unicast().onBackpressureBuffer());

	private final DisposableServer server;

	private final AtomicInteger connections = new AtomicInteger();

	private final AtomicReference<WebsocketOutbound> current = new AtomicReference<>();

	FakeServer() {
		server = HttpServer.create()
			.host("127.0.0.1")
			.port(0)
			.route(routes -> routes.ws("/ws/client",
					(in, out) -> Mono.defer(() -> {
						Sinks.Many<String> messages = connections.getAndIncrement() == 0 ? outgoing.get()
								: Sinks.many().unicast().onBackpressureBuffer();
						outgoing.set(messages);
						current.set(out);
						return Mono.firstWithSignal(out.sendString(messages.asFlux()).then(),
							in.receive().asString().doOnNext(text -> received.add(json.readValue(text, Message.class))).then());
					})))
			.bindNow();
	}

	URI url() {
		return URI.create("ws://127.0.0.1:" + server.port() + "/ws/client");
	}

	void send(Message message) {
		outgoing.get().tryEmitNext(json.writeValueAsString(message));
	}

	/** How many connections the client opened. */
	int connections() {
		return connections.get();
	}

	/** Closes the connection with a close code, as a server that refuses the client does. */
	void refuse(int code, String reason) {
		current.get().sendClose(code, reason).subscribe();
	}

	/** Ends the connection from the server's side. */
	void hangUp() {
		outgoing.get().tryEmitComplete();
	}

	/** The next message of the given type from the client; messages of other types before it are skipped. */
	<T extends Message> T next(Class<T> type, Duration timeout) {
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
