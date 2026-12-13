package ch.fahsel.bestnode.client.settings;

import ch.fahsel.bestnode.client.engine.EngineProperties;
import java.util.List;
import java.util.Optional;

/**
 * The search threads and hash the enabled engines may use at once (F20): at most the smaller of {@code busy} times
 * the largest value among the engines and the sum over the engines of their parallel games times their value. An
 * engine without a cap of its own counts {@code busy} games. A {@code Threads} or {@code Hash} that is not configured
 * counts as the usual UCI default, 1 thread and 16 MB. Pondering is not counted: it is the tournament's choice and
 * doubles the threads.
 *
 * @param threads the search threads at most
 * @param hashMb the hash at most, in MB
 */
public record Budget(long threads, long hashMb) {

	/** The usual default of {@code Threads} where an engine's configuration sets none. */
	public static final long DEFAULT_THREADS = 1;

	/** The usual default of {@code Hash} where an engine's configuration sets none. */
	public static final long DEFAULT_HASH_MB = 16;

	public static Budget of(List<EngineProperties.Engine> engines, int busy) {
		List<EngineProperties.Engine> enabled = engines.stream().filter(EngineProperties.Engine::enabled).toList();
		return new Budget(at(enabled, busy, "Threads", DEFAULT_THREADS), at(enabled, busy, "Hash", DEFAULT_HASH_MB));
	}

	/**
	 * Why the settings ask for more search threads than the machine has logical CPUs, if they do.
	 *
	 * @return the problem, naming the property, or empty
	 */
	public static Optional<String> problem(ClientSettings settings, Hardware hardware) {
		Budget budget = of(settings.engines(), settings.limits().busy(hardware.cores()));
		if (budget.threads() > hardware.logicalCpus()) {
			return Optional.of("bestnode.engines: up to " + budget.threads() + " search threads, but this machine has "
					+ hardware.logicalCpus() + " threads (lower parallel, Threads or bestnode.limits.busy)");
		}
		return Optional.empty();
	}

	private static long at(List<EngineProperties.Engine> engines, int busy, String option, long fallback) {
		long largest = 0;
		long sum = 0;
		for (EngineProperties.Engine engine : engines) {
			long value = value(engine, option, fallback);
			largest = Math.max(largest, value);
			sum += (engine.parallel() == null ? busy : Math.min(engine.parallel(), busy)) * value;
		}
		return Math.min(busy * largest, sum);
	}

	static long value(EngineProperties.Engine engine, String option, long fallback) {
		return engine.option(option).map(String::strip).flatMap(Budget::number).orElse(fallback);
	}

	private static Optional<Long> number(String text) {
		try {
			return Optional.of(Long.parseLong(text));
		}
		catch (NumberFormatException ex) {
			return Optional.empty();
		}
	}
}
