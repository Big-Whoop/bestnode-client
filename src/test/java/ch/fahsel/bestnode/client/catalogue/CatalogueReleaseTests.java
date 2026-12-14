package ch.fahsel.bestnode.client.catalogue;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.client.reactive.LocalMachine;
import ch.fahsel.bestnode.client.settings.Processor;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Acceptance criterion 14 of F25: every Linux build of this machine's architecture is downloaded from its project's
 * release page and checked against its SHA-256 and size, and each one this processor runs answers {@code uci} with
 * its {@code id-name}. It needs the network and minutes, so it runs on the release workflow and when the catalogue
 * changes ({@code ./gradlew catalogueCheck}), not in {@code build}.
 */
@Tag("catalogue-release")
class CatalogueReleaseTests {

	@TempDir
	Path folder;

	@Test
	void everyLinuxBuildDownloadsAndAnswersUci() throws IOException, InterruptedException {
		List<CatalogueEngine> engines;
		try (InputStream in = CatalogueReleaseTests.class.getResourceAsStream("/catalogue/engines.yaml")) {
			engines = ShippedCatalogue.parse(in.readAllBytes());
		}
		Processor here = Processor.ofThisSystem();
		CatalogueProperties properties = new CatalogueProperties(
				List.of("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com"), folder,
				Duration.ofMinutes(5), "catalogue/engines.yaml");
		try (LocalMachine machine = new LocalMachine()) {
			Downloads downloads = new Downloads(machine, properties);
			int ran = 0;
			for (CatalogueEngine engine : engines) {
				for (CatalogueEngine.Build build : engine.builds()) {
					if (!build.os().contains("linux") || !build.arch().contains(here.arch().label())) {
						continue;
					}
					Path archive = folder.resolve(engine.id() + "-" + build.name() + ".download");
					downloads.download(build, archive, bytes -> {
					}).block(Duration.ofMinutes(5));
					Path program = folder.resolve(engine.id()).resolve(build.name()).resolve(build.fileName());
					machine.unpack(archive, build.archiveKind(), build.executable(), program).block(Duration.ofMinutes(1));
					assertThat(program).as(engine.id() + " " + build.name()).isExecutable();
					if (build.fits(here)) {
						assertThat(idName(program)).as(engine.id() + " " + build.name()).startsWith(engine.idName());
						ran++;
					}
					Files.delete(program);
				}
			}
			assertThat(ran).as("builds this processor ran").isPositive();
		}
	}

	private static String idName(Path program) throws IOException, InterruptedException {
		// the output goes to a file, so a build that never answers is ended by the time limit instead of a read
		Path output = Files.createTempFile(program.getParent(), "uci", ".txt");
		Process process = new ProcessBuilder(program.toString()).redirectErrorStream(true)
			.redirectOutput(output.toFile())
			.start();
		try (OutputStream in = process.getOutputStream()) {
			in.write("uci\nquit\n".getBytes(StandardCharsets.UTF_8));
		}
		if (!process.waitFor(30, TimeUnit.SECONDS)) {
			process.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
		}
		String name = "";
		for (String line : Files.readAllLines(output, StandardCharsets.UTF_8)) {
			if (line.startsWith("id name ")) {
				name = line.substring("id name ".length());
			}
			if (line.equals("uciok")) {
				break;
			}
		}
		Files.delete(output);
		return name;
	}
}
