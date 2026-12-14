package ch.fahsel.bestnode.client.catalogue;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.client.reactive.LocalMachine;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;
import reactor.test.StepVerifier;

/** A catalogue build is downloaded only from allowed hosts, whole and with its checksum, or not at all (F25). */
class DownloadsTests {

	private static final byte[] ENGINE = new byte[3 * 1024 * 1024 + 17];

	static {
		new Random(42).nextBytes(ENGINE);
	}

	@TempDir
	private Path folder;

	private DisposableServer server;

	private LocalMachine machine;

	private Downloads downloads;

	@BeforeEach
	void serve() {
		server = HttpServer.create()
			.host("127.0.0.1")
			.port(0)
			.route(routes -> routes.get("/engine", (request, response) -> response.sendByteArray(Mono.just(ENGINE)))
				.get("/to-engine",
						(request, response) -> response.status(302).header("Location", "/engine").send())
				.get("/elsewhere",
						(request, response) -> response.status(302)
							.header("Location", "http://localhost:" + server.port() + "/engine")
							.send())
				.get("/gone", (request, response) -> response.status(404).send()))
			.bindNow();
		machine = new LocalMachine();
		downloads = new Downloads(machine, new CatalogueProperties(List.of("127.0.0.1"), folder,
				Duration.ofSeconds(30), "catalogue/engines.yaml"));
	}

	@AfterEach
	void close() {
		server.disposeNow();
		machine.close();
	}

	@Test
	void writesTheFileWhenItsChecksumMatches() throws Exception {
		Path file = folder.resolve(".partial/engine");
		AtomicLong progress = new AtomicLong();
		StepVerifier.create(downloads.download(build("/engine", sha256(ENGINE), ENGINE.length), file, progress::set))
			.expectNext(file)
			.verifyComplete();
		assertThat(Files.readAllBytes(file)).isEqualTo(ENGINE);
		assertThat(progress.get()).isEqualTo(ENGINE.length);
	}

	@Test
	void followsARedirectToAnAllowedHost() {
		StepVerifier.create(downloads.download(build("/to-engine", sha256(ENGINE), ENGINE.length),
				folder.resolve("engine"), bytes -> {
				}))
			.expectNextCount(1)
			.verifyComplete();
	}

	@Test
	void keepsNothingWhenTheChecksumDiffers() {
		Path file = folder.resolve("engine");
		StepVerifier.create(downloads.download(build("/engine", "0".repeat(64), ENGINE.length), file, bytes -> {
		})).expectErrorSatisfies(error -> assertThat(error).isInstanceOf(CatalogueException.class)
			.hasMessageContaining("did not match its checksum; nothing was kept")).verify();
		assertThat(file).doesNotExist();
	}

	@Test
	void stopsADownloadLargerThanTheCatalogueSays() {
		Path file = folder.resolve("engine");
		StepVerifier.create(downloads.download(build("/engine", sha256(ENGINE), 1000), file, bytes -> {
		})).expectErrorSatisfies(error -> assertThat(error).hasMessageContaining("sends more than")).verify();
		assertThat(file).doesNotExist();
	}

	@Test
	void refusesARedirectToAHostNotAllowed() {
		StepVerifier.create(downloads.download(build("/elsewhere", sha256(ENGINE), ENGINE.length),
				folder.resolve("engine"), bytes -> {
				}))
			.expectErrorSatisfies(error -> assertThat(error).hasMessageContaining("redirects to a host that is not allowed"))
			.verify();
	}

	@Test
	void refusesAUrlOnAHostNotAllowed() {
		var elsewhere = new CatalogueEngine.Build("x", List.of("linux"), List.of("x86-64"), List.of(), List.of(), "none",
				URI.create("https://example.org/engine"), sha256(ENGINE), ENGINE.length, "engine");
		StepVerifier.create(downloads.download(elsewhere, folder.resolve("engine"), bytes -> {
		})).expectErrorSatisfies(error -> assertThat(error).hasMessageContaining("is not on an allowed host")).verify();
	}

	@Test
	void reportsAMissingFile() {
		StepVerifier.create(downloads.download(build("/gone", sha256(ENGINE), ENGINE.length), folder.resolve("engine"),
				bytes -> {
				}))
			.expectErrorSatisfies(error -> assertThat(error).hasMessageContaining("answered 404"))
			.verify();
	}

	private CatalogueEngine.Build build(String path, String sha256, long size) {
		return new CatalogueEngine.Build("test", List.of("linux"), List.of("x86-64"), List.of(), List.of(), "none",
				URI.create("http://127.0.0.1:" + server.port() + path), sha256, size, "engine");
	}

	static String sha256(byte[] content) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
		}
		catch (java.security.NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
