package ch.fahsel.bestnode.client.reactive;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

/** Windows' processor identifier, and the processor of the machine the tests run on (F25). */
class NativeProcessorTests {

	@Test
	void vendorAndFamilyFromWindowsIdentifier() {
		String zen2 = "AMD64 Family 23 Model 113 Stepping 0, AuthenticAMD";
		String intel = "Intel64 Family 6 Model 151 Stepping 2, GenuineIntel";

		assertThat(NativeProcessor.amd(zen2)).isTrue();
		assertThat(NativeProcessor.family(zen2)).isEqualTo(23);
		assertThat(NativeProcessor.amd(intel)).isFalse();
		assertThat(NativeProcessor.family(null)).isNull();
	}

	@Test
	void thisMachineTellsAboutItsProcessorWithoutStartingAProgram() {
		try (LocalMachine machine = new LocalMachine()) {
			StepVerifier.create(machine.processor()).assertNext(report -> {
				String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
				if (os.startsWith("linux")) {
					assertThat(report.cpuinfo()).contains("processor");
				}
				else {
					assertThat(report.name()).isNotBlank();
				}
			}).verifyComplete();
		}
	}
}
