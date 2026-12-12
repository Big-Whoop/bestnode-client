package ch.fahsel.bestnode.client.settings;

import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code bestnode.settings-file}: the YAML file the web UI writes; read at startup like any configuration file.
 *
 * @param settingsFile where it is, by default {@code ~/.bestnode/client.yaml}
 */
@ConfigurationProperties("bestnode")
public record SettingsProperties(Path settingsFile) {

	public SettingsProperties {
		if (settingsFile == null) {
			throw new IllegalArgumentException("bestnode.settings-file must be set");
		}
	}
}
