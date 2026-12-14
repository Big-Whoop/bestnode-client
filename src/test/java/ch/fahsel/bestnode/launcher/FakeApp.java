package ch.fahsel.bestnode.launcher;

/**
 * A stand-in for the client in the launcher's tests: loaded from a jar of its own, it notes the version the launcher
 * started in a system property, and throws when told to.
 */
public final class FakeApp {

	private FakeApp() {
	}

	public static void main(String[] args) {
		String version = System.getProperty(Launcher.VERSION_PROPERTY);
		if (Boolean.getBoolean("fakeapp.fail." + version)) {
			throw new IllegalStateException("told to fail");
		}
		String before = System.getProperty("fakeapp.started", "");
		System.setProperty("fakeapp.started", before.isEmpty() ? version : before + "," + version);
	}
}
