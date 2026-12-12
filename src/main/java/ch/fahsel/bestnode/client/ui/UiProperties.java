package ch.fahsel.bestnode.client.ui;

import java.net.InetAddress;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code bestnode.ui.*}: where the web UI listens.
 *
 * @param port its port
 * @param address the address it binds to; {@code 127.0.0.1} keeps it on this machine, {@code 0.0.0.0} makes it
 *        reachable from other machines over plain HTTP
 * @param openBrowser whether the default browser is opened on the UI at startup
 * @param allowedHosts further host names it answers to when bound beyond loopback (a DNS name, a forwarded name)
 */
@ConfigurationProperties("bestnode.ui")
public record UiProperties(@DefaultValue("8357") int port, @DefaultValue("127.0.0.1") InetAddress address,
		@DefaultValue("true") boolean openBrowser, @DefaultValue List<String> allowedHosts) {

	public UiProperties {
		if (port < 0 || port > 65535) {
			throw new IllegalArgumentException("bestnode.ui.port must be 0 to 65535: " + port);
		}
		allowedHosts = allowedHosts.stream().map(host -> host.strip().toLowerCase(Locale.ROOT)).filter(host -> !host.isEmpty())
			.toList();
	}

	/** Whether only this machine can reach the UI. */
	public boolean loopback() {
		return address.isLoopbackAddress();
	}
}
