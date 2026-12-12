package ch.fahsel.bestnode.client.selfplay;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.client.engine.EngineCatalog;
import ch.fahsel.bestnode.client.engine.EngineLauncher;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.process.ProcessRunner;
import ch.fahsel.bestnode.client.process.reactive.ReactiveProcessRunner;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** The configuration is checked when the client starts, before any engine does. */
class SelfPlayConfigurationTests {

	private final ApplicationContextRunner contexts = new ApplicationContextRunner().withUserConfiguration(Beans.class)
		.withPropertyValues("bestnode.engines[0].name=stockfish", "bestnode.engines[0].command=/usr/bin/stockfish",
				"bestnode.selfplay.enabled=true", "bestnode.selfplay.white=stockfish",
				"bestnode.selfplay.black=stockfish");

	@Test
	void bindsEnginesWithTheirOptionsAndTheGame() {
		contexts.withPropertyValues("bestnode.engines[0].arguments[0]=--quiet", "bestnode.engines[0].options.Hash=64",
				"bestnode.engines[0].options[Skill Level]=5", "bestnode.engines[0].options[UCI_Elo]=1500",
				"bestnode.selfplay.time=5m", "bestnode.selfplay.increment=3s").run(context -> {
					EngineProperties engines = context.getBean(EngineProperties.class);
					SelfPlayProperties selfPlay = context.getBean(SelfPlayProperties.class);
					EngineProperties.Engine engine = engines.engine("stockfish").orElseThrow();
					assertThat(engine.arguments()).containsExactly("--quiet");
					assertThat(engine.options()).containsEntry("Hash", "64").containsEntry("Skill Level", "5")
						.containsEntry("UCI_Elo", "1500");
					assertThat(engines.uci().handshakeTimeout()).isEqualTo(Duration.ofSeconds(10));
					assertThat(selfPlay.time()).isEqualTo(Duration.ofMinutes(5));
					assertThat(selfPlay.increment()).isEqualTo(Duration.ofSeconds(3));
					assertThat(selfPlay.start().isStart()).isTrue();
				});
	}

	@Test
	void aDuplicateEngineNameStopsTheStart() {
		contexts.withPropertyValues("bestnode.engines[1].name=stockfish", "bestnode.engines[1].command=/opt/sf")
			.run(context -> assertThat(context).getFailure()
				.hasStackTraceContaining("bestnode.engines[1].name: stockfish is configured twice"));
	}

	@Test
	void anUnknownEngineStopsTheStart() {
		contexts.withPropertyValues("bestnode.selfplay.white=komodo")
			.run(context -> assertThat(context).getFailure()
				.hasStackTraceContaining("bestnode.selfplay.white names no configured engine: komodo"));
	}

	@Test
	void aWrongStartPositionStopsTheStart() {
		contexts.withPropertyValues("bestnode.selfplay.start-fen=8/8/8 w - - 0 1")
			.run(context -> assertThat(context).getFailure()
				.hasStackTraceContaining("bestnode.selfplay.start-fen: Not a FEN"));
	}

	@Test
	void aNegativeTimeStopsTheStart() {
		contexts.withPropertyValues("bestnode.selfplay.time=-1s")
			.run(context -> assertThat(context).getFailure()
				.hasStackTraceContaining("bestnode.selfplay.time must be positive"));
	}

	@Test
	void anEngineWithoutCommandStopsTheStart() {
		contexts.withPropertyValues("bestnode.engines[1].name=komodo")
			.run(context -> assertThat(context).getFailure()
				.hasStackTraceContaining("bestnode.engines[1].command must not be blank"));
	}

	@Test
	void selfPlayThatIsOffNeedsNoEngines() {
		new ApplicationContextRunner().withUserConfiguration(Beans.class)
			.run(context -> assertThat(context).hasNotFailed().hasSingleBean(SelfPlayGame.class));
	}

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties({ EngineProperties.class, SelfPlayProperties.class })
	@Import({ SelfPlayConfiguration.class, EngineLauncher.class })
	static class Beans {

		@Bean
		EngineCatalog engineCatalog(EngineProperties engines) {
			return () -> engines;
		}

		@Bean(destroyMethod = "close")
		ProcessRunner processRunner() {
			return new ReactiveProcessRunner();
		}
	}
}
