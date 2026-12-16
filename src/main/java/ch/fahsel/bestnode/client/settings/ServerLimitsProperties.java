package ch.fahsel.bestnode.client.settings;

import ch.fahsel.bestnode.protocol.Limits;
import ch.fahsel.bestnode.protocol.Lowering;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code bestnode.server-limits}: per server, the limits that were in force there when the client was last
 * connected, and the lowering that is pending there (F44, ADR 0060 of bestnode-server). The limits the owner set,
 * {@code bestnode.limits}, are the target of a pending lowering; these are the limits before it. So a restart or a
 * reconnect continues the lowering, and limits lowered while the client was offline become a lowering after the
 * running tournaments instead of a silent withdrawal.
 *
 * @param serverLimits one entry per server the client connected to, by server id
 */
@ConfigurationProperties("bestnode")
public record ServerLimitsProperties(@DefaultValue List<ServerLimits> serverLimits) {

	public ServerLimitsProperties {
		serverLimits = List.copyOf(serverLimits);
		Set<String> servers = new HashSet<>();
		for (int i = 0; i < serverLimits.size(); i++) {
			String property = "bestnode.server-limits[" + i + "]";
			ServerLimits each = serverLimits.get(i);
			each.check(property);
			if (!servers.add(each.server())) {
				throw new IllegalArgumentException(property + ".server: " + each.server() + " is configured twice");
			}
		}
	}

	/** None remembered. */
	public static ServerLimitsProperties none() {
		return new ServerLimitsProperties(List.of());
	}

	public Optional<ServerLimits> of(String server) {
		return serverLimits.stream().filter(each -> each.server().equals(server)).findFirst();
	}

	/** With the entry of its server replaced, or added. */
	public ServerLimitsProperties with(ServerLimits changed) {
		return new ServerLimitsProperties(Stream
			.concat(serverLimits.stream().filter(each -> !each.server().equals(changed.server())), Stream.of(changed))
			.toList());
	}

	/**
	 * With every lowering after the running games turned into one after the running tournaments (F44): for limits set
	 * again while offline, which the owner agreed to lose nothing for.
	 */
	public ServerLimitsProperties afterTournaments() {
		return new ServerLimitsProperties(serverLimits.stream()
			.map(each -> "after-games".equals(each.lowering()) ? new ServerLimits(each.server(), each.threads(),
					each.memoryMb(), each.autoJoinPercent(), "after-tournaments", List.of()) : each)
			.toList());
	}

	/** Without the entry of this server. */
	public ServerLimitsProperties without(String server) {
		return new ServerLimitsProperties(serverLimits.stream().filter(each -> !each.server().equals(server)).toList());
	}

	/** With the entry of a server that got a new id under that id. */
	public ServerLimitsProperties renamed(String from, String to) {
		if (from.equals(to)) {
			return this;
		}
		return new ServerLimitsProperties(serverLimits.stream()
			.filter(each -> !each.server().equals(to))
			.map(each -> each.server().equals(from) ? each.on(to) : each)
			.toList());
	}

	/**
	 * One server's limits.
	 *
	 * @param server the server's id
	 * @param threads the threads in force there when last connected, or before the pending lowering
	 * @param memoryMb the memory in MB, likewise
	 * @param autoJoinPercent the auto-join share in percent, likewise
	 * @param lowering {@code after-games} or {@code after-tournaments} while a lowering to {@code bestnode.limits} is
	 *        pending there, else {@code null}
	 * @param tournaments the names of the tournaments a lowering after the running tournaments waits for
	 */
	public record ServerLimits(String server, Integer threads, Long memoryMb, Integer autoJoinPercent, String lowering,
			@DefaultValue List<String> tournaments) {

		public ServerLimits {
			server = server == null || server.isBlank() ? null : server.strip();
			lowering = lowering == null || lowering.isBlank() ? null : lowering.strip();
			tournaments = tournaments == null ? List.of() : List.copyOf(tournaments);
		}

		/** The limits in force when connected last, nothing pending. */
		public static ServerLimits inForce(String server, Limits limits) {
			return new ServerLimits(server, limits.threads(), limits.memoryMb(), limits.autoJoinPercent(), null, List.of());
		}

		/** A lowering pending from these limits. */
		public static ServerLimits lowering(String server, Limits from, Lowering lowering) {
			return new ServerLimits(server, from.threads(), from.memoryMb(), from.autoJoinPercent(),
					value(lowering.when()),
					lowering.tournaments() == null ? List.of()
							: lowering.tournaments().stream().map(Lowering.Tournament::name).toList());
		}

		void check(String property) {
			if (server == null) {
				throw new IllegalArgumentException(property + ".server must not be blank");
			}
			if (threads == null || threads < 1 || memoryMb == null || memoryMb < 1 || autoJoinPercent == null
					|| autoJoinPercent < 0 || autoJoinPercent > 100) {
				throw new IllegalArgumentException(
						property + " needs threads and memory-mb of at least 1 and auto-join-percent 0 to 100");
			}
			if (lowering != null && when().isEmpty()) {
				throw new IllegalArgumentException(property + ".lowering must be after-games or after-tournaments: "
						+ lowering);
			}
		}

		/** The limits, with this pick. */
		public Limits limits(Limits.AutoJoinPick pick) {
			return new Limits(threads, memoryMb, autoJoinPercent, pick);
		}

		/** When the pending lowering is done, if one is pending. */
		public Optional<Lowering.When> when() {
			if (lowering == null) {
				return Optional.empty();
			}
			return switch (lowering) {
				case "after-games" -> Optional.of(Lowering.When.AFTER_GAMES);
				case "after-tournaments" -> Optional.of(Lowering.When.AFTER_TOURNAMENTS);
				default -> Optional.empty();
			};
		}

		ServerLimits on(String id) {
			return new ServerLimits(id, threads, memoryMb, autoJoinPercent, lowering, tournaments);
		}

		static String value(Lowering.When when) {
			return switch (when) {
				case AFTER_GAMES -> "after-games";
				case AFTER_TOURNAMENTS -> "after-tournaments";
				case NOW -> throw new IllegalArgumentException("a lowering now is never pending");
			};
		}
	}
}
