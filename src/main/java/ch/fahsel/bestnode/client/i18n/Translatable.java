package ch.fahsel.bestnode.client.i18n;

/**
 * An error of the client's own API that carries its text by key (F48), answered in the language of the request.
 */
public interface Translatable {

	/** The text, in no language yet. */
	Text text();
}
