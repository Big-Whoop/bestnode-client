package ch.fahsel.bestnode.launcher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The launcher (F25, client ADR 1005) starts the newest verified version that fits, falls back past broken ones to
 * the bundled jar, marks a version that throws or never started, and switches when the running version asks.
 */
class LauncherTests {

	@TempDir
	Path temporary;

	private Path app;

	private Path bundled;

	@BeforeEach
	void jars() throws IOException {
		app = temporary.resolve("app");
		bundled = temporary.resolve("install").resolve(Launcher.JAR);
		fakeJar(bundled);
		System.clearProperty("fakeapp.started");
	}

	@AfterEach
	void clear() {
		System.clearProperty("fakeapp.started");
		System.getProperties().stringPropertyNames().stream().filter(name -> name.startsWith("fakeapp.fail."))
			.forEach(System::clearProperty);
	}

	@Test
	void startsTheNewestVersionThatFits() throws IOException {
		version("0.2.0", true, 25);
		version("0.3.0", true, 25);
		Files.writeString(app.resolve("0.3.0").resolve(Launcher.BROKEN), "it failed");
		version("0.4.0", false, 25);
		version("0.5.0", true, 99);
		version("0.0.9", true, 25);

		launcher().startNewest(new String[0]).close();

		assertThat(System.getProperty("fakeapp.started")).isEqualTo("0.2.0");
		assertThat(app.resolve("0.2.0").resolve(Launcher.TRIED)).exists();
	}

	@Test
	void marksAVersionThatThrowsOrNeverStartedAndStartsTheNext() throws IOException {
		version("0.2.0", true, 25);
		version("0.3.0", true, 25);
		version("0.4.0", true, 25);
		System.setProperty("fakeapp.fail.0.4.0", "true");
		// tried before, without reaching "started": it hung or the JVM died
		Files.writeString(app.resolve("0.3.0").resolve(Launcher.TRIED), "");

		launcher().startNewest(new String[0]).close();

		assertThat(System.getProperty("fakeapp.started")).isEqualTo("0.2.0");
		assertThat(Files.readString(app.resolve("0.4.0").resolve(Launcher.BROKEN))).contains("told to fail");
		assertThat(Files.readString(app.resolve("0.3.0").resolve(Launcher.BROKEN))).contains("did not start");
	}

	@Test
	void switchesWhenTheRunningVersionAsks() throws IOException {
		version("0.2.0", true, 25);
		Thread main = Thread.ofPlatform().start(() -> {
			try {
				launcher().run(new String[0]);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			catch (IOException ex) {
				throw new IllegalStateException(ex);
			}
		});
		try {
			await().atMost(Duration.ofSeconds(10)).until(() -> "0.2.0".equals(System.getProperty("fakeapp.started")));
			// the user went back: the version marks itself, then asks
			Files.writeString(app.resolve("0.2.0").resolve(Launcher.BROKEN), "the user went back");
			AtomicBoolean closed = new AtomicBoolean();
			Launcher.switchVersion(() -> closed.set(true));
			await().atMost(Duration.ofSeconds(10))
				.until(() -> "0.2.0,bundled".equals(System.getProperty("fakeapp.started")));
			assertThat(closed).isTrue();
		}
		finally {
			main.interrupt();
		}
	}

	@Test
	void comparesVersionsAsNumbers() {
		assertThat(Versions.compare("0.10.0", "0.9.9")).isPositive();
		assertThat(Versions.compare("1.0.0", "1.0.0")).isZero();
		assertThat(Versions.compare("1.0.0-SNAPSHOT", "1.0.0")).isNegative();
		assertThat(Versions.compare("1.0", "1.0.1")).isNegative();
	}

	private Launcher launcher() {
		return new Launcher(app, bundled, "0.1.0", 25);
	}

	private void version(String version, boolean verified, int runtime) throws IOException {
		Path folder = app.resolve(version);
		Path jar = folder.resolve(Launcher.JAR);
		fakeJar(jar);
		Files.writeString(folder.resolve(Launcher.VERIFIED), verified ? Launcher.sha256(jar) : "0".repeat(64));
		Files.writeString(folder.resolve(Launcher.RUNTIME), Integer.toString(runtime));
	}

	private static void fakeJar(Path jar) throws IOException {
		Files.createDirectories(jar.getParent());
		Manifest manifest = new Manifest();
		manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
		manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, FakeApp.class.getName());
		String entry = FakeApp.class.getName().replace('.', '/') + ".class";
		try (OutputStream out = Files.newOutputStream(jar); var jarOut = new JarOutputStream(out, manifest);
				InputStream in = FakeApp.class.getClassLoader().getResourceAsStream(entry)) {
			jarOut.putNextEntry(new JarEntry(entry));
			in.transferTo(jarOut);
			jarOut.closeEntry();
		}
	}
}
