package ch.fahsel.bestnode.client.settings;

import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.i18n.Messages;
import ch.fahsel.bestnode.client.play.LimitsProperties;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * What the web UI edits, checked with the rules of startup: the engines, the limits and the servers.
 *
 * @param engines the engines, in configuration order
 * @param limits the hard limits (F22)
 * @param servers the servers
 * @param connectAtStart the id of the server the client connects to after it started, {@code null} for none (F25)
 * @param tray whether the client shows its icon in the tray or menu bar (F29)
 * @param serverLimits per server, the limits in force there when last connected and a pending lowering (F44)
 * @param language the language of the web UI and the tray, {@code null} for Automatic: the browser's for the web UI,
 *        the system's for the tray (F48)
 */
public record ClientSettings(List<EngineProperties.Engine> engines, LimitsProperties limits,
		List<ServersProperties.Server> servers, String connectAtStart, boolean tray, ServerLimitsProperties serverLimits,
		String language) {

	/** The length of an engine's key (F23). */
	public static final int KEY_LENGTH = 8;

	private static final String KEY_CHARACTERS = "abcdefghijklmnopqrstuvwxyz0123456789";

	private static final SecureRandom RANDOM = new SecureRandom();

	/** @throws IllegalArgumentException naming the property that breaks a rule */
	public ClientSettings {
		engines = EngineProperties.checked(engines);
		servers = new ServersProperties(servers).servers();
		connectAtStart = connectAtStart == null || connectAtStart.isBlank() ? null : connectAtStart.strip();
		serverLimits = serverLimits == null ? ServerLimitsProperties.none() : serverLimits;
		String id = connectAtStart;
		if (id != null && servers.stream().noneMatch(server -> server.id().equals(id))) {
			throw new IllegalArgumentException("bestnode.connect-at-start names no server: " + id);
		}
		language = language == null || language.isBlank() ? null : language.strip();
		if (language != null && !Messages.BUNDLED.has(language)) {
			throw new IllegalArgumentException("bestnode.language names no language file: " + language);
		}
	}

	/** Settings in the automatic language. */
	public ClientSettings(List<EngineProperties.Engine> engines, LimitsProperties limits,
			List<ServersProperties.Server> servers, String connectAtStart, boolean tray, ServerLimitsProperties serverLimits) {
		this(engines, limits, servers, connectAtStart, tray, serverLimits, null);
	}

	/** Settings that remember no limits of a server. */
	public ClientSettings(List<EngineProperties.Engine> engines, LimitsProperties limits,
			List<ServersProperties.Server> servers, String connectAtStart, boolean tray) {
		this(engines, limits, servers, connectAtStart, tray, null);
	}

	/** Settings with the tray icon shown. */
	public ClientSettings(List<EngineProperties.Engine> engines, LimitsProperties limits,
			List<ServersProperties.Server> servers, String connectAtStart) {
		this(engines, limits, servers, connectAtStart, true);
	}

	/** Settings that connect to no server by themselves. */
	public ClientSettings(List<EngineProperties.Engine> engines, LimitsProperties limits,
			List<ServersProperties.Server> servers) {
		this(engines, limits, servers, null);
	}

	/** A key no engine of this client has: {@value #KEY_LENGTH} characters {@code [a-z0-9]} (F23). */
	public String newEngineKey() {
		String key;
		do {
			key = RANDOM.ints(KEY_LENGTH, 0, KEY_CHARACTERS.length())
				.mapToObj(index -> String.valueOf(KEY_CHARACTERS.charAt(index)))
				.collect(Collectors.joining());
		}
		while (engine(key).isPresent());
		return key;
	}

	public Optional<EngineProperties.Engine> engine(String name) {
		return engines.stream().filter(engine -> engine.name().equals(name)).findFirst();
	}

	public Optional<ServersProperties.Server> server(String id) {
		return servers.stream().filter(server -> server.id().equals(id)).findFirst();
	}

	/** With the engine added at the end. */
	public ClientSettings withEngine(EngineProperties.Engine engine) {
		if (engine(engine.name()).isPresent()) {
			throw new SettingsConflictException("client.engineExists", "name", engine.name());
		}
		List<EngineProperties.Engine> changed = new ArrayList<>(engines);
		changed.add(engine);
		return new ClientSettings(changed, limits, servers, connectAtStart, tray, serverLimits, language);
	}

	/** With the engine of this name changed in place. */
	public ClientSettings withEngine(String name, UnaryOperator<EngineProperties.Engine> change) {
		engine(name).orElseThrow(() -> new SettingsNotFoundException("client.noEngine", "name", name));
		return new ClientSettings(engines.stream().map(engine -> engine.name().equals(name) ? change.apply(engine) : engine)
			.toList(), limits, servers, connectAtStart, tray, serverLimits, language);
	}

	public ClientSettings withoutEngine(String name) {
		engine(name).orElseThrow(() -> new SettingsNotFoundException("client.noEngine", "name", name));
		return new ClientSettings(engines.stream().filter(engine -> !engine.name().equals(name)).toList(), limits,
				servers, connectAtStart, tray, serverLimits, language);
	}

	/** With the server added at the end. */
	public ClientSettings withServer(ServersProperties.Server server) {
		if (server.id() != null && server(server.id()).isPresent()) {
			throw new SettingsConflictException("client.serverExists", "id", server.id());
		}
		List<ServersProperties.Server> changed = new ArrayList<>(servers);
		changed.add(server);
		return new ClientSettings(engines, limits, changed, connectAtStart, tray, serverLimits, language);
	}

	/** With the server of this id replaced. */
	public ClientSettings withServer(String id, ServersProperties.Server server) {
		server(id).orElseThrow(() -> new SettingsNotFoundException("client.noServer", "id", id));
		if (!id.equals(server.id()) && server(server.id()).isPresent()) {
			throw new SettingsConflictException("client.serverExists", "id", server.id());
		}
		return new ClientSettings(engines, limits,
				servers.stream().map(existing -> existing.id().equals(id) ? server : existing).toList(),
				id.equals(connectAtStart) ? server.id() : connectAtStart, tray, serverLimits.renamed(id, server.id()), language);
	}

	public ClientSettings withoutServer(String id) {
		server(id).orElseThrow(() -> new SettingsNotFoundException("client.noServer", "id", id));
		return new ClientSettings(engines, limits, servers.stream().filter(server -> !server.id().equals(id)).toList(),
				id.equals(connectAtStart) ? null : connectAtStart, tray, serverLimits.without(id), language);
	}

	/**
	 * With the engines in this order (F22), which must name every engine once.
	 *
	 * @throws IllegalArgumentException when it does not
	 */
	public ClientSettings withOrder(List<String> order) {
		if (order.size() != engines.size() || order.stream().distinct().count() != order.size()
				|| !order.stream().allMatch(name -> engine(name).isPresent())) {
			throw new InvalidInputException("client.order");
		}
		return new ClientSettings(order.stream().map(name -> engine(name).orElseThrow()).toList(), limits, servers,
				connectAtStart, tray, serverLimits, language);
	}

	/**
	 * With the limits set while offline (F44): a pending lowering after the running games turns into one after the
	 * running tournaments, because the owner chose to lose games only for the limits they lowered to then.
	 */
	public ClientSettings withLimitsSetOffline(LimitsProperties changed) {
		ClientSettings set = withLimits(changed);
		return changed.equals(limits) ? set : set.withServerLimits(serverLimits.afterTournaments());
	}

	public ClientSettings withLimits(LimitsProperties changed) {
		return new ClientSettings(engines, changed, servers, connectAtStart, tray, serverLimits, language);
	}

	/** Connecting after start to the server of this id, or to none with {@code null} (F25). */
	public ClientSettings withConnectAtStart(String serverId) {
		return new ClientSettings(engines, limits, servers, serverId, tray, serverLimits, language);
	}

	/** With the tray icon shown or not (F29). */
	public ClientSettings withTray(boolean shown) {
		return new ClientSettings(engines, limits, servers, connectAtStart, shown, serverLimits, language);
	}

	/** In this language, or in the automatic one with {@code null} (F48). */
	public ClientSettings withLanguage(String chosen) {
		return new ClientSettings(engines, limits, servers, connectAtStart, tray, serverLimits, chosen);
	}

	/** With the limits remembered for one server changed (F44). */
	public ClientSettings withServerLimits(ServerLimitsProperties changed) {
		return new ClientSettings(engines, limits, servers, connectAtStart, tray, changed, language);
	}
}
