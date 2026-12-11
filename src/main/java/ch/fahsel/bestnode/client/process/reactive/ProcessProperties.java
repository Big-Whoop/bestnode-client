package ch.fahsel.bestnode.client.process.reactive;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code bestnode.process.*}: the inherited environment variables no process the client starts gets, see
 * {@link WithheldEnvironment}.
 */
@ConfigurationProperties("bestnode.process")
public record ProcessProperties(@DefaultValue List<String> withheldEnvironment) {
}
