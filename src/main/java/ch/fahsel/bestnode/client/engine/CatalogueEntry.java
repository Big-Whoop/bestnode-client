package ch.fahsel.bestnode.client.engine;

import java.util.regex.Pattern;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * {@code bestnode.engines[].catalogue}: the catalogue entry an engine was installed from (F25), so that the client
 * knows its version, can offer an update and can step back to the previous version.
 *
 * @param id the catalogue's id of the engine, {@code stockfish}
 * @param version its version, {@code 19}
 * @param build the build installed, as the catalogue names it, {@code linux-x86-64-universal}
 * @param previous the command of the version before an update, {@code null} before the first update
 * @param previousVersion that version, {@code null} with it
 */
public record CatalogueEntry(String id, String version, String build, String previous, String previousVersion) {

	private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,30}");

	@ConstructorBinding
	public CatalogueEntry {
		if (id == null || version == null || version.isBlank()) {
			throw new IllegalArgumentException("bestnode.engines[].catalogue needs an id and a version");
		}
		// both name folders under the catalogue's folder
		if (!ID.matcher(id).matches() || version.contains("/") || version.contains("\\") || version.contains("..")) {
			throw new IllegalArgumentException("bestnode.engines[].catalogue " + id + " " + version
					+ " cannot name a folder");
		}
	}

	/** An engine as first installed. */
	public CatalogueEntry(String id, String version, String build) {
		this(id, version, build, null, null);
	}
}
