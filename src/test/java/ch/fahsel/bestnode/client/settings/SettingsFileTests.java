package ch.fahsel.bestnode.client.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.fahsel.bestnode.client.engine.AutoJoinProperties;
import ch.fahsel.bestnode.client.engine.CatalogueEntry;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.FootprintProperties;
import ch.fahsel.bestnode.protocol.Limits;
import ch.fahsel.bestnode.protocol.LimitsState;
import ch.fahsel.bestnode.protocol.Lowering;
import ch.fahsel.bestnode.client.play.LimitsProperties;
import ch.fahsel.bestnode.client.reactive.LocalMachine;
import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;
import reactor.core.publisher.Mono;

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
		EngineProperties.Engine unmeasured = new EngineProperties.Engine("stockfish", "/usr/games/stockfish", List.of("--x", "a b"),
				Path.of("/opt/sf"), options, true, new AutoJoinProperties(true, List.of("standard"), 60, 604, null,
						"off", List.of(), null, List.of("peter", "anna")), "Stockfish (ryzen tuned)", null, null);
		var stockfish = unmeasured.withFootprint(new FootprintProperties(2, 290, Instant.parse("2026-12-14T03:00:00Z"),
				false, "1234 bytes, modified 2026-12-01T10:00:00Z", FootprintProperties.setup(unmeasured)));
		var komodo = new EngineProperties.Engine("komodo", "/opt/komodo", List.of(), null, Map.of(), false)
			.withCatalogue("/opt/komodo", new CatalogueEntry("komodo", "15", "avx2", "/opt/komodo-14", "14"));
		var server = new ServersProperties.Server("homelab", URI.create("wss://bestnode.example.org/ws/client"), "ryzen",
				TOKEN, Duration.ofMillis(2500));
		settings.update(current -> current.withEngine(stockfish).withEngine(komodo).withServer(server)
			.withLimits(new LimitsProperties(3, 12, 24.5, 25, "round-robin"))
			.withConnectAtStart("homelab")).block();

		Binder binder = binder(settings.file());
		var engines = binder.bindOrCreate("bestnode", EngineProperties.class);
		var servers = binder.bindOrCreate("bestnode", ServersProperties.class);
		var limits = binder.bindOrCreate("bestnode.limits", LimitsProperties.class);
		var start = binder.bindOrCreate("bestnode", StartProperties.class);
		assertThat(engines.engines()).containsExactly(stockfish, komodo);
		assertThat(engines.engines().getFirst().options().keySet()).containsExactly("Hash", "Skill Level", "UCI_Elo",
				"EvalFile", "Book");
		assertThat(servers.servers()).containsExactly(server);
		assertThat(limits).isEqualTo(new LimitsProperties(3, 12, 24.5, 25, "round-robin"));
		assertThat(start.connectAtStart()).isEqualTo("homelab");
		assertThat(engines.engines().get(1).catalogue())
			.isEqualTo(new CatalogueEntry("komodo", "15", "avx2", "/opt/komodo-14", "14"));
		assertThat(Files.readString(settings.file())).contains("'[Skill Level]': 10").contains("Hash: 256")
			.contains("auto-join:").contains("display-name: Stockfish (ryzen tuned)").contains("memory-mb: 290")
			.contains("auto-join-pick: round-robin");
		assertThat(engines.engines().getFirst().footprint()).isEqualTo(stockfish.footprint());
		assertThat(engines.engines().get(1).autoJoin()).isNull();
	}

	@Test
	void theTrayIconIsWrittenOnlyWhenSwitchedOff() throws IOException {
		Settings settings = settings();
		settings.update(current -> current.withLimits(current.limits())).block();
		assertThat(Files.readString(settings.file())).doesNotContain("tray");
		assertThat(binder(settings.file()).bindOrCreate("bestnode.tray", TrayProperties.class).enabled()).isTrue();

		settings.update(current -> current.withTray(false)).block();
		assertThat(Files.readString(settings.file())).contains("tray:").contains("enabled: false");
		assertThat(binder(settings.file()).bindOrCreate("bestnode.tray", TrayProperties.class).enabled()).isFalse();
		assertThat(settings.current().tray()).isFalse();
	}

	@Test
	void theLanguageIsWrittenOnlyWhenChosen() throws IOException {
		Settings settings = settings();
		settings.update(current -> current.withLimits(current.limits())).block();
		assertThat(Files.readString(settings.file())).doesNotContain("language");

		settings.update(current -> current.withLanguage("de")).block();
		assertThat(binder(settings.file()).bindOrCreate("bestnode", LanguageProperties.class).language()).isEqualTo("de");

		settings.update(current -> current.withLanguage(null)).block();
		assertThat(Files.readString(settings.file())).doesNotContain("language");
	}

	@Test
	void aLanguageWithoutAFileIsRefused() {
		assertThatThrownBy(() -> settings().current().withLanguage("xx"))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessage("bestnode.language names no language file: xx");
	}

	@Test
	void connectAtStartMustNameAServer() {
		assertThatThrownBy(() -> settings().current().withConnectAtStart("nowhere"))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessage("bestnode.connect-at-start names no server: nowhere");
	}

	@Test
	void removingTheServerEndsConnectingAtStart() {
		var server = new ServersProperties.Server("homelab", URI.create("wss://bestnode.example.org/ws/client"), "ryzen",
				null, Duration.ofSeconds(10));
		ClientSettings settings = settings().current().withServer(server).withConnectAtStart("homelab");
		assertThat(settings.withoutServer("homelab").connectAtStart()).isNull();
		var renamed = new ServersProperties.Server("lab", server.url(), "ryzen", null, Duration.ofSeconds(10));
		assertThat(settings.withServer("homelab", renamed).connectAtStart()).isEqualTo("lab");
	}

	@Test
	void theLimitsInForceOnAServerAndAPendingLoweringAreWrittenAndReadBack() throws IOException {
		Settings settings = settings();
		var lowering = new Lowering(new Limits(2, 4096, 50), Lowering.When.AFTER_TOURNAMENTS,
				List.of(new Lowering.Tournament(UUID.randomUUID(), "Cup A")));
		var known = ServerLimitsProperties.none()
			.with(ServerLimitsProperties.ServerLimits.lowering("homelab", new Limits(8, 16384, 25), lowering))
			.with(ServerLimitsProperties.ServerLimits.inForce("dev", new Limits(4, 8192, 50)));
		settings.update(current -> current.withServerLimits(known)).block();

		var read = binder(settings.file()).bindOrCreate("bestnode", ServerLimitsProperties.class);

		assertThat(read).isEqualTo(known);
		assertThat(read.of("homelab").orElseThrow().when()).contains(Lowering.When.AFTER_TOURNAMENTS);
		assertThat(read.of("homelab").orElseThrow().tournaments()).containsExactly("Cup A");
		assertThat(read.of("dev").orElseThrow().when()).isEmpty();
	}

	@Test
	void theLimitsOfARenamedServerMoveWithItAndThoseOfARemovedOneGo() {
		var server = new ServersProperties.Server("homelab", URI.create("wss://bestnode.example.org/ws/client"), "ryzen",
				null, Duration.ofSeconds(10));
		ClientSettings settings = settings().current().withServer(server).withServerLimits(ServerLimitsProperties.none()
			.with(ServerLimitsProperties.ServerLimits.inForce("homelab", new Limits(8, 16384, 25))));
		var renamed = new ServersProperties.Server("lab", server.url(), "ryzen", null, Duration.ofSeconds(10));

		assertThat(settings.withServer("homelab", renamed).serverLimits().of("lab")).isPresent();
		assertThat(settings.withServer("homelab", renamed).serverLimits().of("homelab")).isEmpty();
		assertThat(settings.withoutServer("homelab").serverLimits().serverLimits()).isEmpty();
	}

	@Test
	void limitsLowerThanThoseInForceBeforeAreAnnouncedAsALoweringAfterTheRunningTournaments() {
		Settings settings = settings();
		// 2 threads set; 8 in force when last connected to homelab
		settings.update(current -> current.withServerLimits(ServerLimitsProperties.none()
			.with(ServerLimitsProperties.ServerLimits.inForce("homelab", new Limits(8, 16384, 50))))).block();

		Settings.Announcement homelab = settings.announcement("homelab");
		Settings.Announcement elsewhere = settings.announcement("elsewhere");

		assertThat(homelab.limits().threads()).isEqualTo(8);
		assertThat(homelab.lowering().limits().threads()).isEqualTo(2);
		assertThat(homelab.lowering().when()).isEqualTo(Lowering.When.AFTER_TOURNAMENTS);
		assertThat(elsewhere.limits().threads()).isEqualTo(2);
		assertThat(elsewhere.lowering()).isNull();
	}

	@Test
	void theGuardUsesTheLimitsInForceWhileConnectedAndThoseSetOffline() {
		Settings settings = settings();
		var before = new Limits(8, 16384, 50, Limits.AutoJoinPick.FIRST);
		settings.connected("homelab", new Settings.Announcement(before, new Lowering(settings.configuredLimits(),
				Lowering.When.AFTER_TOURNAMENTS)), true).block();
		assertThat(settings.limits()).isEqualTo(before);
		assertThat(settings.current().serverLimits().of("homelab")).as("a pending lowering keeps what was remembered")
			.isEmpty();

		settings.inForce("homelab", new LimitsState(null, settings.configuredLimits(), null)).block();
		assertThat(settings.limits()).isEqualTo(settings.configuredLimits());
		assertThat(settings.current().serverLimits().of("homelab").orElseThrow().threads()).isEqualTo(2);

		settings.disconnected("homelab");
		assertThat(settings.inForce()).isEmpty();
	}

	@Test
	void theGuardAdmitsWhatARaiseAsksForBeforeTheServerAnswersAndTheLimitsBeforeALoweringAfterTheGames() {
		Settings settings = settings();
		Limits two = settings.configuredLimits();
		settings.connected("homelab", new Settings.Announcement(two, null), true).block();
		var raised = new Limits(6, two.memoryMb(), two.autoJoinPercent(), two.autoJoinPick());
		assertThat(settings.asking(raised, Mono.fromSupplier(() -> settings.limits().threads())).block()).isEqualTo(6);
		assertThat(settings.limits().threads()).isEqualTo(2);

		// after the running games: 8 before, 2 in force; the running games may still come back
		var before = new Limits(8, 16384, 50, Limits.AutoJoinPick.FIRST);
		settings.update(current -> current.withServerLimits(ServerLimitsProperties.none()
			.with(ServerLimitsProperties.ServerLimits.lowering("homelab", before, new Lowering(two, Lowering.When.AFTER_GAMES)))))
			.block();
		settings.inForce("homelab", new LimitsState(null, two, new Lowering(two, Lowering.When.AFTER_GAMES))).block();
		assertThat(settings.limits().threads()).isEqualTo(8);
	}

	@Test
	void limitsSetAgainOfflineTurnALoweringAfterTheGamesIntoOneAfterTheTournaments() {
		var lowering = new Lowering(new Limits(2, 4096, 50), Lowering.When.AFTER_GAMES);
		ClientSettings settings = settings().current().withServerLimits(ServerLimitsProperties.none()
			.with(ServerLimitsProperties.ServerLimits.lowering("homelab", new Limits(8, 16384, 50), lowering)));

		assertThat(settings.withLimitsSetOffline(settings.limits()).serverLimits().of("homelab").orElseThrow().lowering())
			.isEqualTo("after-games");
		assertThat(settings.withLimitsSetOffline(new LimitsProperties(null, 1, null, null, null)).serverLimits()
			.of("homelab").orElseThrow().lowering()).isEqualTo("after-tournaments");
	}

	@Test
	void settableLimitsStayAutomaticWhereTheAutomaticValueIsTheSame() {
		Settings settings = settings();
		LimitsProperties settable = settings.settable(new Limits(8, 16794, 50));
		// 8 physical cores and 50 % are automatic; 16794 MB is 16.4 GB
		assertThat(settable.threads()).isNull();
		assertThat(settable.memoryGb()).isEqualTo(16.4);
		assertThat(settable.autoJoinPercent()).isNull();
		assertThat(settable.limits(8, 32_000).memoryMb()).isEqualTo(16794);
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
				      move-time: false
				""");
		var engine = binder(file).bindOrCreate("bestnode", EngineProperties.class).engines().getFirst();
		assertThat(engine.autoJoin())
			.isEqualTo(new AutoJoinProperties(true, List.of("standard"), null, 604, null, "off", null, null, null, false));
	}

	@Test
	void automaticLimitsAreLeftOutOfTheFileAndReadBackAsAutomatic() throws IOException {
		Settings settings = settings();
		settings.update(current -> current.withLimits(LimitsProperties.automatic())).block();

		assertThat(Files.readString(settings.file())).doesNotContain("threads").doesNotContain("memory-gb");
		assertThat(binder(settings.file()).bindOrCreate("bestnode.limits", LimitsProperties.class))
			.isEqualTo(LimitsProperties.automatic());
		// the 8 cores, 75 % of 32,000 MB rounded down to whole GB, half of both for auto-join
		assertThat(settings.limits()).isEqualTo(new Limits(8, 23 * 1024, 50, Limits.AutoJoinPick.FIRST));
	}

	@Test
	void limitsBeyondTheMachineAreRefusedOnSave() throws IOException {
		Settings settings = settings();
		settings.update(current -> current.withLimits(LimitsProperties.automatic())).block();
		String before = Files.readString(settings.file());

		assertThatThrownBy(
				() -> settings.update(current -> current.withLimits(new LimitsProperties(null, 17, null, null, null))).block())
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("bestnode.limits.threads must be at most this machine's 16 threads");
		assertThat(Files.readString(settings.file())).isEqualTo(before);
	}

	@Test
	void theClientDoesNotStartWithLimitsBeyondTheMachine() {
		assertThatThrownBy(() -> new Settings(new SettingsProperties(folder.resolve("client.yaml")),
				new EngineProperties(List.of(), UCI), new LimitsProperties(null, null, 40.0, null, null),
				new ServersProperties(List.of()), new StartProperties(null, false), new TrayProperties(true), ServerLimitsProperties.none(), new LanguageProperties(null), machine, () -> HARDWARE, new StandardEnvironment()))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageStartingWith("bestnode.limits.memory-gb must be at most this machine's 31.3 GB");
	}

	@Test
	void theLimitsAndParallelGamesOfBeforeTheHardLimitsAreIgnored() throws IOException {
		Path file = folder.resolve("old.yaml");
		Files.writeString(file, """
				bestnode:
				  limits:
				    loaded: 5
				    busy: 4
				  engines:
				  - name: sf
				    command: /usr/games/stockfish
				    parallel: 3
				    auto-join:
				      enabled: true
				      max-tournaments: 2
				""");
		Binder binder = binder(file);

		assertThat(binder.bindOrCreate("bestnode.limits", LimitsProperties.class)).isEqualTo(LimitsProperties.automatic());
		assertThat(binder.bindOrCreate("bestnode", EngineProperties.class).engines().getFirst().autoJoin().enabled())
			.isTrue();
	}

	@Test
	void aFootprintIsStaleOnceTheEngineOrItsFileChanged() {
		var engine = new EngineProperties.Engine("sf", "/usr/games/stockfish", List.of("--x"), null,
				Map.of("Threads", "2"), true);
		var footprint = new FootprintProperties(2, 300, Instant.EPOCH, false, "10 bytes", FootprintProperties.setup(engine));

		assertThat(footprint.currentFor(engine, "10 bytes")).isTrue();
		// options written in another order are the same setup
		assertThat(footprint.currentFor(engine.withOptions(Map.of("Threads", "2")), "10 bytes")).isTrue();
		assertThat(footprint.currentFor(engine.withOptions(Map.of("Threads", "3")), "10 bytes")).isFalse();
		assertThat(footprint.currentFor(engine, "11 bytes")).isFalse();
		assertThat(footprint.currentFor(new EngineProperties.Engine("sf", "/usr/games/stockfish", List.of(), null,
				Map.of("Threads", "2"), true), "10 bytes")).isFalse();
	}

	@Test
	void theFileIsTheUsersOnly() throws IOException {
		Settings settings = settings();
		settings.update(current -> current.withLimits(new LimitsProperties(null, 2, null, null, null))).block();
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
		assertThatThrownBy(
				() -> settings.update(current -> current.withLimits(new LimitsProperties(null, 32, null, null, null))).block())
			.hasMessageContaining("bestnode.limits.threads must be at most this machine's 16 threads");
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
				new LimitsProperties(null, 2, null, null, null), new ServersProperties(List.of()), new StartProperties(null, false), new TrayProperties(true), ServerLimitsProperties.none(), new LanguageProperties(null), machine, () -> HARDWARE,
				new StandardEnvironment());
	}

	private static Binder binder(Path file) throws IOException {
		var environment = new StandardEnvironment();
		new YamlPropertySourceLoader().load("settings", new FileSystemResource(file))
			.forEach(source -> environment.getPropertySources().addFirst(source));
		return Binder.get(environment);
	}
}
