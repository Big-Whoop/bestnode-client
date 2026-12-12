package ch.fahsel.bestnode.client.selfplay;

import ch.fahsel.bestnode.client.ApplicationExit;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Remembers the exit code instead of ending the JVM of the tests. */
public class RecordingExit implements ApplicationExit {

	private final AtomicReference<Integer> code = new AtomicReference<>();

	@Override
	public void exit(int status) {
		code.compareAndSet(null, status);
	}

	public Optional<Integer> code() {
		return Optional.ofNullable(code.get());
	}

	@TestConfiguration(proxyBeanMethods = false)
	public static class Config {

		@Bean
		@Primary
		RecordingExit recordingExit() {
			return new RecordingExit();
		}
	}
}
