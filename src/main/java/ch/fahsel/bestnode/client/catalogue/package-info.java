/**
 * The engine catalogue (F25, server ADR 0039): the engines the client offers to download, pinned by URL and SHA-256
 * in {@code catalogue/engines.yaml}, and their installation. The only package besides {@code link} that uses an
 * HTTP client, and only for the catalogue's URLs. An engine is written into the client's configuration before it is
 * started for the first time.
 */
package ch.fahsel.bestnode.client.catalogue;
