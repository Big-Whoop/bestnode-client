package ch.fahsel.bestnode.client.i18n;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.fahsel.bestnode.client.link.ConnectionState;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

/** The client's own texts by key (F48): the files, the choice of language, placeholders and the keys the code uses. */
class MessagesTests {

	private static final Pattern KEY = Pattern.compile("\"(client\\.[A-Za-z0-9.]*[A-Za-z0-9])\"");

	@Test
	void theLanguagesAreTheFilesThatExist() {
		assertThat(Messages.BUNDLED.languages()).contains("en", "de");
		assertThat(Messages.BUNDLED.has("fr")).isFalse();
	}

	@Test
	void aNewFileIsANewLanguageWithNothingElseChanged() {
		var messages = new Messages(Map.of("en", Map.of("client.x", "hello {name}"), "xx", Map.of("client.x", "salü {name}")));

		assertThat(messages.languages()).containsExactly("en", "xx");
		assertThat(messages.choose(null, List.of(Locale.forLanguageTag("xx-CH"), Locale.ENGLISH))).isEqualTo("xx");
		assertThat(messages.text("xx", "client.x", Map.of("name", "Peter"))).isEqualTo("salü Peter");
	}

	@Test
	void theSettingComesFirstThenTheBrowserOrSystemThenEnglish() {
		List<Locale> german = List.of(Locale.forLanguageTag("de-CH"), Locale.ENGLISH);

		assertThat(Messages.BUNDLED.choose("en", german)).isEqualTo("en");
		assertThat(Messages.BUNDLED.choose(null, german)).isEqualTo("de");
		assertThat(Messages.BUNDLED.choose("fr", List.of(Locale.FRENCH))).isEqualTo("en");
		assertThat(Messages.BUNDLED.choose(null, List.of())).isEqualTo("en");
	}

	@Test
	void aRequestIsAnsweredInTheFirstOfItsLanguagesThatHasAFile() {
		var headers = new HttpHeaders();
		headers.set(HttpHeaders.ACCEPT_LANGUAGE, "fr-CH, de;q=0.8, en;q=0.5");
		assertThat(Messages.BUNDLED.of(headers)).isEqualTo("de");

		headers.set(HttpHeaders.ACCEPT_LANGUAGE, "not a language list;;");
		assertThat(Messages.BUNDLED.of(headers)).isEqualTo("en");
		assertThat(Messages.BUNDLED.of(new HttpHeaders())).isEqualTo("en");
	}

	@Test
	void aKeyALanguageLacksFallsBackToEnglish() {
		var messages = new Messages(Map.of("en", Map.of("client.x", "hello", "client.y", "bye"), "xx", Map.of("client.x", "salü")));

		assertThat(messages.text("xx", "client.y", Map.of())).isEqualTo("bye");
		assertThatThrownBy(() -> messages.text("xx", "client.z", Map.of())).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void placeholdersAreFilledAndTextsInThemPutInTheSameLanguage() {
		Text inner = Text.of("client.tray.theServer");
		Text text = Text.of("client.tray.connectTo", "host", inner);

		assertThat(text.english()).isEqualTo("Connect to the server");
		assertThat(text.in("de")).isEqualTo("Mit dem Server verbinden");
	}

	@Test
	void aTextIsOnlyBuiltFromAKeyOfTheFiles() {
		assertThatThrownBy(() -> Text.of("no engine named x")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> Text.of("client.noEngine", "odd")).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void everyKeyTheCodeNamesIsInEnglish() throws IOException {
		var named = new TreeSet<String>();
		try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
			for (Path file : files.filter(each -> each.toString().endsWith(".java")).toList()) {
				// the examples in comments are no keys
				String source = Files.readString(file).replaceAll("(?m)^\\s*\\*.*$", "");
				Matcher key = KEY.matcher(source);
				while (key.find()) {
					named.add(key.group(1));
				}
			}
		}
		// the tray names its texts by the phase of the connection
		for (ConnectionState.Phase each : ConnectionState.Phase.values()) {
			String phase = each.name().toLowerCase(Locale.ROOT);
			named.add("client.tray.status." + phase);
			named.add("client.tray.tooltip." + phase);
		}

		assertThat(named).hasSizeGreaterThan(60);
		assertThat(named.stream().filter(key -> !Messages.BUNDLED.hasKey(key)).toList()).isEmpty();
	}
}
