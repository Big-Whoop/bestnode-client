package ch.fahsel.bestnode.client.link;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.client.play.LimitsProperties;
import ch.fahsel.bestnode.protocol.Limits;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * {@code bestnode.server} of F02 and {@code bestnode.limits} of F09 are checked when the client starts; since F10
 * {@code bestnode.server} is only taken over into {@code bestnode.servers}.
 */
class ServerLinkConfigurationTests {

	private static final String TOKEN = "0123456789abcdef0123456789abcdef";

	private final ApplicationContextRunner contexts = new ApplicationContextRunner().withUserConfiguration(Beans.class)
		.withPropertyValues("bestnode.server.url=ws://localhost:8080/ws/client", "bestnode.server.name=box-1");

	@Test
	void readsTheServer() {
		contexts.run(context -> {
			assertThat(context).hasNotFailed();
			ServerProperties server = context.getBean(ServerProperties.class);
			assertThat(server.url()).isEqualTo(URI.create("ws://localhost:8080/ws/client"));
			assertThat(server.name()).isEqualTo("box-1");
		});
	}

	@Test
	void theLimitsDefaultToAutomaticAndAreChecked() {
		contexts.run(context -> {
			LimitsProperties limits = context.getBean(LimitsProperties.class);
			assertThat(limits).isEqualTo(LimitsProperties.automatic());
			assertThat(limits.limits(2)).isEqualTo(new Limits(2, 1, 2));
			assertThat(limits.limits(4)).isEqualTo(new Limits(3, 2, 4));
			assertThat(limits.limits(16)).isEqualTo(new Limits(5, 4, 16));
		});
		contexts.withPropertyValues("bestnode.limits.loaded=3", "bestnode.limits.busy=1")
			.run(context -> assertThat(context.getBean(LimitsProperties.class).limits(16)).isEqualTo(new Limits(3, 1, 16)));
		contexts.withPropertyValues("bestnode.limits.loaded=2")
			.run(context -> assertThat(context.getBean(LimitsProperties.class).limits(16)).isEqualTo(new Limits(2, 2, 16)));
		contexts.withPropertyValues("bestnode.limits.loaded=0")
			.run(context -> assertThat(context).getFailure().hasStackTraceContaining("bestnode.limits.loaded must be at least 1"));
		contexts.withPropertyValues("bestnode.limits.loaded=2", "bestnode.limits.busy=3")
			.run(context -> assertThat(context).getFailure()
				.hasStackTraceContaining("bestnode.limits.busy must be at least 1 and at most bestnode.limits.loaded"));
		contexts.withPropertyValues("bestnode.limits.announced=0")
			.run(context -> assertThat(context).getFailure().hasStackTraceContaining("bestnode.limits.announced must be at least 1"));
	}

	@Test
	void onlyWebSocketUrlsAreAccepted() {
		contexts.withPropertyValues("bestnode.server.url=http://localhost:8080/ws/client")
			.run(context -> assertThat(context).getFailure()
				.hasStackTraceContaining("bestnode.server.url must start with ws:// or wss://"));
	}

	@Test
	void aShortTokenStopsTheStartAndATokenIsNeverPrinted() {
		contexts.withPropertyValues("bestnode.server.token=short")
			.run(context -> assertThat(context).getFailure()
				.hasStackTraceContaining("bestnode.server.token must have at least 32 characters"));
		contexts.withPropertyValues("bestnode.server.token=" + TOKEN).run(context -> {
			assertThat(context).hasNotFailed();
			assertThat(context.getBean(ServerProperties.class).toString()).doesNotContain(TOKEN).contains("***");
		});
	}

	@Test
	void aServerNeedsANameOrAToken() {
		contexts.withPropertyValues("bestnode.server.name=")
			.run(context -> assertThat(context).getFailure()
				.hasStackTraceContaining("bestnode.server.name or bestnode.server.token must be set"));
	}

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties({ ServerProperties.class, LimitsProperties.class })
	static class Beans {
	}
}
