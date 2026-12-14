package ch.fahsel.bestnode.client.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.fahsel.bestnode.client.engine.AutoJoinProperties;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.play.LimitsProperties;
import ch.fahsel.bestnode.client.reactive.LocalMachine;
import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;

/** The settings file: written by the UI, read back by the client's own configuration binding. */
class SettingsFileTests {

	private static final EngineProperties.Uci UCI = new EngineProperties.Uci(Duration.ofSeconds(10), Duration.ofSeconds(1),
			Duration.ofSeconds(5));

	private static final String TOKEN = "0123456789abcdef0123456789abcdef";

	@TempDir
	Path folder;

	/** 8 cores, 16 threads, 32 GB. */
	private static final Hardware HARDWARE = new Hardware(8, 16, 32_000);

	private final LocalMachine machine = new LocalMachine();

	@AfterEach
	void close() {
		machine.close();
	}

	@Test
	void aSaveIsReadBackAsTheSameSettings() throws IOException {
		Settings settings = settings();
		Map<String, String> options = new LinkedHashMap<>();
		options.put("Hash", "256");
		options.put("Skill Level", "10");
		options.put("UCI_Elo", "1800");
		options.put("EvalFile", "/opt/nets/big net.nnue");
		options.put("Book", "007");
		var stockfish = new EngineProperties.Engine("stockfish", "/usr/games/stockfish", List.of("--x", "a b"),
				Path.of("/opt/sf"), options, true, 6, new AutoJoinProperties(true, List.of("standard"), 60, 604, null,
						"off", List.of(), null, 2, List.of("peter", "anna")), "Stockfish (ryzen tuned)");
		var komodo = new EngineProperties.Engine("komodo", "/opt/komodo", List.of(), null, Map.of(), false);
		var server = new ServersProperties.Server("homelab", URI.create("wss://bestnode.example.org/ws/client"), "ryzen",
				TOKEN, Duration.ofMillis(2500));
		settings.update(current -> current.withEngine(stockfish).withEngine(komodo).withServer(server)
			.withLimits(new LimitsProperties(3, 4, 2))).block();

		Binder binder = binder(settings.file());
		var engines = binder.bindOrCreate("bestnode", EngineProperties.class);
		var servers = binder.bindOrCreate("bestnode", ServersProperties.class);
		var limits = binder.bindOrCreate("bestnode.limits", LimitsProperties.class);
		assertThat(engines.engines()).containsExactly(stockfish, komodo);
		assertThat(engines.engines().getFirst().options().keySet()).containsExactly("Hash", "Skill Level", "UCI_Elo",
				"EvalFile", "Book");
		assertThat(servers.servers()).containsExactly(server);
		assertThat(limits).isEqualTo(new LimitsProperties(3, 4, 2));
		assertThat(Files.readString(settings.file())).contains("'[Skill Level]': 10").contains("Hash: 256")
			.contains("auto-join:").contains("max-tournaments: 2").contains("display-name: Stockfish (ryzen tuned)");
		assertThat(engines.engines().get(1).autoJoin()).isNull();
	}

	@Test
	void aDisplayNameWrittenByHandIsReadInEitherSpelling() throws IOException {
		Path file = folder.resolve("names.yaml");
		Files.writeString(file, """
				bestnode:
				  engines:
				  - name: stockfish
				    displayName: SF dev
				    command: /usr/games/stockfish
				  - name: k7m2q9xd
				    display-name: Halogen
				    command: /opt/halogen
				  - name: old
				    command: /opt/old
				""");
		var engines = binder(file).bindOrCreate("bestnode", EngineProperties.class).engines();
		assertThat(engines).extracting(EngineProperties.Engine::displayName).containsExactly("SF dev", "Halogen", null);
	}

	@Test
	void autoJoinWrittenByHandIsRead() throws IOException {
		Path file = folder.resolve("by-hand.yaml");
		Files.writeString(file, """
				bestnode:
				  engines:
				  - name: stockfish
				    command: /usr/games/stockfish
				    auto-join:
				      enabled: true
				      variants: [standard]
				      max-seconds-per-side: 604
				      ponder: off
				""");
		var engine = binder(file).bindOrCreate("bestnode", EngineProperties.class).engines().getFirst();
		assertThat(engine.autoJoin())
			.isEqualTo(new AutoJoinProperties(true, List.of("standard"), null, 604, null, "off", null, null, null, null));
	}

	@Test
	void automaticLimitsAreLeftOutOfTheFileAndReadBackAsAutomatic() throws IOException {
		Settings settings = settings();
		settings.update(current -> current.withLimits(LimitsProperties.automatic())).block();

		assertThat(Files.readString(settings.file())).doesNotContain("loaded").doesNotContain("busy");
		assertThat(binder(settings.file()).bindOrCreate("bestnode.limits", LimitsProperties.class))
			.isEqualTo(LimitsProperties.automatic());
		assertThat(settings.limits()).isEqualTo(new ch.fahsel.bestnode.protocol.Limits(5, 4, 8));
	}

	@Test
	void engineSettingsThatSearchWithMoreThreadsThanTheMachineHasAreRefused() throws IOException {
		Settings settings = settings();
		settings.update(current -> current.withLimits(new LimitsProperties(null, 8, 8))).block();
		var wide = new EngineProperties.Engine("sf", "/usr/games/stockfish", List.of(), null, Map.of("Threads", "4"), true,
				6);
		String before = Files.readString(settings.file());

		assertThatThrownBy(() -> settings.update(current -> current.withEngine(wide)).block())
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("up to 24 search threads, but this machine has 16 threads");
		assertThat(Files.readString(settings.file())).isEqualTo(before);
		settings.update(current -> current.withEngine(wide.withOptions(Map.of("Threads", "2")))).block();
		assertThat(settings.current().engines()).hasSize(1);
		assertThatThrownBy(() -> settings.update(current -> current.withEngine(new EngineProperties.Engine("big", "/x",
				List.of(), null, Map.of(), true, 65))).block())
			.hasMessageContaining("bestnode.engines[1].parallel must be 1 to 64");
	}

	@Test
	void theClientDoesNotStartWithMoreSearchThreadsThanTheMachineHas() {
		var wide = new EngineProperties.Engine("sf", "/usr/games/stockfish", List.of(), null, Map.of("Threads", "3"), true);

		assertThatThrownBy(() -> new Settings(new SettingsProperties(folder.resolve("client.yaml")),
				new EngineProperties(List.of(wide), UCI), new LimitsProperties(null, 8, 8), new ServersProperties(List.of()),
				machine, () -> HARDWARE))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageStartingWith("bestnode.engines: up to 24 search threads");
	}

	@Test
	void atStartupBeforeTheCoresAreReadAutomaticBusyCountsHalfTheThreadsAsCores() {
		// 4 cores with 8 threads, cores not read yet: automatic busy 2, so 2 x 4 threads fit the 8 threads
		var four = new EngineProperties.Engine("sf", "/usr/games/stockfish", List.of(), null, Map.of("Threads", "4"), true);
		var settings = new Settings(new SettingsProperties(folder.resolve("client.yaml")),
				new EngineProperties(List.of(four), UCI), LimitsProperties.automatic(), new ServersProperties(List.of()),
				machine, () -> new Hardware(null, 8, 16_000));

		assertThat(settings.current().engines()).containsExactly(four);
	}

	@Test
	void anEngineWithParallelGamesOutOfRangeStopsTheStartNamingTheProperty() throws IOException {
		Path file = folder.resolve("bad.yaml");
		Files.writeString(file, "bestnode:\n  engines:\n    - name: sf\n      command: /usr/games/stockfish\n      parallel: 0\n");

		assertThatThrownBy(() -> binder(file).bindOrCreate("bestnode", EngineProperties.class))
			.hasStackTraceContaining("bestnode.engines[0].parallel must be 1 to 64 or empty: 0");
	}

	@Test
	void theFileIsTheUsersOnly() throws IOException {
		Settings settings = settings();
		settings.update(current -> current.withLimits(new LimitsProperties(null, 2, 1))).block();
		if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
			assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(settings.file()))).isEqualTo("rw-------");
		}
		assertThat(Files.list(folder)).extracting(path -> path.getFileName().toString()).containsExactly("client.yaml");
	}

	@Test
	void aChangeThatBreaksARuleChangesNothing() throws IOException {
		Settings settings = settings();
		var engine = new EngineProperties.Engine("sf", "/usr/games/stockfish", List.of(), null, Map.of(), true);
		settings.update(current -> current.withEngine(engine)).block();
		String before = Files.readString(settings.file());

		assertThatThrownBy(() -> settings.update(current -> current.withEngine(engine)).block())
			.isInstanceOf(SettingsConflictException.class);
		assertThatThrownBy(() -> settings.update(current -> current.withServer(new ServersProperties.Server("s",
				URI.create("http://x/ws/client"), "n", null, Duration.ofSeconds(1)))).block())
			.hasMessageContaining("bestnode.servers[0].url must start with ws:// or wss://");
		assertThatThrownBy(() -> settings.update(current -> current.withLimits(new LimitsProperties(null, 1, 2))).block())
			.hasMessageContaining("bestnode.limits.busy must be at least 1 and at most bestnode.limits.loaded");
		assertThatThrownBy(() -> settings.update(current -> current.withServer(new ServersProperties.Server("s",
				URI.create("ws://x/ws/client"), "n", "short", Duration.ofSeconds(1)))).block())
			.hasMessageContaining("token must have at least 32 characters");
		assertThatThrownBy(() -> settings.update(current -> current.withoutEngine("nope")).block())
			.isInstanceOf(SettingsNotFoundException.class);

		assertThat(Files.readString(settings.file())).isEqualTo(before);
		assertThat(settings.current().engines()).containsExactly(engine);
	}

	private Settings settings() {
		return new Settings(new SettingsProperties(folder.resolve("client.yaml")), new EngineProperties(List.of(), UCI),
				new LimitsProperties(null, 2, 1), new ServersProperties(List.of()), machine, () -> HARDWARE);
	}

	private static Binder binder(Path file) throws IOException {
		var environment = new StandardEnvironment();
		new YamlPropertySourceLoader().load("settings", new FileSystemResource(file))
			.forEach(source -> environment.getPropertySources().addFirst(source));
		return Binder.get(environment);
	}
}
