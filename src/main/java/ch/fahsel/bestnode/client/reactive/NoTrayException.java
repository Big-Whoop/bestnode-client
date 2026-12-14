package ch.fahsel.bestnode.client.reactive;

/** This desktop shows no tray icon now: no tray, no session bus or no status notifier host (F29). */
final class NoTrayException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	NoTrayException(String reason) {
		super(reason);
	}
}
