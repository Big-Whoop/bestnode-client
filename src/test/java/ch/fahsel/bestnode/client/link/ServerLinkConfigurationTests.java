package ch.fahsel.bestnode.client.link;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.client.ApplicationExit;
import ch.fahsel.bestnode.client.engine.EngineLauncher;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.play.Games;
import ch.fahsel.bestnode.client.play.LimitsProperties;
import ch.fahsel.bestnode.client.play.PlayProperties;
import ch.fahsel.bestnode.client.process.ProcessRunner;
import ch.fahsel.bestnode.client.process.reactive.ReactiveProcessRunner;
import ch.fahsel.bestnode.client.selfplay.SelfPlayProperties;
import ch.fahsel.bestnode.protocol.Limits;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.json.JsonMapper;

/** The connection's configuration is checked when the client starts, before it connects anywhere. */
class ServerLinkConfigurationTests {

	private static final String TOKEN = "0123456789abcdef0123456789abcdef";

	private final ApplicationContextRunner contexts = new ApplicationContextRunner().withUserConfiguration(Beans.class)
		.withPropertyValues("bestnode.engines[0].name=stockfish", "bestnode.engines[0].command=/usr/bin/stockfish",
				"bestnode.server.url=ws://localhost:8080/ws/client", "bestnode.server.name=box-1");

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
	void announcesEveryEngineWithTheDefaultLimits() {
		contexts.withPropertyValues("bestnode.engines[1].name=komodo", "bestnode.engines[1].command=/opt/komodo")
			.run(context -> {
				assertThat(context).hasNotFailed();
				LimitsProperties limits = context.getBean(LimitsProperties.class);
				assertThat(limits.announced()).isNull();
				assertThat(limits.limits()).isEqualTo(new Limits(2, 1));
			});
	}

	@Test
	void limitsOutOfRangeStopTheStart() {
		contexts.withPropertyValues("bestnode.limits.loaded=0")
			.run(context -> assertThat(context).getFailure().hasStackTraceContaining("bestnode.limits.loaded must be at least 1"));
		contexts.withPropertyValues("bestnode.limits.busy=3")
			.run(context -> assertThat(context).getFailure()
				.hasStackTraceContaining("bestnode.limits.busy must be at least 1 and at most bestnode.limits.loaded"));
		contexts.withPropertyValues("bestnode.limits.announced=0")
			.run(context -> assertThat(context).getFailure().hasStackTraceContaining("bestnode.limits.announced must be at least 1"));
	}

	@Test
	void anEngineNameWithASlashStopsTheStart() {
		contexts.withPropertyValues("bestnode.engines[1].name=a/b", "bestnode.engines[1].command=/opt/ab")
			.run(context -> assertThat(context).getFailure().hasStackTraceContaining("the name a/b contains /"));
	}

	@Test
	void selfPlayAndAServerExcludeEachOther() {
		contexts
			.withPropertyValues("bestnode.selfplay.enabled=true", "bestnode.selfplay.white=stockfish",
					"bestnode.selfplay.black=stockfish")
			.run(context -> assertThat(context).getFailure()
				.hasStackTraceContaining("bestnode.selfplay.enabled and bestnode.server.url exclude each other"));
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

	@Test
	void withoutAServerNothingIsChecked() {
		new ApplicationContextRunner().withUserConfiguration(Beans.class)
			.run(context -> assertThat(context).hasNotFailed().hasSingleBean(ServerLink.class));
	}

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties({ EngineProperties.class, SelfPlayProperties.class, ServerProperties.class,
			PlayProperties.class, LimitsProperties.class })
	@Import({ ServerLink.class, Games.class, EngineLauncher.class })
	static class Beans {

		@Bean(destroyMethod = "close")
		ProcessRunner processRunner() {
			return new ReactiveProcessRunner();
		}

		@Bean
		JsonMapper jsonMapper() {
			return JsonMapper.builder().build();
		}

		@Bean
		ApplicationExit exit() {
			return status -> {
			};
		}
	}
}
