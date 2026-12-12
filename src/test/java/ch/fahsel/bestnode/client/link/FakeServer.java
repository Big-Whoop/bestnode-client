package ch.fahsel.bestnode.client.link;

import ch.fahsel.bestnode.protocol.Message;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;
import tools.jackson.databind.json.JsonMapper;

/** A server with one WebSocket endpoint, played by the test: it sends what the test says and keeps what it gets. */
final class FakeServer implements AutoCloseable {

	private final JsonMapper json = JsonMapper.builder().build();

	private final BlockingQueue<Message> received = new LinkedBlockingQueue<>();

	private final Sinks.Many<String> outgoing = Sinks.many().unicast().onBackpressureBuffer();

	private final DisposableServer server;

	private final AtomicInteger connections = new AtomicInteger();

	FakeServer() {
		server = HttpServer.create()
			.host("127.0.0.1")
			.port(0)
			.route(routes -> routes.ws("/ws/client",
					(in, out) -> Mono.fromRunnable(connections::incrementAndGet).then(Mono.firstWithSignal(out.sendString(outgoing.asFlux()).then(),
							in.receive().asString().doOnNext(text -> received.add(json.readValue(text, Message.class))).then()))))
			.bindNow();
	}

	URI url() {
		return URI.create("ws://127.0.0.1:" + server.port() + "/ws/client");
	}

	void send(Message message) {
		outgoing.tryEmitNext(json.writeValueAsString(message));
	}

	/** How many connections the client opened. */
	int connections() {
		return connections.get();
	}

	/** Ends the connection from the server's side. */
	void hangUp() {
		outgoing.tryEmitComplete();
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
