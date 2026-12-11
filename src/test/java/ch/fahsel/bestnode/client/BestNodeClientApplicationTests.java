package ch.fahsel.bestnode.client;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.client.process.ProcessRunner;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class BestNodeClientApplicationTests {

	@Autowired
	private ProcessRunner processRunner;

	@Test
	void startsWithItsProcessRunner() {
		assertThat(processRunner).isNotNull();
	}
}
