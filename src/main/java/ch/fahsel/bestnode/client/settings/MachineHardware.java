package ch.fahsel.bestnode.client.settings;

import ch.fahsel.bestnode.client.reactive.LocalMachine;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;

/**
 * The machine's hardware (F20). Logical CPUs and memory come from the JVM at once; the physical cores are read from
 * Linux's {@code /proc/cpuinfo} when the client starts, a blocking read on the local machine's virtual threads. Until
 * then, and where there is no such file, the cores are unknown and the logical CPUs count as cores. The client
 * connects to a server only when asked, by then the read is long done.
 */
@Component
public class MachineHardware implements HardwareSource, SmartLifecycle {

	private static final Logger LOG = LoggerFactory.getLogger(MachineHardware.class);

	private static final Path CPU_INFO = Path.of("/proc/cpuinfo");

	private final LocalMachine machine;

	private final AtomicReference<Hardware> known = new AtomicReference<>(Hardware.ofThisMachine(null));

	private volatile Disposable reading;

	private volatile boolean started;

	public MachineHardware(LocalMachine machine) {
		this.machine = machine;
	}

	@Override
	public Hardware hardware() {
		return known.get();
	}

	@Override
	public void start() {
		started = true;
		reading = machine.read(CPU_INFO).subscribe(text -> {
			Hardware hardware = Hardware.ofThisMachine(text.map(Hardware::physicalCores).orElse(null));
			known.set(hardware);
			LOG.info("This machine: {} cores, {} threads, {} MB memory",
					hardware.physicalCores() == null ? "unknown" : hardware.physicalCores(), hardware.logicalCpus(),
					hardware.memoryMb());
		}, error -> LOG.warn("The cores of this machine could not be read from {}: {}", CPU_INFO, error.toString()));
	}

	@Override
	public void stop() {
		started = false;
		Disposable subscription = reading;
		if (subscription != null) {
			subscription.dispose();
		}
	}

	@Override
	public boolean isRunning() {
		return started;
	}

	@Override
	public int getPhase() {
		// before the web UI and the connections, so that they see the cores
		return Integer.MIN_VALUE + 1000;
	}
}
