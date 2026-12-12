package ch.fahsel.bestnode.client.settings;

/** A change conflicts with the settings or with what the client does: a name in use, the connected server. */
public class SettingsConflictException extends IllegalStateException {

	public SettingsConflictException(String message) {
		super(message);
	}
}
