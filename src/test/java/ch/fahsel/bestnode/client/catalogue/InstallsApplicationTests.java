package ch.fahsel.bestnode.client.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.engine.CatalogueEntry;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.FakeEngines;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.client.settings.SettingsConflictException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

/**
 * Installing catalogue engines against a local release page (F25): downloaded, checked, unpacked, configured before
 * the first start, tested by the measurement; a build that dies of an illegal instruction makes way for the next, an
 * engine that reports another name is removed; updates keep the key and the previous version.
 */
@SpringBootTest
@DirtiesContext
class InstallsApplicationTests {

	private static final Map<String, byte[]> FILES = new ConcurrentHashMap<>();

	/** The files the local release page was asked for. */
	private static final java.util.Set<String> REQUESTED = ConcurrentHashMap.newKeySet();

	private static final DisposableServer SERVER = HttpServer.create()
		.host("127.0.0.1")
		.port(0)
		.route(routes -> routes.get("/{file}", (request, response) -> {
			REQUESTED.add(request.param("file"));
			byte[] content = FILES.get(request.param("file"));
			return content == null ? response.status(404).send() : response.sendByteArray(Mono.just(content));
		}).get("/slow/{file}", (request, response) -> response.sendByteArray(Mono.delay(Duration.ofSeconds(60))
			.map(ignored -> FILES.get(request.param("file"))))))
		.bindNow();

	private static final AtomicReference<List<CatalogueEngine>> CATALOGUE = new AtomicReference<>(List.of());

	@Autowired
	private Installs installs;

	@Autowired
	private Settings settings;

	@DynamicPropertySource
	static void catalogue(DynamicPropertyRegistry registry) {
		registry.add("bestnode.catalogue.allowed-hosts", () -> "127.0.0.1");
	}

	@AfterAll
	static void close() {
		SERVER.disposeNow();
	}

	@TestConfiguration
	static class Config {

		@Bean
		@Primary
		Catalogue testCatalogue() {
			return () -> Mono.fromSupplier(CATALOGUE::get);
		}
	}

	@Test
	void installsTheNextBuildWhenTheFirstDiesOfAnIllegalInstruction() throws Exception {
		CATALOGUE.set(List.of(engine("fake", "1", "FakeEngine", build("fast", "none", "sigill", script("kill -ILL $$"), "fake-fast"),
				build("safe", "tar.gz", "fake.tar.gz", tarGz("fake/engine", fakeEngine()), "fake/engine"))));
		installs.install(List.of("fake")).block(Duration.ofSeconds(10));
		await().atMost(Duration.ofSeconds(90)).until(() -> !installs.busy());

		assertThat(installs.jobs()).filteredOn(job -> job.id().equals("fake")).singleElement().satisfies(job -> {
			assertThat(job.state()).as(job.failure()).isEqualTo(Installs.State.DONE);
			assertThat(job.build()).isEqualTo("safe");
		});
		EngineProperties.Engine engine = installed("fake");
		assertThat(engine.catalogue()).isEqualTo(new CatalogueEntry("fake", "1", "safe"));
		assertThat(Path.of(engine.command())).hasFileName("engine").exists().isExecutable();
		assertThat(Path.of(engine.command()).getParent()).hasFileName("1");
		assertThat(engine.options()).containsEntry("Hash", "16");
		assertThat(engine.footprint()).as("measured").isNotNull();
		assertThat(Path.of(engine.command()).resolveSibling("fake-fast")).doesNotExist();

		// an update keeps the key and the version before, which a step back returns to
		CATALOGUE.set(List.of(engine("fake", "2", "FakeEngine",
				build("safe", "none", "fake-2", fakeEngine(), "engine-2"))));
		installs.update(engine.name());
		await().atMost(Duration.ofSeconds(90)).until(() -> !installs.busy());
		EngineProperties.Engine updated = installed("fake");
		assertThat(updated.name()).isEqualTo(engine.name());
		assertThat(updated.catalogue()).isEqualTo(new CatalogueEntry("fake", "2", "safe", engine.command(), "1"));
		assertThat(Path.of(updated.command())).hasFileName("engine-2");

		installs.stepBack(engine.name());
		await().atMost(Duration.ofSeconds(90)).until(() -> !installs.busy());
		EngineProperties.Engine back = installed("fake");
		assertThat(back.command()).isEqualTo(engine.command());
		assertThat(back.catalogue().version()).isEqualTo("1");
		assertThat(back.catalogue().previousVersion()).isEqualTo("2");

		// a failed update to that version again keeps the folder the step back can return to
		CATALOGUE.set(List.of(engine("fake", "2", "Another",
				build("safe", "none", "fake-2b", fakeEngine(), "engine-2b"))));
		installs.update(engine.name());
		await().atMost(Duration.ofSeconds(90)).until(() -> !installs.busy());
		assertThat(installs.jobs()).filteredOn(job -> job.id().equals("fake")).singleElement()
			.satisfies(job -> assertThat(job.state()).isEqualTo(Installs.State.FAILED));
		assertThat(installed("fake")).isEqualTo(back);
		assertThat(Path.of(back.catalogue().previous())).exists();
	}

	@Test
	void refusesASecondJobAndCancelsADownload() {
		CatalogueEngine.Build fast = build("only", "none", "slow-engine", fakeEngine(), "slow");
		CatalogueEngine.Build slow = new CatalogueEngine.Build(fast.name(), fast.os(), fast.arch(), fast.requires(),
				fast.avoid(), fast.archive(), URI.create("http://127.0.0.1:" + SERVER.port() + "/slow/slow-engine"),
				fast.sha256(), fast.size(), fast.executable());
		CATALOGUE.set(List.of(engine("slow", "1", "FakeEngine", slow)));
		installs.install(List.of("slow")).block(Duration.ofSeconds(10));
		assertThatThrownBy(() -> installs.install(List.of("slow")).block(Duration.ofSeconds(10)))
			.isInstanceOf(SettingsConflictException.class);

		installs.cancel();
		await().atMost(Duration.ofSeconds(20)).until(() -> !installs.busy());
		assertThat(installs.jobs()).filteredOn(job -> job.id().equals("slow")).singleElement().satisfies(job -> {
			assertThat(job.state()).isEqualTo(Installs.State.FAILED);
			assertThat(job.failure()).isEqualTo("cancelled");
		});
		assertThat(settings.current().engines()).noneMatch(each -> each.catalogue() != null
				&& each.catalogue().id().equals("slow"));
	}

	@Test
	void removesAnEngineThatReportsAnotherName() throws Exception {
		CATALOGUE.set(List.of(engine("liar", "1", "Stockfish", build("only", "none", "liar", fakeEngine(), "liar"))));
		installs.install(List.of("liar")).block(Duration.ofSeconds(10));
		await().atMost(Duration.ofSeconds(90)).until(() -> !installs.busy());

		assertThat(installs.jobs()).filteredOn(job -> job.id().equals("liar")).singleElement().satisfies(job -> {
			assertThat(job.state()).isEqualTo(Installs.State.FAILED);
			assertThat(job.failure()).contains("reported itself as \"FakeEngine").contains("instead of \"Stockfish\"");
		});
		assertThat(settings.current().engines()).noneMatch(each -> each.catalogue() != null
				&& each.catalogue().id().equals("liar"));
	}

	@Test
	@org.junit.jupiter.api.condition.EnabledOnOs(org.junit.jupiter.api.condition.OS.LINUX)
	void namesASharedLibraryThisComputerLacksAndDownloadsNothing() {
		CatalogueEngine.Build plain = build("needs", "none", "needs-library", fakeEngine(), "needs");
		CatalogueEngine.Build needs = new CatalogueEngine.Build(plain.name(), plain.os(), plain.arch(), plain.requires(),
				plain.avoid(), List.of("libbestnode-missing.so.7"), plain.archive(), plain.url(), plain.sha256(),
				plain.size(), plain.executable());
		CATALOGUE.set(List.of(engine("needy", "1", "FakeEngine", needs)));
		installs.install(List.of("needy")).block(Duration.ofSeconds(10));
		await().atMost(Duration.ofSeconds(30)).until(() -> !installs.busy());
		assertThat(installs.jobs()).filteredOn(job -> job.id().equals("needy")).singleElement().satisfies(job -> {
			assertThat(job.state()).isEqualTo(Installs.State.FAILED);
			assertThat(job.failure()).isEqualTo("Needy needs the system library libbestnode-missing.so.7, which this "
					+ "computer does not have; install it with the system's package manager and try again");
		});
		assertThat(REQUESTED).doesNotContain("needs-library");
	}

	@Test
	@org.junit.jupiter.api.condition.EnabledOnOs(org.junit.jupiter.api.condition.OS.LINUX)
	void skipsABuildWhoseLibraryIsMissingForALaterOne() {
		CatalogueEngine.Build plain = build("needs", "none", "needs-first", fakeEngine(), "needs");
		CatalogueEngine.Build needs = new CatalogueEngine.Build(plain.name(), plain.os(), plain.arch(), plain.requires(),
				plain.avoid(), List.of("libbestnode-missing.so.7"), plain.archive(), plain.url(), plain.sha256(),
				plain.size(), plain.executable());
		CATALOGUE.set(List.of(engine("choosy", "1", "FakeEngine", needs,
				build("plain", "none", "plain-second", fakeEngine(), "plain"))));
		installs.install(List.of("choosy")).block(Duration.ofSeconds(10));
		await().atMost(Duration.ofSeconds(90)).until(() -> !installs.busy());
		assertThat(installs.jobs()).filteredOn(job -> job.id().equals("choosy")).singleElement().satisfies(job -> {
			assertThat(job.state()).as(job.failure()).isEqualTo(Installs.State.DONE);
			assertThat(job.build()).isEqualTo("plain");
		});
		assertThat(REQUESTED).doesNotContain("needs-first");
	}

	@Test
	void failsWhenNoBuildRunsOnTheLastOne() throws Exception {
		CATALOGUE.set(List.of(engine("crash", "1", "Crash", build("a", "none", "crash-a", script("kill -ILL $$"), "a"),
				build("b", "none", "crash-b", script("kill -ILL $$"), "b"))));
		installs.install(List.of("crash")).block(Duration.ofSeconds(10));
		await().atMost(Duration.ofSeconds(90)).until(() -> !installs.busy());
		assertThat(installs.jobs()).filteredOn(job -> job.id().equals("crash")).singleElement().satisfies(job -> {
			assertThat(job.state()).isEqualTo(Installs.State.FAILED);
			assertThat(job.failure()).isEqualTo("this processor cannot run any build of Crash");
		});
	}

	private EngineProperties.Engine installed(String id) {
		return settings.current()
			.engines()
			.stream()
			.filter(each -> each.catalogue() != null && each.catalogue().id().equals(id))
			.findFirst()
			.orElseThrow();
	}

	private static CatalogueEngine engine(String id, String version, String idName, CatalogueEngine.Build... builds) {
		return new CatalogueEngine(id, id.substring(0, 1).toUpperCase(Locale.ROOT) + id.substring(1), version, "A test engine.", "MIT",
				URI.create("https://example.org/LICENSE"), URI.create("https://example.org/source"), true, idName,
				Map.of("Threads", "1", "Hash", "16"), List.of(builds));
	}

	/** A build for this machine, served from the local release page. */
	private static CatalogueEngine.Build build(String name, String archive, String file, byte[] content,
			String executable) {
		FILES.put(file, content);
		return new CatalogueEngine.Build(name, List.of("linux"), List.of("x86-64", "arm64"), List.of(), List.of(),
				archive, URI.create("http://127.0.0.1:" + SERVER.port() + "/" + file), DownloadsTests.sha256(content),
				content.length, executable);
	}

	private static byte[] script(String body) {
		return ("#!/bin/sh\n" + body + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
	}

	/** The fake engine of the test resources, started by a script, as a catalogue engine is one program. */
	private static byte[] fakeEngine() {
		return script("exec '" + FakeEngines.java() + "' -cp '" + FakeEngines.chesslib() + "' '" + FakeEngines.source()
				+ "' \"$@\"");
	}

	private static byte[] tarGz(String entry, byte[] content) throws IOException, InterruptedException {
		Path folder = Files.createTempDirectory("catalogue-tar");
		try {
			Path file = folder.resolve(entry);
			Files.createDirectories(file.getParent());
			Files.write(file, content);
			Process tar = new ProcessBuilder("tar", "czf", "out.tar.gz", entry).directory(folder.toFile())
				.inheritIO()
				.start();
			assertThat(tar.waitFor()).isZero();
			return Files.readAllBytes(folder.resolve("out.tar.gz"));
		}
		catch (UncheckedIOException ex) {
			throw ex.getCause();
		}
	}
}
