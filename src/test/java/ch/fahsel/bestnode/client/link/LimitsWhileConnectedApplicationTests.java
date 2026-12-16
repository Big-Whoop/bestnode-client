package ch.fahsel.bestnode.client.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.engine.FakeEngines;
import ch.fahsel.bestnode.client.play.LimitsProperties;
import ch.fahsel.bestnode.client.selfplay.FakeEnginesProperties;
import ch.fahsel.bestnode.client.selfplay.RecordingExit;
import ch.fahsel.bestnode.client.settings.ServerLimitsProperties;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.client.ui.UiServer;
import ch.fahsel.bestnode.protocol.Engines;
import ch.fahsel.bestnode.protocol.Footprint;
import ch.fahsel.bestnode.protocol.Hello;
import ch.fahsel.bestnode.protocol.Limits;
import ch.fahsel.bestnode.protocol.LimitsChange;
import ch.fahsel.bestnode.protocol.LimitsCheck;
import ch.fahsel.bestnode.protocol.LimitsImpact;
import ch.fahsel.bestnode.protocol.LimitsState;
import ch.fahsel.bestnode.protocol.Lowering;
import ch.fahsel.bestnode.protocol.ProtocolVersion;
import ch.fahsel.bestnode.protocol.Version;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.reactive.function.client.WebClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Changing the limits while connected (F44, ADR 0060 of bestnode-server): a raise in force at once, a lowering that
 * needs a choice, a pending lowering remembered and announced again, limits lowered offline announced as a lowering
 * after the running tournaments, keeping the current limits, and a server before protocol 0.17 that keeps F22's lock.
 */
@SpringBootTest(properties = "bestnode.uci.quit-timeout=3s")
@Import(RecordingExit.Config.class)
@DirtiesContext
class LimitsWhileConnectedApplicationTests {

	private static final Duration WAIT = Duration.ofSeconds(30);

	private static final FakeServer SERVER = new FakeServer();

	private static final Path FOLDER = temporary();

	private static final LimitsProperties TWO = new LimitsProperties(null, 2, 2.0, 50, null);

	@Autowired
	private Connections connections;

	@Autowired
	private Settings settings;

	@Autowired
	private UiServer ui;

	@Autowired
	private JsonMapper json;

	@DynamicPropertySource
	static void server(DynamicPropertyRegistry registry) {
		FakeEnginesProperties.register(registry, FakeEngines.engine("fake"), "bestnode.engines[0]");
		registry.add("bestnode.settings-file", () -> FOLDER.resolve("client.yaml").toString());
		registry.add("bestnode.servers[0].id", () -> "one");
		registry.add("bestnode.servers[0].name", () -> "box-3");
		registry.add("bestnode.servers[0].url", () -> SERVER.url().toString());
	}

	@BeforeEach
	void fourThreads() {
		settings.update(current -> current.withLimits(TWO).withServerLimits(ServerLimitsProperties.none())).block(WAIT);
	}

	@AfterEach
	void offline() {
		connections.disconnect(false);
		await().atMost(WAIT).until(() -> !connections.state().active());
	}

	@AfterAll
	static void stopServer() {
		SERVER.close();
	}

	@Test
	void aRaiseIsInForceAtOnceAndRemembered() throws Exception {
		Engines engines = signIn(Version.current());
		assertThat(engines.lowering()).isNull();
		assertThat(engines.limits().threads()).isEqualTo(2);

		CompletableFuture<ResponseEntity<String>> saved = call(HttpMethod.PUT, "/api/play",
				"{\"limits\": {\"threads\": 3, \"memoryGb\": 2, \"autoJoinPercent\": 50}}");
		LimitsChange change = SERVER.next(LimitsChange.class, WAIT);
		assertThat(change.when()).isNull();
		assertThat(change.limits().threads()).isEqualTo(3);
		SERVER.send(new LimitsState(change.requestId(), change.limits(), null));

		assertThat(saved.get(WAIT.toSeconds(), TimeUnit.SECONDS).getStatusCode().value()).isEqualTo(200);
		assertThat(settings.current().limits().threads()).isEqualTo(3);
		assertThat(settings.limits().threads()).as("the guard").isEqualTo(3);
		await().atMost(WAIT).until(() -> settings.current().serverLimits().of("one")
			.filter(known -> known.threads() == 3).isPresent());
		assertThat(Files.readString(settings.file())).contains("server-limits:", "server: one");
	}

	@Test
	void aLoweringThatDoesNotFitIsCheckedAndNeedsAChoice() throws Exception {
		signIn(Version.current());
		CompletableFuture<ResponseEntity<String>> checked = call(HttpMethod.POST, "/api/play/limits/check",
				"{\"threads\": 1, \"memoryGb\": 2, \"autoJoinPercent\": 50}");
		LimitsCheck check = SERVER.next(LimitsCheck.class, WAIT);
		assertThat(check.limits().threads()).isEqualTo(1);
		SERVER.send(impact(check.requestId(), check.limits(), null));
		JsonNode answer = json.readTree(checked.get(WAIT.toSeconds(), TimeUnit.SECONDS).getBody());
		assertThat(answer.get("lowering").asBoolean()).isTrue();
		assertThat(answer.get("impact").get("now").get("games")).hasSize(1);

		// without a choice the server refuses with the impact; nothing is saved
		CompletableFuture<ResponseEntity<String>> unchosen = call(HttpMethod.PUT, "/api/play",
				"{\"limits\": {\"threads\": 1, \"memoryGb\": 2, \"autoJoinPercent\": 50}}");
		LimitsChange change = SERVER.next(LimitsChange.class, WAIT);
		SERVER.send(impact(change.requestId(), change.limits(), "lowering the limits below what is committed needs a choice"));
		ResponseEntity<String> refused = unchosen.get(WAIT.toSeconds(), TimeUnit.SECONDS);
		assertThat(refused.getStatusCode().value()).isEqualTo(409);
		assertThat(json.readTree(refused.getBody()).get("lowering").asBoolean()).isTrue();
		assertThat(settings.current().limits().threads()).isEqualTo(2);

		// after the running tournaments: the limits set are the target, those before it stay in force
		UUID gameId = UUID.randomUUID();
		CompletableFuture<ResponseEntity<String>> chosen = call(HttpMethod.PUT, "/api/play",
				"{\"limits\": {\"threads\": 1, \"memoryGb\": 2, \"autoJoinPercent\": 50}, \"when\": \"after-tournaments\","
						+ " \"impact\": \"" + check.requestId() + "\", \"endGames\": [\"" + gameId + "\"]}");
		LimitsChange lowering = SERVER.next(LimitsChange.class, WAIT);
		assertThat(lowering.when()).isEqualTo(Lowering.When.AFTER_TOURNAMENTS);
		assertThat(lowering.impact()).isEqualTo(check.requestId());
		assertThat(lowering.endGames()).containsExactly(gameId);
		Limits before = new Limits(2, 2048, 50, Limits.AutoJoinPick.FIRST);
		SERVER.send(new LimitsState(lowering.requestId(), before, new Lowering(lowering.limits(),
				Lowering.When.AFTER_TOURNAMENTS, List.of(new Lowering.Tournament(UUID.randomUUID(), "Cup A")))));
		assertThat(chosen.get(WAIT.toSeconds(), TimeUnit.SECONDS).getStatusCode().value()).isEqualTo(200);
		assertThat(settings.current().limits().threads()).isEqualTo(1);
		assertThat(settings.limits().threads()).as("the guard keeps the limits in force").isEqualTo(2);
		await().atMost(WAIT).until(() -> settings.current().serverLimits().of("one")
			.filter(known -> "after-tournaments".equals(known.lowering())).isPresent());
		JsonNode view = json.readTree(call(HttpMethod.GET, "/api/settings", null).get(WAIT.toSeconds(), TimeUnit.SECONDS).getBody());
		assertThat(view.get("lowering").get("tournaments").get(0).asString()).isEqualTo("Cup A");
		assertThat(view.get("lowering").get("from").get("threads").asInt()).isEqualTo(2);

		// a reconnect continues it: the limits before it as current, the lowering announced
		connections.disconnect(false);
		await().atMost(WAIT).until(() -> !connections.state().active());
		Engines again = signIn(Version.current());
		assertThat(again.limits().threads()).isEqualTo(2);
		assertThat(again.lowering().limits().threads()).isEqualTo(1);
		assertThat(again.lowering().when()).isEqualTo(Lowering.When.AFTER_TOURNAMENTS);

		// keeping the current limits sends those before the lowering and sets them again
		CompletableFuture<ResponseEntity<String>> kept = call(HttpMethod.DELETE, "/api/play/lowering", null);
		LimitsChange keep = SERVER.next(LimitsChange.class, WAIT);
		assertThat(keep.when()).isNull();
		assertThat(keep.limits().threads()).isEqualTo(2);
		SERVER.send(new LimitsState(keep.requestId(), keep.limits(), null));
		assertThat(kept.get(WAIT.toSeconds(), TimeUnit.SECONDS).getStatusCode().value()).isEqualTo(200);
		assertThat(settings.configuredLimits().threads()).isEqualTo(2);
		assertThat(settings.configuredLimits().memoryMb()).isEqualTo(2048);
		await().atMost(WAIT).until(() -> settings.current().serverLimits().of("one")
			.filter(known -> known.lowering() == null && known.threads() == 2).isPresent());
	}

	@Test
	void limitsLoweredOfflineAreAnnouncedAsALoweringAfterTheRunningTournaments() {
		settings.update(current -> current.withServerLimits(ServerLimitsProperties.none()
			.with(ServerLimitsProperties.ServerLimits.inForce("one", new Limits(8, 8192, 50))))).block(WAIT);

		Engines engines = signIn(Version.current());

		assertThat(engines.limits().threads()).isEqualTo(8);
		assertThat(engines.lowering().limits().threads()).isEqualTo(2);
		assertThat(engines.lowering().when()).isEqualTo(Lowering.When.AFTER_TOURNAMENTS);
		assertThat(settings.limits().threads()).isEqualTo(8);
	}

	@Test
	void engineSettingsStayLockedWhileTheLimitsChange() throws Exception {
		signIn(Version.current());
		ResponseEntity<String> order = call(HttpMethod.PUT, "/api/play",
				"{\"limits\": {\"threads\": 2}, \"autoJoinPick\": \"random\"}").get(WAIT.toSeconds(), TimeUnit.SECONDS);
		assertThat(order.getStatusCode().value()).isEqualTo(409);
		assertThat(order.getBody()).contains("Disconnect first");
		ResponseEntity<String> measure = call(HttpMethod.POST, "/api/play/measure", "{}").get(WAIT.toSeconds(), TimeUnit.SECONDS);
		assertThat(measure.getStatusCode().value()).isEqualTo(409);
	}

	@Test
	void aServerBeforeProtocol017KeepsTheLimitsLocked() throws Exception {
		settings.update(current -> current.withServerLimits(ServerLimitsProperties.none()
			.with(ServerLimitsProperties.ServerLimits.inForce("one", new Limits(8, 8192, 50))))).block(WAIT);
		Engines engines = signIn(new Version(ProtocolVersion.MAJOR, 16));
		assertThat(engines.lowering()).as("an older server knows no lowering").isNull();
		assertThat(engines.limits().threads()).isEqualTo(2);

		ResponseEntity<String> saved = call(HttpMethod.PUT, "/api/play", "{\"limits\": {\"threads\": 1}}")
			.get(WAIT.toSeconds(), TimeUnit.SECONDS);

		assertThat(saved.getStatusCode().value()).isEqualTo(409);
		assertThat(saved.getBody()).contains("Disconnect first");
		ResponseEntity<String> check = call(HttpMethod.POST, "/api/play/limits/check", "{\"threads\": 1}")
			.get(WAIT.toSeconds(), TimeUnit.SECONDS);
		assertThat(check.getBody()).contains("\"lowering\":false");
	}

	private static LimitsImpact impact(UUID requestId, Limits limits, String refused) {
		var game = new LimitsImpact.Game(UUID.randomUUID(), UUID.randomUUID(), "Cup A", "1", "fake", "other", null,
				new Footprint(1, 100), new Footprint(0, 0), false, false);
		var now = new LimitsImpact.Choice(List.of(game), List.of(), List.of(), new Footprint(1, 0), null);
		var committed = new LimitsImpact.Committed(new Footprint(3, 300), new Footprint(1, 100), new Footprint(0, 0),
				new Footprint(0, 0), 3, 1);
		return new LimitsImpact(requestId, limits, true, committed, now, new LimitsImpact.Choice(List.of(game), List.of(),
				List.of(), null, null), new LimitsImpact.Choice(List.of(), List.of(), List.of(), null, null), refused);
	}

	private Engines signIn(Version version) {
		connections.connect("one");
		SERVER.next(Hello.class, WAIT);
		SERVER.send(new Hello(version, "bestnode-server", null, null));
		Engines engines = SERVER.next(Engines.class, WAIT);
		await().atMost(WAIT).until(() -> connections.state().phase() == ConnectionState.Phase.CONNECTED);
		return engines;
	}

	/** Calls the UI's API without waiting, so that the fake server can answer meanwhile. */
	private CompletableFuture<ResponseEntity<String>> call(HttpMethod method, String path, String body) {
		String origin = "http://localhost:" + ui.port();
		var request = WebClient.create(origin).method(method).uri(path).header(HttpHeaders.ORIGIN, origin);
		if (body != null) {
			request.contentType(MediaType.APPLICATION_JSON).bodyValue(body);
		}
		return request.exchangeToMono(response -> response.toEntity(String.class)).toFuture();
	}

	private static Path temporary() {
		try {
			return Files.createTempDirectory("bestnode-limits");
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}
}
