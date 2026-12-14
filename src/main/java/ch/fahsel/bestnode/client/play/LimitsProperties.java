package ch.fahsel.bestnode.client.play;

import ch.fahsel.bestnode.protocol.Footprint;
import ch.fahsel.bestnode.protocol.Limits;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code bestnode.limits}: the hard limits of all engine processes of this client together (F22, ADR 0035 of
 * bestnode-server), a setting of the machine, not of a server. Empty values are automatic: {@code threads} the
 * physical cores, {@code memory-gb} 75 % of the memory, {@code auto-join-percent} 50. Whether a value fits the machine
 * is checked where the machine is known ({@code Settings}).
 *
 * @param announced how many engines are announced to the server, the first measured ones of
 *        {@code bestnode.engines}; {@code null} for all
 * @param threads the search threads of all games together; {@code null} for automatic
 * @param memoryGb the memory of all engine processes together, in GB, to 0.1 GB; {@code null} for automatic
 * @param autoJoinPercent the share of both limits that games of tournaments the engines joined by themselves may
 *        use, 0 to 100; {@code null} for automatic
 * @param autoJoinPick which matching engine takes a slot of a tournament that starts: {@code first},
 *        {@code round-robin} or {@code random}; {@code null} for {@code first}
 */
@ConfigurationProperties("bestnode.limits")
public record LimitsProperties(Integer announced, Integer threads, Double memoryGb, Integer autoJoinPercent,
		String autoJoinPick) {

	/** The share of the limits auto-joined games may use where none is set. */
	public static final int AUTOMATIC_PERCENT = 50;

	/** The part of the machine's memory the automatic memory limit takes. */
	private static final double AUTOMATIC_MEMORY_SHARE = 0.75;

	private static final long MB_PER_GB = 1024;

	/** The most memory a server accepts as a limit, 16 TB. */
	private static final long MAX_MEMORY_GB = Footprint.MAX_MEMORY_MB / MB_PER_GB;

	public LimitsProperties {
		if (announced != null && announced < 1) {
			throw new IllegalArgumentException("bestnode.limits.announced must be at least 1 or empty: " + announced);
		}
		if (threads != null && threads < 1) {
			throw new IllegalArgumentException("bestnode.limits.threads must be at least 1 or empty: " + threads);
		}
		if (memoryGb != null && !(memoryGb >= 1 && memoryGb <= MAX_MEMORY_GB)) {
			throw new IllegalArgumentException(
					"bestnode.limits.memory-gb must be 1 to " + MAX_MEMORY_GB + " or empty: " + memoryGb);
		}
		if (autoJoinPercent != null && (autoJoinPercent < 0 || autoJoinPercent > 100)) {
			throw new IllegalArgumentException(
					"bestnode.limits.auto-join-percent must be 0 to 100 or empty: " + autoJoinPercent);
		}
		autoJoinPick = autoJoinPick == null || autoJoinPick.isBlank() ? null : autoJoinPick.strip();
		if (autoJoinPick != null && Limits.AutoJoinPick.of(autoJoinPick).isEmpty()) {
			throw new IllegalArgumentException(
					"bestnode.limits.auto-join-pick must be first, round-robin or random: " + autoJoinPick);
		}
		// to 0.1 GB, as the web UI shows it
		memoryGb = memoryGb == null ? null : Math.round(memoryGb * 10) / 10.0;
	}

	/** All automatic, all engines announced. */
	public static LimitsProperties automatic() {
		return new LimitsProperties(null, null, null, null, null);
	}

	/** The threads on a machine with these physical cores: as set, else the cores. */
	public int threads(int cores) {
		return threads != null ? threads : cores;
	}

	/**
	 * The memory in MB on a machine with this much: as set, else the smaller of 75 % of it and all but 1 GB (room for
	 * the client and the system on a small machine or container, F31), rounded down to whole GB, at least 1 GB.
	 */
	public long memoryMb(long machineMb) {
		if (memoryGb != null) {
			return Math.round(memoryGb * MB_PER_GB);
		}
		double automatic = Math.min(machineMb * AUTOMATIC_MEMORY_SHARE, machineMb - (double) MB_PER_GB);
		return Math.max(1, (long) (automatic / MB_PER_GB)) * MB_PER_GB;
	}

	/** The auto-join share in percent: as set, else {@value #AUTOMATIC_PERCENT}. */
	public int percent() {
		return autoJoinPercent != null ? autoJoinPercent : AUTOMATIC_PERCENT;
	}

	/** The pick: as set, else {@code first}. */
	public Limits.AutoJoinPick pick() {
		return autoJoinPick == null ? Limits.AutoJoinPick.FIRST : Limits.AutoJoinPick.of(autoJoinPick).orElseThrow();
	}

	/** The limits as the server learns them, on a machine with these cores and this memory. */
	public Limits limits(int cores, long machineMb) {
		return new Limits(threads(cores), memoryMb(machineMb), percent(), pick());
	}

	public LimitsProperties withAnnounced(Integer changed) {
		return new LimitsProperties(changed, threads, memoryGb, autoJoinPercent, autoJoinPick);
	}
}
