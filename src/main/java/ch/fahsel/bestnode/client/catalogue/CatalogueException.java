package ch.fahsel.bestnode.client.catalogue;

/** A catalogue engine could not be downloaded, unpacked or installed (F25); the message says why, for the user. */
public class CatalogueException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public CatalogueException(String message) {
		super(message);
	}
}
