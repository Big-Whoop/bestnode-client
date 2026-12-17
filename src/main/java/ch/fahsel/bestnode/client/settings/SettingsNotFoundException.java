package ch.fahsel.bestnode.client.settings;

import ch.fahsel.bestnode.client.i18n.Text;
import ch.fahsel.bestnode.client.i18n.Translatable;

/** A change names an engine or server that is not configured. */
public class SettingsNotFoundException extends IllegalArgumentException implements Translatable {

	private final transient Text text;

	/** By the key of its text and the placeholders as name, value pairs; the message is the English text (F48). */
	public SettingsNotFoundException(String key, Object... pairs) {
		this(Text.of(key, pairs));
	}

	public SettingsNotFoundException(Text text) {
		super(text.english());
		this.text = text;
	}

	@Override
	public Text text() {
		return text;
	}
}
