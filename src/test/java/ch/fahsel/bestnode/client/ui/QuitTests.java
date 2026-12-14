package ch.fahsel.bestnode.client.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Quit client ends the client after its answer went out (F25). */
class QuitTests {

	@Test
	void endsTheClientOnceAfterAMoment() {
		var code = new AtomicInteger(-1);
		var calls = new AtomicInteger();
		Quit quit = new Quit(exitCode -> {
			calls.incrementAndGet();
			code.set(exitCode);
		});
		quit.start();
		try {
			quit.ask();
			quit.ask();
			assertThat(calls.get()).as("not at once").isZero();
			await().atMost(Duration.ofSeconds(5)).until(() -> calls.get() == 1);
			assertThat(code.get()).isZero();
		}
		finally {
			quit.stop();
		}
	}
}
