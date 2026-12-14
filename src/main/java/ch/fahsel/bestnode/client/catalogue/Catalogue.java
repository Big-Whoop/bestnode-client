package ch.fahsel.bestnode.client.catalogue;

import java.util.List;
import java.util.Optional;
import reactor.core.publisher.Mono;

/** The engines the client offers to download (F25); {@link ShippedCatalogue} is the one in the jar. */
public interface Catalogue {

	/** The engines, in the catalogue's order. */
	Mono<List<CatalogueEngine>> engines();

	/** The engine of this id, empty if the catalogue has none. */
	default Mono<Optional<CatalogueEngine>> engine(String id) {
		return engines().map(all -> all.stream().filter(engine -> engine.id().equals(id)).findFirst());
	}
}
