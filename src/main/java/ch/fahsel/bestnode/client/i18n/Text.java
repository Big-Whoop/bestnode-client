package ch.fahsel.bestnode.client.i18n;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A text of the client's own, by key and placeholders (F48), turned into words in the language of whoever reads it.
 *
 * @param key a {@code client.*} key of the language files
 * @param params the placeholders' values by name; a value that is a text itself, or a list of them, is put in the
 *        same language
 */
public record Text(String key, Map<String, Object> params) {

	public Text {
		if (!Messages.BUNDLED.hasKey(key)) {
			throw new IllegalArgumentException("no text has the key " + key);
		}
		params = Collections.unmodifiableMap(new LinkedHashMap<>(params));
	}

	/**
	 * A text with its placeholders as name, value pairs: {@code Text.of("client.x", "max", 80)}.
	 */
	public static Text of(String key, Object... pairs) {
		if (pairs.length % 2 != 0) {
			throw new IllegalArgumentException("placeholders come in name, value pairs");
		}
		var params = new LinkedHashMap<String, Object>();
		for (int i = 0; i < pairs.length; i += 2) {
			params.put((String) pairs[i], pairs[i + 1]);
		}
		return new Text(key, params);
	}

	/** The text in a language. */
	public String in(String language) {
		var shown = new LinkedHashMap<String, Object>();
		params.forEach((name, value) -> shown.put(name, shown(value, language)));
		return Messages.BUNDLED.text(language, key, shown);
	}

	/** A value as a placeholder shows it: a text in the language, a list of them joined by semicolons. */
	private static Object shown(Object value, String language) {
		if (value instanceof Text text) {
			return text.in(language);
		}
		if (value instanceof List<?> list) {
			return String.join("; ", list.stream().map(each -> String.valueOf(shown(each, language))).toList());
		}
		return value;
	}

	/** The text in English, for logs and as the fallback. */
	public String english() {
		return in(Messages.ENGLISH);
	}
}
