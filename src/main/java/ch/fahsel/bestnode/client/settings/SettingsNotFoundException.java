package ch.fahsel.bestnode.client.settings;

/** A change names an engine or server that is not configured. */
public class SettingsNotFoundException extends IllegalArgumentException {

	public SettingsNotFoundException(String message) {
		super(message);
	}
}
