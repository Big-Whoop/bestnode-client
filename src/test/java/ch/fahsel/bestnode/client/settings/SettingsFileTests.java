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
				Path.of("/opt/sf"), options, true, new AutoJoinProperties(true, List.of("standard"), 60, 604, null, "off",
						List.of(), null, 2, List.of("peter", "anna")));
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
			.contains("auto-join:").contains("max-tournaments: 2");
		assertThat(engines.engines().get(1).autoJoin()).isNull();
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
				new LimitsProperties(null, 2, 1), new ServersProperties(List.of()), machine);
	}

	private static Binder binder(Path file) throws IOException {
		var environment = new StandardEnvironment();
		new YamlPropertySourceLoader().load("settings", new FileSystemResource(file))
			.forEach(source -> environment.getPropertySources().addFirst(source));
		return Binder.get(environment);
	}
}
