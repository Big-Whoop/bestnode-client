package ch.fahsel.bestnode.client.catalogue;

import ch.fahsel.bestnode.client.reactive.LocalMachine;
import io.netty.channel.ChannelOption;
import io.netty.handler.codec.http.HttpHeaderNames;
import java.net.URI;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongConsumer;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.client.HttpClientResponse;

/**
 * Downloads a catalogue build (F25, server ADR 0039): over HTTPS, only from and redirected to the allowed hosts, at
 * most its size plus {@value #SLACK_BYTES} bytes, written as it arrives and checked against its SHA-256. A download
 * that fails leaves no file. The only requests it makes are the catalogue's URLs.
 */
@Component
public class Downloads {

	/** What a download may exceed its catalogue size by before it is stopped. */
	static final long SLACK_BYTES = 1 << 20;

	/** How much is gathered before it is written. */
	private static final long WRITE_BYTES = 1 << 20;

	private static final Duration CONNECT = Duration.ofSeconds(30);

	private static final Set<Integer> REDIRECTS = Set.of(301, 302, 303, 307, 308);

	private final LocalMachine machine;

	private final CatalogueProperties properties;

	private final HttpClient http;

	/** The system properties that make {@code proxyWithSystemProperties} use a proxy. */
	private static final List<String> PROXY_PROPERTIES = List.of("http.proxyHost", "https.proxyHost", "socksProxyHost");

	public Downloads(LocalMachine machine, CatalogueProperties properties) {
		this.machine = machine;
		this.properties = properties;
		HttpClient client = HttpClient.create();
		// Through a proxy, the proxy resolves the names; without one, the operating system does (ADR 1006).
		if (PROXY_PROPERTIES.stream().noneMatch(name -> System.getProperty(name) != null)) {
			client = client.resolver(machine.hostNames());
		}
		this.http = client
			.proxyWithSystemProperties()
			.option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) CONNECT.toMillis())
			.responseTimeout(CONNECT)
			.followRedirect((request, response) -> REDIRECTS.contains(response.status().code())
					&& allowedRedirect(response));
	}

	/**
	 * Downloads the build into the file, replacing it, and emits the file once its size and SHA-256 match.
	 *
	 * @param progress gets the bytes written so far, after each write
	 */
	public Mono<Path> download(CatalogueEngine.Build build, Path file, LongConsumer progress) {
		return download(build.url(), build.sha256(), build.size(), file, progress);
	}

	/**
	 * Downloads a file pinned by its SHA-256 and size into the file, replacing it, and emits the file once both match;
	 * also the client's own updates (F25, server ADR 0041), whose manifest is signed.
	 *
	 * @param progress gets the bytes written so far, after each write
	 */
	public Mono<Path> download(URI url, String expectedSha256, long size, Path file, LongConsumer progress) {
		return Mono.defer(() -> {
			if (!allowed(url)) {
				return Mono.error(new CatalogueException(url + " is not on an allowed host ("
						+ String.join(", ", properties.allowedHosts()) + ")"));
			}
			MessageDigest digest = sha256();
			AtomicLong received = new AtomicLong();
			AtomicLong written = new AtomicLong();
			AtomicLong gathered = new AtomicLong();
			long cap = size + SLACK_BYTES;
			Flux<byte[]> chunks = http.get()
				.uri(url)
				.response((response, body) -> response.status().code() == 200 ? body.asByteArray()
						: Flux.error(refused(url, response)));
			Mono<Path> downloaded = chunks.doOnNext(chunk -> {
				digest.update(chunk);
				if (received.addAndGet(chunk.length) > cap) {
					throw new CatalogueException(url + " sends more than the expected " + size + " bytes");
				}
			}).bufferUntil(chunk -> {
				if (gathered.addAndGet(chunk.length) >= WRITE_BYTES) {
					gathered.set(0);
					return true;
				}
				return false;
			}).concatMap(batch -> machine.append(file, batch).doOnSuccess(done -> {
				progress.accept(written.addAndGet(bytes(batch)));
			})).then(Mono.fromCallable(() -> {
				if (received.get() != size) {
					throw new CatalogueException(url + " sent " + received.get() + " bytes instead of " + size
							+ "; nothing was kept");
				}
				String sha256 = HexFormat.of().formatHex(digest.digest());
				if (!sha256.equals(expectedSha256)) {
					throw new CatalogueException(url + " did not match its checksum; nothing was kept");
				}
				return file;
			}));
			return machine.deleteTree(file)
				.then(downloaded)
				.timeout(properties.timeout(),
						Mono.error(() -> new CatalogueException(url + " took longer than " + properties.timeout())))
				.onErrorResume(error -> machine.deleteTree(file).onErrorComplete().then(Mono.error(error)));
		});
	}

	/**
	 * The body of a small file, such as the client's signed update manifest (F25): from an allowed host, at most
	 * {@code maxBytes}.
	 */
	public Mono<byte[]> fetch(URI url, int maxBytes) {
		return Mono.defer(() -> {
			if (!allowed(url)) {
				return Mono.error(new CatalogueException(url + " is not on an allowed host ("
						+ String.join(", ", properties.allowedHosts()) + ")"));
			}
			AtomicLong received = new AtomicLong();
			return http.get()
				.uri(url)
				.response((response, body) -> response.status().code() == 200 ? body.asByteArray()
						: Flux.error(refused(url, response)))
				.doOnNext(chunk -> {
					if (received.addAndGet(chunk.length) > maxBytes) {
						throw new CatalogueException(url + " sends more than " + maxBytes + " bytes");
					}
				})
				.reduceWith(java.io.ByteArrayOutputStream::new, (out, chunk) -> {
					out.writeBytes(chunk);
					return out;
				})
				.map(java.io.ByteArrayOutputStream::toByteArray)
				.timeout(CONNECT, Mono.error(() -> new CatalogueException(url + " took longer than " + CONNECT)));
		});
	}

	/** Whether a request may go to the URL: HTTPS to an allowed host, or plain HTTP to an allowed loopback host. */
	boolean allowed(URI url) {
		return url.getHost() != null && properties.allows(url.getHost()) && ("https".equals(url.getScheme())
				|| "http".equals(url.getScheme()) && CatalogueEngine.Build.loopback(url.getHost()));
	}

	private boolean allowedRedirect(HttpClientResponse response) {
		String location = response.responseHeaders().get(HttpHeaderNames.LOCATION);
		if (location == null) {
			return false;
		}
		URI target = URI.create(response.resourceUrl()).resolve(location);
		return allowed(target);
	}

	private static CatalogueException refused(URI url, HttpClientResponse response) {
		if (REDIRECTS.contains(response.status().code())) {
			return new CatalogueException(url + " redirects to a host that is not allowed: "
					+ response.responseHeaders().get(HttpHeaderNames.LOCATION));
		}
		return new CatalogueException(url + " answered " + response.status().code());
	}

	private static MessageDigest sha256() {
		try {
			return MessageDigest.getInstance("SHA-256");
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("this Java has no SHA-256", ex);
		}
	}

	/** The bytes of a batch. */
	static long bytes(List<byte[]> batch) {
		return batch.stream().mapToLong(chunk -> chunk.length).sum();
	}
}
