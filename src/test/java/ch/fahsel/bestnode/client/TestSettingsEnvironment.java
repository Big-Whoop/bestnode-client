package ch.fahsel.bestnode.client;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Gives every application context of the tests its own settings and engines folder, a free port for the web UI and no
 * browser, so that no test reads or writes the user's settings and contexts do not share the UI's lock. A test
 * sets its own with {@code @DynamicPropertySource} or properties, which win.
 */
public class TestSettingsEnvironment implements EnvironmentPostProcessor, Ordered {

	@Override
	public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
		try {
			var folder = Files.createTempDirectory("bestnode-client-settings");
			Map<String, Object> defaults = new HashMap<>(Map.of("bestnode.settings-file",
					folder.resolve("client.yaml").toString(), "bestnode.ui.port", "0", "bestnode.ui.open-browser", "false",
					"bestnode.catalogue.folder", folder.resolve("engines").toString(), "bestnode.update.folder",
					folder.resolve("app").toString()));
			// no test asks GitHub for a new client (F25); the update tests switch it on against a local page
			defaults.put("bestnode.update.check", "false");
			// what a test gives on the command line wins
			defaults.keySet().removeIf(environment::containsProperty);
			environment.getPropertySources().addFirst(new MapPropertySource("bestnode-test-settings", defaults));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/** Before the configuration files are read, so that their import finds the test's settings file. */
	@Override
	public int getOrder() {
		return Ordered.HIGHEST_PRECEDENCE;
	}
}
