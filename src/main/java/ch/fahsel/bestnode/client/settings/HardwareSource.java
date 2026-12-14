package ch.fahsel.bestnode.client.settings;

/** The machine's cores, logical CPUs and memory as they are known now (F20), and its processor (F25). */
@FunctionalInterface
public interface HardwareSource {

	Hardware hardware();

	/** The processor and system, as far as they are known now; the baseline of this system before. */
	default Processor processor() {
		return Processor.ofThisSystem();
	}
}
