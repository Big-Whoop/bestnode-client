package ch.fahsel.bestnode.client.settings;

import ch.fahsel.bestnode.client.i18n.Text;
import ch.fahsel.bestnode.client.i18n.Translatable;

/** A value the web UI sent that the client does not take, said in the words of the language files (F48). */
public class InvalidInputException extends IllegalArgumentException implements Translatable {

	private final transient Text text;

	/** By the key of its text and the placeholders as name, value pairs; the message is the English text (F48). */
	public InvalidInputException(String key, Object... pairs) {
		this(Text.of(key, pairs));
	}

	public InvalidInputException(Text text) {
		super(text.english());
		this.text = text;
	}

	@Override
	public Text text() {
		return text;
	}
}
