package ch.fahsel.bestnode.client.update;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.engine.FakeEngines;
import ch.fahsel.bestnode.client.link.Connections;
import ch.fahsel.bestnode.client.link.FakeServer;
import ch.fahsel.bestnode.client.selfplay.FakeEnginesProperties;
import ch.fahsel.bestnode.client.settings.SettingsConflictException;
import ch.fahsel.bestnode.protocol.Assign;
import ch.fahsel.bestnode.protocol.BestMove;
import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.End;
import ch.fahsel.bestnode.protocol.Engines;
import ch.fahsel.bestnode.protocol.Go;
import ch.fahsel.bestnode.protocol.Hello;
import ch.fahsel.bestnode.protocol.Hold;
import ch.fahsel.bestnode.protocol.Maintenance;
import ch.fahsel.bestnode.protocol.Notation;
import ch.fahsel.bestnode.protocol.Ready;
import ch.fahsel.bestnode.protocol.Result;
import ch.fahsel.bestnode.protocol.Termination;
import ch.fahsel.bestnode.protocol.TimeControl;
import ch.fahsel.bestnode.protocol.Version;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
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
 * The self-update against a local release page (F25, server ADR 0041): only a manifest signed with the update key
 * counts, the jar is kept only when its SHA-256 matches, a release for a newer Java runtime asks for a new
 * installation, and a ready version is installed through the launcher.
 */
@SpringBootTest
@DirtiesContext
class UpdatesApplicationTests {

	private static final AtomicReference<byte[]> MANIFEST = new AtomicReference<>(new byte[0]);

	private static final AtomicReference<String> REDIRECT = new AtomicReference<>();

	private static final byte[] JAR = "a new client".getBytes(StandardCharsets.UTF_8);

	private static final DisposableServer SERVER = HttpServer.create()
		.host("127.0.0.1")
		.port(0)
		.route(routes -> routes.get("/update.json", (request, response) -> REDIRECT.get() != null
				? response.status(302).header("Location", REDIRECT.get()).send()
				: response.sendByteArray(Mono.just(MANIFEST.get())))
			.get("/client.jar", (request, response) -> response.sendByteArray(Mono.just(JAR))))
		.bindNow();

	private static final Path APP = temporary();

	private static final FakeLauncher LAUNCHER = new FakeLauncher(APP, null);

	/** A BestNode server that tells of its scheduled update (F27). */
	private static final FakeServer PLAY = new FakeServer();

	@Autowired
	private Connections connections;

	@Autowired
	private Updates updates;

	@DynamicPropertySource
	static void release(DynamicPropertyRegistry registry) {
		registry.add("bestnode.catalogue.allowed-hosts", () -> "127.0.0.1");
		registry.add("bestnode.update.url", () -> "http://127.0.0.1:" + SERVER.port() + "/update.json");
		registry.add("bestnode.update.public-key", () -> TestKeys.publicPem(TestKeys.KEY));
		registry.add("bestnode.update.check", () -> "true");
		FakeEnginesProperties.register(registry, FakeEngines.engine("fake"), "bestnode.engines[0]");
		registry.add("bestnode.servers[0].id", () -> "play");
		registry.add("bestnode.servers[0].name", () -> "box-8");
		registry.add("bestnode.servers[0].url", () -> PLAY.url().toString());
	}

	@TestConfiguration
	static class Config {

		@Bean
		@Primary
		LauncherBridge testLauncher() {
			return LAUNCHER;
		}
	}

	@AfterAll
	static void close() {
		SERVER.disposeNow();
		PLAY.close();
	}

	@BeforeEach
	void reset() {
		LAUNCHER.switches.clear();
		REDIRECT.set(null);
		updates.switchNotCarriedOut();
		LAUNCHER.present(true);
		updates.automatic(false).block(Duration.ofSeconds(5));
	}

	@Test
	void refusesAManifestSignedWithAnotherKey() {
		MANIFEST.set(TestKeys.signed(manifest("9.0.0", 25, sha256(JAR), JAR.length), TestKeys.OTHER));
		checked();
		assertThat(updates.view().state()).isEqualTo(Updates.State.FAILED);
		assertThat(updates.view().failure()).contains("does not verify");
		assertThat(APP.resolve("9.0.0")).doesNotExist();
	}

	@Test
	void followsNoRedirectOutsideTheAllowedHosts() {
		REDIRECT.set("https://example.org/update.json");
		checked();
		assertThat(updates.view().state()).isEqualTo(Updates.State.FAILED);
		assertThat(updates.view().failure()).contains("not allowed");
	}

	@Test
	void keepsNoJarWhoseChecksumDiffers() {
		MANIFEST.set(TestKeys.signed(manifest("9.1.0", 25, "0".repeat(64), JAR.length), TestKeys.KEY));
		checked();
		assertThat(updates.view().state()).isEqualTo(Updates.State.FAILED);
		assertThat(updates.view().failure()).contains("checksum");
		assertThat(APP.resolve("9.1.0").resolve("bestnode-client.jar")).doesNotExist();
	}

	@Test
	void downloadsAVersionAndInstallsItThroughTheLauncher() throws IOException {
		MANIFEST.set(TestKeys.signed(manifest("9.2.0", 25, sha256(JAR), JAR.length), TestKeys.KEY));
		checked();
		assertThat(updates.view().state()).as(updates.view().failure()).isEqualTo(Updates.State.READY);
		assertThat(updates.view().latest()).isEqualTo("9.2.0");
		Path folder = APP.resolve("9.2.0");
		assertThat(folder.resolve("bestnode-client.jar")).hasBinaryContent(JAR);
		assertThat(Files.readString(folder.resolve("verified"))).isEqualTo(sha256(JAR));
		assertThat(Files.readString(folder.resolve("runtime"))).isEqualTo("25");
		assertThat(LAUNCHER.switches).as("automatic installation is off").isEmpty();

		updates.install();
		assertThatThrownBy(updates::install).as("one switch at a time").isInstanceOf(SettingsConflictException.class);
		await().atMost(Duration.ofSeconds(10)).until(() -> LAUNCHER.switches.size() == 1);
		assertThat(Files.readString(APP.resolve(Updates.CURRENT))).isEqualTo("9.2.0");
		assertThat(APP.resolve(Updates.RECONNECT)).as("it was not connected").doesNotExist();
	}

	@Test
	void installsByItselfOnceADayWhenAutomatic() {
		updates.automatic(true).block(Duration.ofSeconds(5));
		MANIFEST.set(TestKeys.signed(manifest("9.3.0", 25, sha256(JAR), JAR.length), TestKeys.KEY));
		checked();
		await().atMost(Duration.ofSeconds(10)).until(() -> LAUNCHER.switches.size() == 1);
		assertThat(APP.resolve(Updates.LAST_AUTO)).exists();
	}

	@Test
	void installsAtOnceAVersionTheServerNeedsAlthoughOneWasInstalledByItselfToday() throws IOException {
		updates.automatic(true).block(Duration.ofSeconds(5));
		Files.writeString(APP.resolve(Updates.LAST_AUTO), Instant.now().toString());
		MANIFEST.set(TestKeys.signed(manifest("9.6.0", 25, sha256(JAR), JAR.length), TestKeys.KEY));
		connections.connect("play");
		PLAY.next(Hello.class, Duration.ofSeconds(10));
		PLAY.send(new Hello(Version.current(), "bestnode-server", null, null));
		PLAY.next(Engines.class, Duration.ofSeconds(10));

		// free: no more game before T, and the server needs 9.6.0 from T on
		PLAY.send(new Maintenance(Maintenance.Phase.FREE, Instant.now().plusSeconds(600), "9.6.0",
				Instant.now().plusSeconds(720)));

		await().atMost(Duration.ofSeconds(10)).until(() -> LAUNCHER.switches.size() == 1);
		assertThat(Files.readString(APP.resolve(Updates.CURRENT))).isEqualTo("9.6.0");
		assertThat(Files.readString(APP.resolve(Updates.RECONNECT))).as("connects again after the switch")
			.isEqualTo("play");
		Files.delete(APP.resolve(Updates.RECONNECT));
		Files.delete(APP.resolve(Updates.LAST_AUTO));
		connections.disconnect(false);
	}

	/** F53: an engine the server holds for its own update keeps its hash; the client's update waits. */
	@Test
	void waitsWithAnAutomaticUpdateWhileTheServerHoldsAGameAndWhileItIsAway() throws IOException {
		updates.automatic(true).block(Duration.ofSeconds(5));
		Files.deleteIfExists(APP.resolve(Updates.LAST_AUTO));
		MANIFEST.set(TestKeys.signed(manifest("9.7.0", 25, sha256(JAR), JAR.length), TestKeys.KEY));
		UUID game = UUID.randomUUID();
		connections.connect("play");
		signIn();
		PLAY.send(new Assign(game, Color.WHITE, "fake", Notation.START_FEN, new TimeControl(60_000, 0), "x"));
		PLAY.next(Ready.class, Duration.ofSeconds(10));
		PLAY.send(new Hold(game, Color.WHITE));
		await().atMost(Duration.ofSeconds(10)).until(() -> Boolean.TRUE.equals(connections.undisturbed().thenReturn(false)
			.timeout(Duration.ofMillis(200), Mono.just(true)).block()));

		updates.checkNow();
		await().atMost(Duration.ofSeconds(10)).until(() -> updates.view().state() == Updates.State.INSTALLING);
		// the server restarts and is back
		PLAY.refuse(1001, "the server updates");
		signIn();
		assertThat(LAUNCHER.switches).as("held").isEmpty();
		PLAY.send(new Assign(game, Color.WHITE, "fake", Notation.START_FEN, new TimeControl(60_000, 0), "x"));
		PLAY.next(Ready.class, Duration.ofSeconds(10));
		assertThat(LAUNCHER.switches).as("still held").isEmpty();
		PLAY.send(new Go(game, Color.WHITE, List.of(), 60_000, 60_000, 0, 0));
		PLAY.next(BestMove.class, Duration.ofSeconds(10));
		assertThat(LAUNCHER.switches).as("the game goes on to its end").isEmpty();

		PLAY.send(new End(game, Color.WHITE, Result.DRAW, Termination.NORMAL, "stalemate"));

		await().atMost(Duration.ofSeconds(10)).until(() -> LAUNCHER.switches.size() == 1);
		Files.deleteIfExists(APP.resolve(Updates.RECONNECT));
		Files.deleteIfExists(APP.resolve(Updates.LAST_AUTO));
		connections.disconnect(false);
	}

	private static void signIn() {
		PLAY.next(Hello.class, Duration.ofSeconds(15));
		PLAY.send(new Hello(Version.current(), "bestnode-server", null, null));
		PLAY.next(Engines.class, Duration.ofSeconds(10));
	}

	@Test
	void asksForANewInstallationForANewerRuntime() {
		MANIFEST.set(TestKeys.signed(manifest("9.4.0", 99, sha256(JAR), JAR.length), TestKeys.KEY));
		checked();
		assertThat(updates.view().state()).isEqualTo(Updates.State.NEEDS_INSTALLER);
		assertThat(APP.resolve("9.4.0")).doesNotExist();
		assertThatThrownBy(updates::install).isInstanceOf(SettingsConflictException.class);
	}

	@Test
	void tellsOfAnOutdatedJavaAlsoWithoutANewerClient() {
		String feature = Integer.toString(Runtime.version().feature());
		String current = manifest("0.0.1", 25, sha256(JAR), JAR.length);
		MANIFEST.set(TestKeys.signed(current.replace("\"runtime\": 25,",
				"\"runtime\": 25, \"runtimeVersion\": \"" + feature + ".0.99\","), TestKeys.KEY));
		checked();
		assertThat(updates.view().state()).isEqualTo(Updates.State.CURRENT);
		assertThat(updates.view().java().latest()).isEqualTo(feature + ".0.99");
		assertThat(updates.view().java().nextStart()).isFalse();

		// the user's own Java is not the installation's
		LAUNCHER.present(false);
		checked();
		assertThat(updates.view().java()).isNull();

		LAUNCHER.present(true);
		MANIFEST.set(TestKeys.signed(current, TestKeys.KEY));
		checked();
		assertThat(updates.view().java()).isNull();
	}

	@Test
	void replacesOnlyItsOwnAppImage() {
		Path javaHome = Path.of("/tmp/.mount_BestNoX/lib/runtime");
		assertThat(Updates.ownImage(Map.of("APPIMAGE", "/home/anna/BestNode.AppImage", "APPDIR", "/tmp/.mount_BestNoX"),
				javaHome)).isTrue();
		// the portable archive, started from a terminal that is an AppImage itself
		assertThat(Updates.ownImage(Map.of("APPIMAGE", "/home/anna/Terminal.AppImage", "APPDIR", "/tmp/.mount_TerminY"),
				Path.of("/home/anna/BestNode-Client/lib/runtime"))).isFalse();
		assertThat(Updates.ownImage(Map.of(), javaHome)).isFalse();
	}

	@Test
	void onlyShowsAVersionWithoutTheLauncher() {
		LAUNCHER.present(false);
		MANIFEST.set(TestKeys.signed(manifest("9.5.0", 25, sha256(JAR), JAR.length), TestKeys.KEY));
		checked();
		assertThat(updates.view().state()).isEqualTo(Updates.State.AVAILABLE);
		assertThat(APP.resolve("9.5.0")).doesNotExist();
	}

	/** Checks now and waits until that check ended. */
	private void checked() {
		await().atMost(Duration.ofSeconds(10)).until(() -> !busy());
		var before = updates.view().lastCheck();
		updates.checkNow();
		await().atMost(Duration.ofSeconds(10)).until(() -> updates.view().lastCheck() != before && !busy());
	}

	private boolean busy() {
		var state = updates.view().state();
		return state == Updates.State.CHECKING || state == Updates.State.DOWNLOADING;
	}

	private String manifest(String version, int runtime, String sha256, long size) {
		return """
				{"version": "%s", "published": "2026-12-20T10:00:00Z", "runtime": %d, "protocol": "0.14",
				 "jar": {"url": "http://127.0.0.1:%d/client.jar", "sha256": "%s", "size": %d},
				 "notes": "https://example.org/notes"}
				""".formatted(version, runtime, SERVER.port(), sha256, size);
	}

	static String sha256(byte[] content) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static Path temporary() {
		try {
			return Files.createTempDirectory("bestnode-app");
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}
}
