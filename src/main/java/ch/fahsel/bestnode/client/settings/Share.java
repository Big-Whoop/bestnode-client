package ch.fahsel.bestnode.client.settings;

import ch.fahsel.bestnode.client.play.LimitsProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * How much of this computer BestNode may use, the setup wizard's three choices (F25), each a set of F22's hard
 * limits: threads from the physical cores, memory from the machine's, and half of both for auto-joined games.
 */
public enum Share {

	/** A quarter of the cores, an eighth of the memory. */
	@JsonProperty("little")
	LITTLE(4, 8),

	/** Half the cores, half the memory. */
	@JsonProperty("half")
	HALF(2, 2),

	/** All cores, F22's automatic memory (three quarters). */
	@JsonProperty("most")
	MOST(1, 0);

	/** The auto-join share of every choice. */
	static final int AUTO_JOIN_PERCENT = 50;

	private static final double MB_PER_GB = 1024;

	private final int coresDivisor;

	/** 0 for automatic. */
	private final int memoryDivisor;

	Share(int coresDivisor, int memoryDivisor) {
		this.coresDivisor = coresDivisor;
		this.memoryDivisor = memoryDivisor;
	}

	/** The limits of this choice on the machine; the announced limit and the pick stay. */
	public LimitsProperties limits(LimitsProperties current, Hardware machine) {
		int threads = Math.max(1, machine.cores() / coresDivisor);
		Double memoryGb = null;
		if (memoryDivisor > 0 && machine.memoryMb() > 0) {
			memoryGb = Math.max(1.0, Math.floor(machine.memoryMb() / (double) memoryDivisor / MB_PER_GB * 10) / 10);
		}
		return new LimitsProperties(current.announced(), threads, memoryGb, AUTO_JOIN_PERCENT, current.autoJoinPick());
	}

	/** The choice whose limits the saved ones are, empty when they are none of them. */
	public static Optional<Share> of(LimitsProperties saved, Hardware machine) {
		return Arrays.stream(values())
			.filter(share -> {
				LimitsProperties limits = share.limits(saved, machine);
				return limits.threads().equals(saved.threads()) && Objects.equals(limits.memoryGb(), saved.memoryGb())
						&& limits.autoJoinPercent().equals(saved.autoJoinPercent());
			})
			.findFirst();
	}
}
