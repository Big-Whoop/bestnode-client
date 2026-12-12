package ch.fahsel.bestnode.client.process.reactive;

import ch.fahsel.bestnode.client.process.ProcessRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The one process runner of the client, on virtual threads. */
@Configuration(proxyBeanMethods = false)
class ProcessConfiguration {

	/** Closed with the context, which disposes its virtual-thread scheduler. */
	@Bean(destroyMethod = "close")
	ProcessRunner processRunner(ProcessProperties properties) {
		return new ReactiveProcessRunner(new WithheldEnvironment(properties.withheldEnvironment()));
	}
}
