package ch.fahsel.bestnode.client.settings;

import ch.fahsel.bestnode.client.reactive.LocalMachine;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;

/**
 * The machine's hardware (F20) and processor (F25). Logical CPUs and memory come from the JVM at once; the physical
 * cores and the processor are read when the client starts, from Linux's {@code /proc/cpuinfo} or the system's calls
 * on Windows and macOS, a blocking read on the local machine's virtual threads. Until then, and where the system does
 * not tell, the cores are unknown (the logical CPUs count as cores) and the processor has only its baseline. The client
 * connects to a server only when asked, by then the read is long done.
 */
@Component
public class MachineHardware implements HardwareSource, SmartLifecycle {

	private static final Logger LOG = LoggerFactory.getLogger(MachineHardware.class);

	private final LocalMachine machine;

	private final AtomicReference<Hardware> known = new AtomicReference<>(Hardware.ofThisMachine(null));

	private final AtomicReference<Processor> processor = new AtomicReference<>(Processor.ofThisSystem());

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
	public Processor processor() {
		return processor.get();
	}

	@Override
	public void start() {
		started = true;
		reading = machine.processor().subscribe(report -> {
			Hardware hardware = Hardware.ofThisMachine(
					report.cpuinfo() == null ? report.cores() : Hardware.physicalCores(report.cpuinfo()));
			known.set(hardware);
			Processor found = Processors.of(report, Processor.Os.current(), Processor.Arch.current());
			processor.set(found);
			LOG.info("This machine: {}, {} cores, {} threads, {} MB memory, {}",
					found.name() == null ? "processor unknown" : found.name(),
					hardware.physicalCores() == null ? "unknown" : hardware.physicalCores(), hardware.logicalCpus(),
					hardware.memoryMb(), found.summary());
		}, error -> LOG.warn("The processor of this machine could not be read: {}", error.toString()));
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
