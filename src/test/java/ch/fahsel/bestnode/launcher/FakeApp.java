package ch.fahsel.bestnode.launcher;

import java.lang.ref.WeakReference;

/**
 * A stand-in for the client in the launcher's tests: loaded from a jar of its own, it notes the version the launcher
 * started in a system property, and throws when told to. With {@code fakeapp.tray} it stands in for the tray icon
 * (F29): it puts an icon of its own class loader where every version can see it, as AWT's {@code SystemTray} holds
 * the client's icon and listeners, and notes its class loader weakly.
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
		if (Boolean.getBoolean("fakeapp.tray")) {
			System.getProperties().put("fakeapp.icon." + version, new Icon(version));
			System.getProperties().put("fakeapp.loader." + version, new WeakReference<>(FakeApp.class.getClassLoader()));
		}
	}

	/** The stand-in for a shown icon: an object of this version's class loader. */
	record Icon(String version) {
	}
}
