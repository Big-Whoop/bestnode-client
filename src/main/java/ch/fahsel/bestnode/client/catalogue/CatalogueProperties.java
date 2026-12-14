package ch.fahsel.bestnode.client.catalogue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Where catalogue engines are downloaded from and to (F25).
 *
 * @param allowedHosts the hosts a download and its redirects may reach; a catalogue URL or a redirect elsewhere fails
 * @param folder where the engines are unpacked, one folder per engine and version
 * @param timeout the longest a download may take
 * @param location the catalogue on the class path
 */
@ConfigurationProperties("bestnode.catalogue")
public record CatalogueProperties(@DefaultValue( {
		"github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com" }) List<String> allowedHosts,
		Path folder, @DefaultValue("5m") Duration timeout, @DefaultValue("catalogue/engines.yaml") String location) {

	public CatalogueProperties {
		if (folder == null) {
			throw new IllegalArgumentException("bestnode.catalogue.folder must be set");
		}
		allowedHosts = List.copyOf(allowedHosts);
	}

	/** Whether a download may reach the host. */
	public boolean allows(String host) {
		return host != null && allowedHosts.stream().anyMatch(allowed -> allowed.equalsIgnoreCase(host));
	}
}
