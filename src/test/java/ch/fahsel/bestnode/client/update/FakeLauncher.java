package ch.fahsel.bestnode.client.update;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/** The installation's launcher in tests: started a given version from a given folder, and notes each switch. */
class FakeLauncher extends LauncherBridge {

	final List<Runnable> switches = new CopyOnWriteArrayList<>();

	private final Path folder;

	private final String started;

	private volatile boolean present = true;

	FakeLauncher(Path folder, String started) {
		this.folder = folder;
		this.started = started;
	}

	void present(boolean changed) {
		present = changed;
	}

	@Override
	public boolean present() {
		return present;
	}

	@Override
	public Optional<String> startedVersion() {
		return present ? Optional.ofNullable(started) : Optional.empty();
	}

	@Override
	public Optional<Path> folder() {
		return Optional.of(folder);
	}

	@Override
	public void switchVersion(Runnable close) {
		switches.add(close);
	}
}
