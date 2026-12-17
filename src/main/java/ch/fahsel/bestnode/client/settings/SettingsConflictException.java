package ch.fahsel.bestnode.client.settings;

import ch.fahsel.bestnode.client.i18n.Text;
import ch.fahsel.bestnode.client.i18n.Translatable;

/** A change conflicts with the settings or with what the client does: a name in use, the connected server. */
public class SettingsConflictException extends IllegalStateException implements Translatable {

	private final transient Text text;

	/** By the key of its text and the placeholders as name, value pairs; the message is the English text (F48). */
	public SettingsConflictException(String key, Object... pairs) {
		this(Text.of(key, pairs));
	}

	public SettingsConflictException(Text text) {
		super(text.english());
		this.text = text;
	}

	@Override
	public Text text() {
		return text;
	}
}
