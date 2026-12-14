package ch.fahsel.bestnode.client.catalogue;

import ch.fahsel.bestnode.client.reactive.LocalMachine;
import java.util.List;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * The engine catalogue that ships with this client (F25, server ADR 0039): read once from the class path. It
 * changes only with a new client, by a reviewed pull request; nothing a server sends decides what is downloaded.
 */
@Component
public class ShippedCatalogue implements Catalogue {

	/** The catalogue format this client reads. */
	static final int FORMAT = 1;

	private static final YAMLMapper YAML = YAMLMapper.builder()
		.propertyNamingStrategy(PropertyNamingStrategies.KEBAB_CASE)
		.build();

	private final Mono<List<CatalogueEngine>> engines;

	public ShippedCatalogue(LocalMachine machine, CatalogueProperties properties) {
		String location = properties.location();
		int slash = location.lastIndexOf('/');
		String folder = slash < 0 ? "" : location.substring(0, slash);
		String file = location.substring(slash + 1);
		this.engines = machine.classPathFiles(folder).map(files -> {
			byte[] content = files.get(file);
			if (content == null) {
				throw new IllegalStateException("the client has no engine catalogue at " + location);
			}
			return parse(content);
		}).cache();
	}

	@Override
	public Mono<List<CatalogueEngine>> engines() {
		return engines;
	}

	/**
	 * Reads a catalogue.
	 *
	 * @throws IllegalStateException when it is broken or of another format
	 */
	static List<CatalogueEngine> parse(byte[] content) {
		CatalogueFile read;
		try {
			read = YAML.readValue(content, CatalogueFile.class);
		}
		catch (JacksonException ex) {
			throw new IllegalStateException("the engine catalogue is broken: " + ex.getOriginalMessage(), ex);
		}
		if (read.catalogue() != FORMAT) {
			throw new IllegalStateException("the engine catalogue has format " + read.catalogue() + ", this client reads "
					+ FORMAT);
		}
		List<CatalogueEngine> all = read.engines() == null ? List.of() : List.copyOf(read.engines());
		if (all.stream().map(CatalogueEngine::id).distinct().count() != all.size()) {
			throw new IllegalStateException("the engine catalogue names an engine twice");
		}
		return all;
	}

	/** The file: its format and its engines. */
	record CatalogueFile(int catalogue, List<CatalogueEngine> engines) {
	}
}
