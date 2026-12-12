package ch.fahsel.bestnode.client.selfplay;

import ch.fahsel.bestnode.client.engine.EngineLauncher;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The self-play game; its configuration is checked here, before any engine starts. */
@Configuration(proxyBeanMethods = false)
class SelfPlayConfiguration {

	@Bean
	SelfPlayGame selfPlayGame(SelfPlayProperties settings, EngineProperties engines, EngineLauncher launcher) {
		return new SelfPlayGame(settings, engines, launcher);
	}
}
