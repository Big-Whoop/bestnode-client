package ch.fahsel.bestnode.client.ui;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The setup wizard (F25).
 *
 * @param defaultServer the server's site the wizard proposes when the link that opened it names none; empty for
 *        none
 */
@ConfigurationProperties("bestnode.setup")
public record SetupProperties(URI defaultServer) {
}
