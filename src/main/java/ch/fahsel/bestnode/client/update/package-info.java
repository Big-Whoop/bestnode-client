/**
 * The client keeps itself current (F25, server ADR 0041): it checks BestNode's signed {@code update.json}, downloads
 * and verifies a newer client jar into the app folder, and asks the installation's launcher (client ADR 1005) to
 * switch to it between games. The only package besides {@code link} and {@code catalogue} that uses an HTTP client,
 * and only for the manifest's URLs.
 */
package ch.fahsel.bestnode.client.update;
