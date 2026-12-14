package ch.fahsel.bestnode.client.reactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** One file out of a downloaded archive (F25), and nothing else. */
class ArchivesTests {

	@TempDir
	private Path folder;

	@Test
	void takesTheEntryOutOfATarGz() throws Exception {
		Path archive = tar("czf", "a.tar.gz", "stockfish/stockfish-linux", "stockfish/README.md");
		Path target = folder.resolve("out/stockfish");
		Files.createDirectories(target.getParent());
		Archives.extract(archive, Archives.Kind.TAR_GZ, "stockfish/stockfish-linux", target);
		assertThat(Files.readString(target)).isEqualTo("content of stockfish/stockfish-linux");
	}

	@ParameterizedTest
	@ValueSource(strings = { "gnu", "posix", "ustar" })
	void readsAPlainTarAndLongNames(String format) throws Exception {
		String deep = format.equals("ustar") ? "a/" + "b".repeat(60) + "/" + "c".repeat(60) + "/engine"
				: "a/" + "b".repeat(120) + "/" + "c".repeat(90) + "/engine";
		Path archive = tarIn(format, "cf", "a.tar", "first", deep);
		Path target = folder.resolve("engine");
		Archives.extract(archive, Archives.Kind.TAR, deep, target);
		assertThat(Files.readString(target)).isEqualTo("content of " + deep);
	}

	@Test
	void takesTheEntryOutOfAZip() throws Exception {
		Path archive = folder.resolve("a.zip");
		try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
			for (String name : List.of("stockfish/", "stockfish/readme.txt", "stockfish/stockfish.exe")) {
				zip.putNextEntry(new ZipEntry(name));
				if (!name.endsWith("/")) {
					zip.write(("content of " + name).getBytes(StandardCharsets.UTF_8));
				}
				zip.closeEntry();
			}
		}
		Path target = folder.resolve("stockfish.exe");
		Archives.extract(archive, Archives.Kind.ZIP, "stockfish/stockfish.exe", target);
		assertThat(Files.readString(target)).isEqualTo("content of stockfish/stockfish.exe");
	}

	@Test
	void movesADownloadThatIsTheProgram() throws Exception {
		Path download = Files.writeString(folder.resolve("download"), "program");
		Path target = folder.resolve("reckless");
		Archives.extract(download, Archives.Kind.NONE, "reckless-linux-avx2", target);
		assertThat(target).hasContent("program");
		assertThat(download).doesNotExist();
	}

	@Test
	void refusesALink() throws Exception {
		Files.writeString(folder.resolve("real"), "x");
		Files.createSymbolicLink(folder.resolve("engine"), Path.of("real"));
		Path archive = tar("czf", "a.tar.gz", "engine");
		assertThatThrownBy(() -> Archives.extract(archive, Archives.Kind.TAR_GZ, "engine", folder.resolve("out")))
			.isInstanceOf(Archives.ArchiveException.class)
			.hasMessageContaining("is a link");
	}

	@Test
	void failsWhenTheEntryIsMissing() throws Exception {
		Path archive = tar("czf", "a.tar.gz", "other");
		assertThatThrownBy(() -> Archives.extract(archive, Archives.Kind.TAR_GZ, "engine", folder.resolve("out")))
			.isInstanceOf(Archives.ArchiveException.class)
			.hasMessageContaining("has no entry engine");
		assertThat(folder.resolve("out")).doesNotExist();
	}

	@Test
	void refusesUnsafePaths() {
		for (String path : List.of("../engine", "a/../../engine", "/usr/bin/engine", "C:\\engine.exe", "a\\..\\..\\x", "")) {
			assertThatThrownBy(() -> Archives.checkSafe(path)).as(path).isInstanceOf(Archives.ArchiveException.class);
		}
	}

	@Test
	void acceptsSafePaths() throws Exception {
		Archives.checkSafe("stockfish/stockfish-linux-x86-64-universal");
		Archives.checkSafe("engine..exe");
	}

	/** A tar archive of files that hold "content of <name>", made by the system's tar. */
	private Path tar(String mode, String name, String... entries) throws IOException, InterruptedException {
		return tarIn("gnu", mode, name, entries);
	}

	private Path tarIn(String format, String mode, String name, String... entries)
			throws IOException, InterruptedException {
		for (String entry : entries) {
			Path file = folder.resolve(entry);
			if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
				Files.createDirectories(file.getParent());
				Files.writeString(file, "content of " + entry);
			}
		}
		List<String> command = new ArrayList<>(List.of("tar", "--format=" + format, "-" + mode, name));
		command.addAll(List.of(entries));
		Process process = new ProcessBuilder(command).directory(folder.toFile()).inheritIO().start();
		assertThat(process.waitFor()).isZero();
		return folder.resolve(name);
	}
}
