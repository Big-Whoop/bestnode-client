package ch.fahsel.bestnode.client.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.engine.FakeEngines;
import ch.fahsel.bestnode.client.selfplay.FakeEnginesProperties;
import ch.fahsel.bestnode.client.selfplay.RecordingExit;
import ch.fahsel.bestnode.client.settings.Measurements;
import ch.fahsel.bestnode.client.settings.Settings;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

/** The web UI against the running client: who is let in, and the API for engines, options, servers and files. */
@SpringBootTest
@Import(RecordingExit.Config.class)
@DirtiesContext
class UiApplicationTests {

	private static final String TOKEN = "0123456789abcdef0123456789abcdef";

	@Autowired
	private UiServer server;

	@Autowired
	private Settings settings;

	@Autowired
	private RecordingExit exit;

	@Autowired
	private Measurements measurements;

	private WebTestClient client;

	@DynamicPropertySource
	static void engine(DynamicPropertyRegistry registry) {
		FakeEnginesProperties.register(registry, FakeEngines.engine("fake"), "bestnode.engines[0]");
	}

	/** Waits until the engines measured after a save are measured (F22). */
	private void awaitMeasured() {
		await().atMost(Duration.ofSeconds(60)).until(() -> !measurements.measuring());
	}

	@BeforeEach
	void enter() {
		await().atMost(Duration.ofSeconds(20)).until(() -> server.port() > 0);
		client = WebTestClient.bindToServer().baseUrl(base()).responseTimeout(Duration.ofSeconds(30)).build();
	}

	@Test
	void writesItsAddressWithoutAKeyNextToTheSettings() throws IOException {
		Path keyFile = settings.file().resolveSibling("ui-key");
		assertThat(Files.readString(keyFile)).isEqualTo(base() + "/");
		assertThat(exit.code()).isEmpty();
	}

	@Test
	void theSetupWizardStartsFromWhatTheClientKnows() {
		client.get().uri("/api/setup").exchange().expectStatus().isOk().expectBody()
			.jsonPath("$.hostName").isNotEmpty()
			.jsonPath("$.firstRun").isEqualTo(false)
			.jsonPath("$.shares.little.autoJoinPercent").isEqualTo(50)
			.jsonPath("$.shares.most.memoryGb").doesNotExist()
			.jsonPath("$.loginItem.available").isEqualTo(false)
			.jsonPath("$.loginItem.reason").value(reason -> assertThat((String) reason).contains("from a jar"));
		client.get().uri("/api/catalogue").exchange().expectStatus().isOk().expectBody()
			.jsonPath("$[0].id").isEqualTo("stockfish")
			.jsonPath("$[0].licence").isEqualTo("GPL-3.0-only")
			.jsonPath("$[0].installedKey").doesNotExist();
	}

	@Test
	void stepTwoSetsTheLimitsToAChoice() {
		var before = settings.current().limits();
		try {
			change("PUT", "/api/setup/share", "{\"share\": \"most\"}").expectStatus().isOk();
			assertThat(settings.current().limits().threads()).isEqualTo(settings.hardware().cores());
			assertThat(settings.current().limits().autoJoinPercent()).isEqualTo(50);
			client.get().uri("/api/setup").exchange().expectBody().jsonPath("$.share").isEqualTo("most");
			change("PUT", "/api/setup/share", "{\"share\": \"all\"}").expectStatus().isBadRequest();
		}
		finally {
			settings.update(current -> current.withLimits(before)).block(Duration.ofSeconds(10));
		}
	}

	@Test
	void connectsAtStartToOneServerAtMost() {
		change("POST", "/api/servers", "{\"id\": \"lab\", \"url\": \"wss://bestnode.example.org/ws/client\", "
				+ "\"name\": \"box\", \"connectTimeout\": \"10s\"}").expectStatus().is2xxSuccessful();
		try {
			change("PUT", "/api/servers/lab/connect-at-start", "{\"enabled\": true}").expectStatus().isOk()
				.expectBody().jsonPath("$.connectAtStart").isEqualTo("lab");
			assertThat(settings.current().connectAtStart()).isEqualTo("lab");
			// the web UI shows the switch from the settings it is sent
			get("/api/settings").expectStatus().isOk().expectBody().jsonPath("$.connectAtStart").isEqualTo("lab");
			change("PUT", "/api/servers/none/connect-at-start", "{\"enabled\": true}").expectStatus().isNotFound();
			change("PUT", "/api/servers/lab/connect-at-start", "{\"enabled\": false}").expectStatus().isOk();
			assertThat(settings.current().connectAtStart()).isNull();
			change("PUT", "/api/servers/lab/connect-at-start", "{\"enabled\": true}").expectStatus().isOk();
		}
		finally {
			change("DELETE", "/api/servers/lab", null).expectStatus().isOk();
		}
		assertThat(settings.current().connectAtStart()).isNull();
	}

	@Test
	void startAtLoginIsRefusedForTheJar() {
		change("PUT", "/api/login-item", "{\"enabled\": true}").expectStatus().is4xxClientError();
	}

	@Test
	void needsNoKeyOnLoopback() {
		client.get().uri("/api/settings").exchange().expectStatus().isOk();
		client.get().uri("/").exchange().expectStatus().isOk().expectBody(String.class)
			.value(body -> assertThat(body).contains("<div id=\"root\">"));
		client.get().uri("/?key=" + server.key()).exchange().expectStatus().isSeeOther().expectHeader().location("/");
		client.get().uri("/?key=from-an-earlier-start").exchange().expectStatus().isSeeOther();
	}

	@Test
	void servesItsFilesFromMemory() {
		String index = client.get().uri("/").exchange().expectStatus().isOk()
			.expectHeader().contentTypeCompatibleWith(MediaType.TEXT_HTML)
			.expectBody(String.class).returnResult().getResponseBody();
		Matcher script = Pattern.compile("src=\"/(assets/[^\"]+\\.js)\"").matcher(String.valueOf(index));
		assertThat(script.find()).isTrue();
		client.get().uri("/" + script.group(1)).exchange().expectStatus().isOk()
			.expectHeader().contentTypeCompatibleWith(MediaType.parseMediaType("text/javascript"));
		client.get().uri("/assets/missing.js").exchange().expectStatus().isNotFound();
		client.head().uri("/" + script.group(1)).exchange().expectStatus().isOk();
	}

	@Test
	void answersOnlyToItsOwnHostNames() {
		client.get().uri("/api/settings").header(HttpHeaders.HOST, "evil.example:" + server.port())
			.exchange().expectStatus().isForbidden();
		client.get().uri("/api/settings").header(HttpHeaders.HOST, "127.0.0.1:" + server.port())
			.exchange().expectStatus().isOk();
	}

	@Test
	void takesChangesOnlyFromItselfAndAsJson() {
		String body = "{\"limits\": {\"threads\": 1}}";
		client.put().uri("/api/play").contentType(MediaType.APPLICATION_JSON)
			.bodyValue(body).exchange().expectStatus().isForbidden();
		client.put().uri("/api/play").header(HttpHeaders.ORIGIN, "http://evil.example")
			.contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange().expectStatus().isForbidden();
		client.put().uri("/api/play").header(HttpHeaders.ORIGIN, base())
			.contentType(MediaType.TEXT_PLAIN).bodyValue(body).exchange().expectStatus()
			.isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
		assertThat(settings.current().limits().threads()).isNull();
		awaitMeasured();
		change("PUT", "/api/play", body).expectStatus().isOk();
		assertThat(settings.current().limits().threads()).isEqualTo(1);
		awaitMeasured();
		change("PUT", "/api/play", "{}").expectStatus().isOk();
		awaitMeasured();
	}

	@Test
	void savesThePlayTabAllOrNothing() {
		int threads = Runtime.getRuntime().availableProcessors();
		awaitMeasured();
		change("PUT", "/api/play", "{\"limits\": {\"threads\": " + (threads + 1) + "}}").expectStatus().isBadRequest()
			.expectBody().jsonPath("$.error").value(error -> assertThat((String) error)
				.contains("bestnode.limits.threads must be at most this machine's " + threads + " threads"));
		change("PUT", "/api/play", "{\"limits\": {\"threads\": 1}, \"autoJoin\": {\"fake\": {\"enabled\": true, "
				+ "\"maxGames\": 0}}}").expectStatus().isBadRequest().expectBody().jsonPath("$.error")
			.value(error -> assertThat((String) error).contains("fake.auto-join.max-games"));
		change("PUT", "/api/play", "{\"autoJoin\": {\"nobody\": {\"enabled\": true}}}").expectStatus().isBadRequest();
		change("PUT", "/api/play", "{\"order\": []}").expectStatus().isBadRequest().expectBody().jsonPath("$.error")
			.value(error -> assertThat((String) error).contains("order must name every configured engine"));
		change("PUT", "/api/play", "{\"autoJoinPick\": \"best\"}").expectStatus().isBadRequest();
		// nothing of the refused saves was kept
		assertThat(settings.current().limits().threads()).isNull();
		assertThat(settings.current().engine("fake").orElseThrow().autoJoin()).isNull();

		change("PUT", "/api/play", "{\"limits\": {\"threads\": 1, \"memoryGb\": 1.5, \"autoJoinPercent\": 25}, "
				+ "\"autoJoinPick\": \"round-robin\", \"order\": [\"fake\"], \"autoJoin\": {\"fake\": "
				+ "{\"enabled\": true, \"variants\": [\"standard\"]}}}")
			.expectStatus().isOk().expectBody()
			.jsonPath("$.limits.memoryGb").isEqualTo(1.5)
			.jsonPath("$.machine.threads").isEqualTo(1)
			.jsonPath("$.machine.autoJoinPick").isEqualTo("round-robin")
			.jsonPath("$.engines[0].autoJoin.enabled").isEqualTo(true);
		awaitMeasured();

		var fake = settings.current().engine("fake").orElseThrow();
		assertThat(settings.measured(fake)).isTrue();
		assertThat(fake.footprint().threads()).as("the fake engine's Threads").isEqualTo(1);
		client.get().uri("/api/settings").exchange().expectStatus().isOk().expectBody()
			.jsonPath("$.engines[0].footprint.state").isEqualTo("measured")
			.jsonPath("$.engines[0].footprint.memoryMb").isNumber()
			.jsonPath("$.measuring").doesNotExist()
			.jsonPath("$.locked").isEqualTo(false);
		change("PUT", "/api/play", "{\"autoJoin\": {\"fake\": {\"enabled\": false}}}").expectStatus().isOk();
		awaitMeasured();
	}

	@Test
	void measuresTheEnginesOneAfterAnotherAndMarksOneThatFails() {
		awaitMeasured();
		var fake = FakeEngines.engine("third");
		String body = "{\"command\": \"" + json(fake.command()) + "\", \"arguments\": ["
				+ String.join(", ", fake.arguments().stream().map(argument -> "\"" + json(argument) + "\"").toList())
				+ "]}";
		String third = change("POST", "/api/engines", body).expectStatus().isCreated().expectBody(JsonNode.class)
			.returnResult().getResponseBody().get("key").asString();
		awaitMeasured();
		String broken = change("POST", "/api/engines", "{\"command\": \"/nonexistent/engine\"}").expectStatus()
			.isCreated().expectBody(JsonNode.class).returnResult().getResponseBody().get("key").asString();
		awaitMeasured();
		String order = "[\"fake\", \"" + third + "\", \"" + broken + "\"]";
		// saving the Play tab measures nothing: the engines keep the footprints of when they were added
		change("PUT", "/api/play", "{\"order\": " + order + "}").expectStatus().isOk();
		awaitMeasured();
		var kept = settings.current().engine(third).orElseThrow().footprint();
		assertThat(kept).isNotNull();
		// not even the engine whose measurement failed: nothing runs after the save
		change("PUT", "/api/play", "{\"order\": " + order + "}").expectStatus().isOk().expectBody()
			.jsonPath("$.measuring").doesNotExist()
			.jsonPath("$.engines[2].footprint.state").isEqualTo("failed");
		assertThat(settings.current().engine(third).orElseThrow().footprint()).isEqualTo(kept);

		Instant saved = Instant.now();
		change("POST", "/api/play/measure", "{}").expectStatus().isAccepted();
		// no connection while the engines are measured: a server would see engines without footprints
		change("POST", "/api/servers/none/connect", "{}").expectStatus().isEqualTo(HttpStatus.CONFLICT)
			.expectBody().jsonPath("$.error").value(error -> assertThat((String) error).contains("measur"));
		change("POST", "/api/play/measure", "{}").expectStatus().isEqualTo(HttpStatus.CONFLICT);
		awaitMeasured();

		var first = settings.current().engine("fake").orElseThrow().footprint();
		var second = settings.current().engine(third).orElseThrow().footprint();
		// measured again on request, one after another, in the Play tab's order
		assertThat(first.measuredAt()).isAfter(saved);
		assertThat(second.measuredAt()).isAfter(first.measuredAt());
		assertThat(settings.current().engine(broken).orElseThrow().footprint()).isNull();
		get("/api/settings").expectStatus().isOk().expectBody()
			.jsonPath("$.engines[1].footprint.state").isEqualTo("measured")
			.jsonPath("$.engines[2].footprint.state").isEqualTo("failed")
			.jsonPath("$.engines[2].footprint.failure").isNotEmpty();
		change("DELETE", "/api/engines/" + broken, null).expectStatus().isOk();
		change("DELETE", "/api/engines/" + third, null).expectStatus().isOk();
	}

	@Test
	void addsReadsAndConfiguresAnEngine() {
		var fake = FakeEngines.engine("second");
		String body = "{\"command\": \"" + json(fake.command()) + "\", \"arguments\": ["
				+ String.join(", ", fake.arguments().stream().map(argument -> "\"" + json(argument) + "\"").toList())
				+ "], \"workingDirectory\": null}";
		JsonNode added = change("POST", "/api/engines", body).expectStatus().isCreated().expectBody(JsonNode.class)
			.returnResult().getResponseBody();
		String second = added.get("key").asString();
		// F23: a key of 8 random characters, shown under the executable's file name until it is read
		assertThat(second).matches("[a-z0-9]{8}");
		JsonNode view = added.get("settings").get("engines").get(1);
		assertThat(view.get("key").asString()).isEqualTo(second);
		assertThat(view.get("enabled").asBoolean()).isTrue();
		assertThat(view.get("displayName").isNull()).isTrue();
		assertThat(view.get("idName").isNull()).isTrue();
		// numbered "(2)" when the first engine, the same executable, has not been read either
		assertThat(view.get("shownName").asString()).startsWith(Path.of(fake.command()).getFileName().toString());
		get("/api/engines/" + second + "/options").expectStatus().isNoContent();
		change("PUT", "/api/engines/" + second + "/options", "{\"options\": {\"Hash\": \"64\"}}").expectStatus()
			.isEqualTo(HttpStatus.CONFLICT);
		// the measurement records the id name too; the fake engine's name carries its process id
		awaitMeasured();

		JsonNode read = change("POST", "/api/engines/" + second + "/options/read", "{}").expectStatus().isOk()
			.expectBody(JsonNode.class).returnResult().getResponseBody();
		assertThat(read.get("idName").asString()).startsWith("FakeEngine ");
		// F23: once read, it is shown under its UCI name, or under the name given to it
		String idName = read.get("idName").asString();
		get("/api/settings").expectStatus().isOk().expectBody()
			.jsonPath("$.engines[1].idName").isEqualTo(idName)
			.jsonPath("$.engines[1].shownName").isEqualTo(idName);
		change("PUT", "/api/engines/" + second, body.replace("{", "{\"displayName\": \" My fake \", ")).expectStatus()
			.isOk().expectBody()
			.jsonPath("$.engines[1].displayName").isEqualTo("My fake")
			.jsonPath("$.engines[1].shownName").isEqualTo("My fake")
			.jsonPath("$.engines[1].idName").isEqualTo(idName);
		assertThat(settings.current().engine(second).orElseThrow().displayName()).isEqualTo("My fake");
		change("PUT", "/api/engines/" + second, body.replace("{", "{\"displayName\": \"" + "x".repeat(41) + "\", "))
			.expectStatus().isBadRequest();
		String firstShown = get("/api/settings").expectBody(JsonNode.class).returnResult().getResponseBody()
			.get("engines").get(0).get("shownName").asString();
		change("PUT", "/api/engines/" + second,
				body.replace("{", "{\"displayName\": \"" + firstShown.toUpperCase(Locale.ROOT) + "\", "))
			.expectStatus().isBadRequest().expectBody().jsonPath("$.error")
			.value(error -> assertThat((String) error).contains("another engine of this client is called"));
		JsonNode threads = option(read, "Threads");
		assertThat(threads.get("type").asString()).isEqualTo("spin");
		assertThat(threads.get("defaultValue").asString()).isEqualTo("1");
		assertThat(threads.get("min").asLong()).isEqualTo(1);
		assertThat(threads.get("max").asLong()).isEqualTo(1024);
		assertThat(option(read, "MultiPV").get("tournament").asBoolean()).isTrue();
		assertThat(option(read, "Clear Hash").get("type").asString()).isEqualTo("button");

		change("PUT", "/api/engines/" + second + "/options",
				"{\"options\": {\"Threads\": \"1\", \"Hash\": \"64\", \"Skill Level\": \"5\"}}").expectStatus().isOk();
		assertThat(settings.current().engine(second).orElseThrow().options())
			.containsExactly(Map.entry("Hash", "64"), Map.entry("Skill Level", "5"));
		change("PUT", "/api/engines/" + second + "/options", "{\"options\": {\"Hash\": \"0\"}}").expectStatus().isBadRequest();
		change("PUT", "/api/engines/" + second + "/options", "{\"options\": {\"MultiPV\": \"3\"}}").expectStatus().isBadRequest()
			.expectBody().jsonPath("$.error").value(error -> assertThat((String) error).contains("set by the tournament"));
		change("PUT", "/api/engines/" + second + "/options", "{\"options\": {\"Nonsense\": \"3\"}}").expectStatus().isBadRequest();

		// F21, F22: auto-join criteria on the Play tab, checked like the settings file
		awaitMeasured();
		change("PUT", "/api/play", "{\"autoJoin\": {\"" + second + "\": {\"enabled\": true, \"variants\": "
				+ "[\"standard\"], \"minSecondsPerSide\": 60, \"maxSecondsPerSide\": 604, \"ponder\": \"off\"}}}")
			.expectStatus().isOk().expectBody()
			.jsonPath("$.engines[1].autoJoin.enabled").isEqualTo(true)
			.jsonPath("$.engines[1].autoJoin.maxSecondsPerSide").isEqualTo(604)
			.jsonPath("$.engines[0].autoJoin.enabled").isEqualTo(false);
		assertThat(settings.current().engine(second).orElseThrow().criteria()).isNotNull();
		awaitMeasured();

		change("POST", "/api/engines/" + second + "/enabled", "{\"enabled\": false}").expectStatus().isOk();
		assertThat(settings.current().engine(second).orElseThrow().enabled()).isFalse();
		change("DELETE", "/api/engines/" + second, null).expectStatus().isOk();
		assertThat(settings.current().engine(second)).isEmpty();
		change("DELETE", "/api/engines/" + second, null).expectStatus().isNotFound();
	}

	@Test
	void reportsAnEngineThatDoesNotStart() {
		String broken = change("POST", "/api/engines", "{\"command\": \"/nonexistent/engine\"}").expectStatus()
			.isCreated().expectBody(JsonNode.class).returnResult().getResponseBody().get("key").asString();
		change("POST", "/api/engines/" + broken + "/options/read", "{}").expectStatus().isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
			.expectBody().jsonPath("$.error").value(error -> assertThat((String) error).contains(broken + " cannot be started"));
		change("DELETE", "/api/engines/" + broken, null).expectStatus().isOk();
	}

	@Test
	void keepsServersAndNeverShowsATokenAgain() {
		change("POST", "/api/servers", "{\"id\": \"home\", \"url\": \"wss://bestnode.example.org/ws/client\", "
				+ "\"name\": \"box\", \"token\": \"" + TOKEN + "\", \"connectTimeout\": \"5s\"}").expectStatus().isCreated()
			.expectBody(String.class).value(body -> assertThat(body).doesNotContain(TOKEN).contains("\"tokenSet\":true"));
		change("PUT", "/api/servers/home", "{\"id\": \"home\", \"url\": \"ws://localhost:8080/ws/client\", "
				+ "\"name\": \"box\", \"connectTimeout\": \"10s\"}").expectStatus().isOk();
		assertThat(settings.current().server("home").orElseThrow().token()).isEqualTo(TOKEN);
		change("PUT", "/api/servers/home", "{\"id\": \"home\", \"url\": \"ws://localhost:8080/ws/client\", "
				+ "\"name\": \"box\", \"clearToken\": true}").expectStatus().isOk();
		assertThat(settings.current().server("home").orElseThrow().token()).isNull();
		change("POST", "/api/servers", "{\"id\": \"bad\", \"url\": \"http://x/ws/client\", \"name\": \"box\"}")
			.expectStatus().isBadRequest();
		change("DELETE", "/api/servers/home", null).expectStatus().isOk();
		change("POST", "/api/servers/home/connect", "{}").expectStatus().isNotFound();
	}

	@Test
	void listsFoldersAndExecutablesWithoutReadingFiles(@org.junit.jupiter.api.io.TempDir Path folder) throws IOException {
		Path program = Files.writeString(folder.resolve("engine"), "secret content");
		program.toFile().setExecutable(true);
		Files.writeString(folder.resolve("notes.txt"), "secret content");
		Files.createDirectory(folder.resolve("nets"));
		Files.writeString(folder.resolve(".hidden"), "x");

		String all = get("/api/files?path=" + folder).expectStatus().isOk().expectBody(String.class).returnResult()
			.getResponseBody();
		assertThat(all).contains("\"nets\"", "\"engine\"", "\"notes.txt\"").doesNotContain(".hidden", "secret content");
		String executables = get("/api/files?executables=true&path=" + folder).expectBody(String.class).returnResult()
			.getResponseBody();
		assertThat(executables).contains("\"nets\"", "\"engine\"").doesNotContain("notes.txt");
		get("/api/files?path=" + folder.resolve("notes.txt")).expectStatus().isBadRequest();
	}

	@Test
	void streamsTheSettingsTheConnectionAndTheLog() {
		List<String> events = client.get().uri("/api/events").exchange()
			.expectStatus().isOk()
			.returnResult(String.class)
			.getResponseBody()
			.take(Duration.ofSeconds(2))
			.collectList()
			.block();
		assertThat(String.join("\n", events)).contains("\"phase\":\"OFFLINE\"", "\"engines\":[", "\"maxThreads\":");
	}

	private WebTestClient.ResponseSpec get(String uri) {
		return client.get().uri(uri).exchange();
	}

	private WebTestClient.ResponseSpec change(String method, String uri, String body) {
		var request = client.method(org.springframework.http.HttpMethod.valueOf(method)).uri(uri)
			.header(HttpHeaders.ORIGIN, base());
		return body == null ? request.exchange() : request.contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
	}

	private String base() {
		return "http://localhost:" + server.port();
	}

	private static JsonNode option(JsonNode read, String name) {
		for (JsonNode option : read.get("options")) {
			if (option.get("name").asString().equals(name)) {
				return option;
			}
		}
		throw new AssertionError("no option " + name);
	}

	private static String json(String text) {
		return text.replace("\\", "\\\\").replace("\"", "\\\"");
	}
}
