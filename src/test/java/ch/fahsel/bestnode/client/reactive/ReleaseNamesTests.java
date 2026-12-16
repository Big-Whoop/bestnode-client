package ch.fahsel.bestnode.client.reactive;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** The packages' folder and launcher are named without a space, so that a command line needs no quotes. */
class ReleaseNamesTests {

	@Test
	void theApplicationNameHasNoSpace() throws IOException {
		String name = Files.readAllLines(Path.of(".github/workflows/release.yml")).stream()
			.map(String::strip)
			.filter(text -> text.startsWith("APP:"))
			.findFirst()
			.orElseThrow()
			.substring("APP:".length())
			.strip();
		assertThat(name).isEqualTo("BestNode-Client").doesNotContainAnyWhitespaces();
	}
}
