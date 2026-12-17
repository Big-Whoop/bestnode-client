package ch.fahsel.bestnode.client.link;

import ch.fahsel.bestnode.client.i18n.Text;
import ch.fahsel.bestnode.client.i18n.Translatable;

/**
 * The limits cannot be changed while connected (F44): the client is not connected, the server speaks a protocol
 * before 0.17, or it did not answer in time.
 */
public class LimitsUnavailableException extends IllegalStateException implements Translatable {

	private final transient Text text;

	/** By the key of its text and the placeholders as name, value pairs; the message is the English text (F48). */
	public LimitsUnavailableException(String key, Object... pairs) {
		this(Text.of(key, pairs));
	}

	public LimitsUnavailableException(Text text) {
		super(text.english());
		this.text = text;
	}

	@Override
	public Text text() {
		return text;
	}
}
