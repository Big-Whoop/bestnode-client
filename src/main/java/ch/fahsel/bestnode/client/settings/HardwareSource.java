package ch.fahsel.bestnode.client.settings;

/** The machine's cores, logical CPUs and memory as they are known now (F20). */
@FunctionalInterface
public interface HardwareSource {

	Hardware hardware();
}
