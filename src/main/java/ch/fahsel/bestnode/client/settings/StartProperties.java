package ch.fahsel.bestnode.client.settings;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * What the client does by itself after it started (F25).
 *
 * @param connectAtStart the id of the server it connects to, as if Connect had been pressed; empty for none, the
 *        client then starts offline (F10)
 * @param container whether the client runs in a container (F31, ADR 1009), which the image says: the machine is
 *        then what the container may use, nothing starts it at login, and a new image replaces an installer
 */
@ConfigurationProperties("bestnode")
public record StartProperties(String connectAtStart, boolean container) {
}
