package ch.fahsel.bestnode.client.settings;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * What the client does by itself after it started (F25).
 *
 * @param connectAtStart the id of the server it connects to, as if Connect had been pressed; empty for none, the
 *        client then starts offline (F10)
 */
@ConfigurationProperties("bestnode")
public record StartProperties(String connectAtStart) {
}
