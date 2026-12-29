package ch.fahsel.bestnode.client.update;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code bestnode.update}: how the client keeps itself current (F25, server ADR 0041).
 *
 * @param check whether it checks for new versions at all; off for example for packagers
 * @param url the signed manifest of the latest release
 * @param publicKey other Ed25519 update keys than BestNode's, which are compiled in ({@link #BESTNODE_KEYS}), separated
 *        by commas; only for tests
 * @param installers where a new installation is downloaded, for a release that needs a newer Java runtime
 * @param folder where the downloaded versions are kept; the launcher's folder when the launcher started the client
 * @param interval how long between two checks
 * @param startTimeout how long a new version has to start and sign in again before it is undone
 */
@ConfigurationProperties("bestnode.update")
public record UpdateProperties(@DefaultValue("true") boolean check, URI url, String publicKey, URI installers,
		Path folder, @DefaultValue("24h") Duration interval, @DefaultValue("2m") Duration startTimeout) {

	/**
	 * BestNode's update keys, the public halves, separated by commas: a manifest counts when one of them signed it
	 * (server ADR 0069). The first (Peter's, 2026-12-14) signs releases; the second is the backup
	 * key, kept offline.
	 */
	public static final String BESTNODE_KEYS = "MCowBQYDK2VwAyEAIerYLyjUOWRrRbHD2Xt1E7pGYScfqUGqUCzLK92JNcQ=,"
			+ "MCowBQYDK2VwAyEAawYny9Gb1DbFsp5s1fzPQdEkKosz/bEBWvwaiBqeR/E=";

	public UpdateProperties {
		publicKey = publicKey == null || publicKey.isBlank() ? BESTNODE_KEYS : publicKey;
	}
}
