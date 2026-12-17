package ch.fahsel.bestnode.client.i18n;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The client's own texts in every language (F48): one file per language, {@code i18n/<language>.json} on the
 * classpath, the same files its web UI uses. Nothing lists the languages: the files that exist are the languages.
 * English is the source and the fallback for a key a language lacks.
 */
public final class Messages {

	/** The language every other one falls back to. */
	public static final String ENGLISH = "en";

	/** The files in this client's classpath. */
	public static final Messages BUNDLED = fromClasspath();

	private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\w+)\\}");

	/** language subtag → key → text; only the texts that are strings, as the Java side's own keys are */
	private final Map<String, Map<String, String>> languages;

	Messages(Map<String, Map<String, String>> languages) {
		if (!languages.containsKey(ENGLISH)) {
			throw new IllegalArgumentException("i18n/en.json is missing");
		}
		this.languages = Collections.unmodifiableMap(new TreeMap<>(languages));
	}

	/** Reads every {@code i18n/*.json} of the classpath. */
	static Messages fromClasspath() {
		try {
			Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath*:i18n/*.json");
			var languages = new TreeMap<String, Map<String, String>>();
			JsonMapper json = JsonMapper.builder().build();
			for (Resource file : files) {
				String name = file.getFilename();
				if (name == null || !name.matches("[a-z]{2,3}\\.json")) {
					continue;
				}
				try (var in = file.getInputStream()) {
					languages.put(name.substring(0, name.indexOf('.')), texts(json.readTree(in)));
				}
			}
			return new Messages(languages);
		}
		catch (IOException e) {
			throw new UncheckedIOException("the language files cannot be read", e);
		}
	}

	static Map<String, String> texts(JsonNode file) {
		var texts = new TreeMap<String, String>();
		for (Map.Entry<String, JsonNode> entry : file.properties()) {
			if (entry.getValue().isString()) {
				texts.put(entry.getKey(), entry.getValue().stringValue());
			}
		}
		return texts;
	}

	/** The languages there are files for, by subtag. */
	public List<String> languages() {
		return List.copyOf(languages.keySet());
	}

	/** Whether there is a file for this language. */
	public boolean has(String language) {
		return language != null && languages.containsKey(language);
	}

	/** Whether the English file has this key. */
	public boolean hasKey(String key) {
		return languages.get(ENGLISH).containsKey(key);
	}

	/**
	 * The language to use: the setting if there is a file for it, else the first of the languages that has a file,
	 * else English.
	 *
	 * @param setting the client's setting, or {@code null} for Automatic
	 * @param accepted the browser's or the system's languages, best first
	 */
	public String choose(String setting, List<Locale> accepted) {
		if (has(setting)) {
			return setting;
		}
		for (Locale locale : accepted) {
			if (has(locale.getLanguage())) {
				return locale.getLanguage();
			}
		}
		return ENGLISH;
	}

	/**
	 * The language of a request of the web UI: the first of its {@code Accept-Language} that has a file, else
	 * English.
	 */
	public String of(HttpHeaders headers) {
		try {
			return choose(null, headers.getAcceptLanguageAsLocales());
		}
		catch (IllegalArgumentException malformed) {
			return ENGLISH;
		}
	}

	/** The text of a key in a language, its placeholders filled; English where the language lacks it. */
	public String text(String language, String key, Map<String, ?> params) {
		String text = languages.getOrDefault(language, Map.of()).get(key);
		if (text == null) {
			text = languages.get(ENGLISH).get(key);
		}
		if (text == null) {
			throw new IllegalArgumentException("no text has the key " + key);
		}
		Matcher placeholder = PLACEHOLDER.matcher(text);
		return placeholder.replaceAll(match -> {
			Object value = params.get(match.group(1));
			return Matcher.quoteReplacement(value == null ? match.group() : String.valueOf(value));
		});
	}
}
