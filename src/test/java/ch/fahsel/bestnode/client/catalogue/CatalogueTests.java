package ch.fahsel.bestnode.client.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.fahsel.bestnode.client.reactive.LocalMachine;
import ch.fahsel.bestnode.client.settings.Processor;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The catalogue in the jar (F25, server ADR 0039) keeps its rules, and each machine gets the build it should. The pull
 * request that changes the catalogue downloads every build and checks its SHA-256 and size; this test checks what can
 * be checked without the network.
 */
class CatalogueTests {

	private static final CatalogueProperties PROPERTIES = new CatalogueProperties(
			List.of("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com"),
			java.nio.file.Path.of("engines"), java.time.Duration.ofMinutes(5), "catalogue/engines.yaml");

	private static List<CatalogueEngine> engines;

	@BeforeAll
	static void read() throws IOException {
		try (InputStream in = CatalogueTests.class.getResourceAsStream("/catalogue/engines.yaml")) {
			engines = ShippedCatalogue.parse(in.readAllBytes());
		}
	}

	@Test
	void offersTheFourEnginesStockfishAndRecklessRecommended() {
		assertThat(engines).extracting(CatalogueEngine::id)
			.containsExactly("stockfish", "reckless", "plentychess", "viridithas");
		assertThat(engines).filteredOn(CatalogueEngine::recommended)
			.extracting(CatalogueEngine::id)
			.containsExactly("stockfish", "reckless");
	}

	@Test
	void everyBuildIsPinnedOnTheProjectsOwnReleasePage() {
		try (LocalMachine machine = new LocalMachine()) {
			Downloads downloads = new Downloads(machine, PROPERTIES);
			everyBuildIsPinnedOnTheProjectsOwnReleasePage(downloads);
		}
	}

	private void everyBuildIsPinnedOnTheProjectsOwnReleasePage(Downloads downloads) {
		for (CatalogueEngine engine : engines) {
			assertThat(engine.licence()).as(engine.id()).isIn("GPL-3.0-only", "AGPL-3.0-only", "MIT");
			assertThat(engine.options()).as(engine.id()).containsKeys("Threads", "Hash");
			String release = engine.source().getPath().replaceFirst("/tree/.*", "/releases/download/");
			for (CatalogueEngine.Build build : engine.builds()) {
				assertThat(build.url().getScheme()).isEqualTo("https");
				assertThat(downloads.allowed(build.url())).as(build.url().toString()).isTrue();
				assertThat(build.url().getPath()).as(engine.id()).startsWith(release).doesNotContain("latest");
				assertThat(build.sha256()).hasSize(64);
				assertThat(build.size()).isGreaterThan(1_000_000);
			}
		}
	}

	@Test
	void everyEngineRunsOnWindowsAndLinuxX86() {
		for (CatalogueEngine engine : engines) {
			for (Processor.Os os : List.of(Processor.Os.LINUX, Processor.Os.WINDOWS)) {
				assertThat(engine.fitting(processor(os, Processor.Arch.X86_64, Processor.X86_64_V3))).as(engine.id() + os)
					.isNotEmpty();
			}
		}
	}

	@Test
	void picksTheBestBuildForEachProcessor() {
		Processor zen4 = processor(Processor.Os.LINUX, Processor.Arch.X86_64, Processor.X86_64_V2, Processor.X86_64_V3,
				Processor.X86_64_V4, Processor.AVX512_VNNI, Processor.AVX512_VBMI2);
		assertThat(first(zen4)).containsExactly(entry("stockfish", "universal"), entry("reckless", "avx512"),
				entry("plentychess", "avx512vbmi2"), entry("viridithas", "x86-64-v4"));
		Processor zen2 = processor(Processor.Os.WINDOWS, Processor.Arch.X86_64, Processor.X86_64_V2,
				Processor.X86_64_V3, Processor.SLOW_PEXT);
		assertThat(first(zen2)).containsExactly(entry("stockfish", "universal"), entry("reckless", "avx2"),
				entry("plentychess", "avx2"), entry("viridithas", "x86-64-v3"));
		Processor haswell = processor(Processor.Os.LINUX, Processor.Arch.X86_64, Processor.X86_64_V2,
				Processor.X86_64_V3);
		assertThat(first(haswell)).contains(entry("plentychess", "bmi2"));
		Processor old = processor(Processor.Os.LINUX, Processor.Arch.X86_64, Processor.X86_64_V2);
		assertThat(first(old)).containsExactly(entry("stockfish", "universal"), entry("reckless", "generic"),
				entry("plentychess", "ssse3"));
		Processor mac = processor(Processor.Os.MACOS, Processor.Arch.ARM64, Processor.ARM64,
				Processor.ARM64_DOTPROD);
		assertThat(first(mac)).containsExactly(entry("stockfish", "universal"), entry("reckless", "macos"),
				entry("plentychess", "neon"), entry("viridithas", "aarch64"));
	}

	@Test
	void fallsBackToTheMoreGeneralBuilds() {
		Processor zen4 = processor(Processor.Os.LINUX, Processor.Arch.X86_64, Processor.X86_64_V2, Processor.X86_64_V3,
				Processor.X86_64_V4, Processor.AVX512_VBMI2);
		CatalogueEngine plenty = engines.stream().filter(engine -> engine.id().equals("plentychess")).findFirst()
			.orElseThrow();
		assertThat(plenty.fitting(zen4)).extracting(CatalogueEngine.Build::name)
			.containsExactly("avx512vbmi2", "avx512", "bmi2", "avx2", "ssse3", "generic");
	}

	@Test
	void refusesABrokenCatalogue() {
		assertThatThrownBy(() -> ShippedCatalogue.parse("catalogue: 2\nengines: []\n".getBytes(StandardCharsets.UTF_8)))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("format 2");
		String plainHttp = """
				catalogue: 1
				engines:
				  - id: x
				    name: X
				    version: "1"
				    licence: MIT
				    licence-url: https://example.org/LICENSE
				    source: https://example.org/x
				    id-name: X
				    builds:
				      - { name: a, os: [linux], arch: [x86-64], archive: none, url: http://example.org/x,
				          sha256: 0000000000000000000000000000000000000000000000000000000000000000, size: 1,
				          executable: x }
				""";
		assertThatThrownBy(() -> ShippedCatalogue.parse(plainHttp.getBytes(StandardCharsets.UTF_8)))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("HTTPS");
	}

	@Test
	void plentyChessOnLinuxNeedsLibnumaAndALibraryIsAFileName() {
		assertThat(engines.stream().filter(engine -> engine.id().equals("plentychess")).flatMap(engine -> engine.builds().stream())
			.filter(build -> build.os().contains("linux") && build.arch().contains("x86-64")))
			.isNotEmpty()
			.allSatisfy(build -> assertThat(build.libraries()).containsExactly("libnuma.so.1"));
		String path = """
				catalogue: 1
				engines:
				  - id: x
				    name: X
				    version: "1"
				    licence: MIT
				    licence-url: https://example.org/LICENSE
				    source: https://example.org/x
				    id-name: X
				    builds:
				      - { name: a, os: [linux], arch: [x86-64], libraries: [/tmp/libx.so], archive: none,
				          url: https://example.org/x,
				          sha256: 0000000000000000000000000000000000000000000000000000000000000000, size: 1,
				          executable: x }
				""";
		assertThatThrownBy(() -> ShippedCatalogue.parse(path.getBytes(StandardCharsets.UTF_8)))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("library");
	}

	private static Map<String, String> first(Processor processor) {
		return engines.stream()
			.filter(engine -> !engine.fitting(processor).isEmpty())
			.collect(Collectors.toMap(CatalogueEngine::id, engine -> engine.fitting(processor).getFirst().name(),
					(a, b) -> a, java.util.LinkedHashMap::new));
	}

	private static Map.Entry<String, String> entry(String id, String build) {
		return Map.entry(id, build);
	}

	private static Processor processor(Processor.Os os, Processor.Arch arch, String... features) {
		return new Processor("test", os, arch, Set.of(features));
	}
}
