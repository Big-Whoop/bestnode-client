package ch.fahsel.bestnode.client.settings;

import ch.fahsel.bestnode.client.engine.AutoJoinProperties;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.FootprintProperties;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import tools.jackson.dataformat.yaml.YAMLMapper;
import tools.jackson.dataformat.yaml.YAMLWriteFeature;

/**
 * Writes the settings as YAML in the client's own property format, so that the client reads the file at startup
 * like any configuration file and a person can still edit it.
 */
final class SettingsYaml {

	/** Option names Spring binds as written; any other name goes in brackets, {@code "[Skill Level]"}. */
	private static final Pattern PLAIN_KEY = Pattern.compile("[A-Za-z0-9-]+");

	private static final Pattern WHOLE_NUMBER = Pattern.compile("-?[0-9]{1,18}");

	private static final YAMLMapper YAML = YAMLMapper.builder()
		.disable(YAMLWriteFeature.WRITE_DOC_START_MARKER)
		.enable(YAMLWriteFeature.MINIMIZE_QUOTES)
		.enable(YAMLWriteFeature.ALWAYS_QUOTE_NUMBERS_AS_STRINGS)
		.build();

	private SettingsYaml() {
	}

	static String write(ClientSettings settings) {
		Map<String, Object> bestnode = new LinkedHashMap<>();
		bestnode.put("engines", settings.engines().stream().map(SettingsYaml::engine).toList());
		Map<String, Object> limits = new LinkedHashMap<>();
		if (settings.limits().announced() != null) {
			limits.put("announced", settings.limits().announced());
		}
		// empty limits stay automatic; the key is left out (F22)
		putIfSet(limits, "threads", settings.limits().threads());
		putIfSet(limits, "memory-gb", settings.limits().memoryGb());
		putIfSet(limits, "auto-join-percent", settings.limits().autoJoinPercent());
		putIfSet(limits, "auto-join-pick", settings.limits().autoJoinPick());
		bestnode.put("limits", limits);
		bestnode.put("servers", settings.servers().stream().map(SettingsYaml::server).toList());
		putIfSet(bestnode, "connect-at-start", settings.connectAtStart());
		if (!settings.serverLimits().serverLimits().isEmpty()) {
			bestnode.put("server-limits", settings.serverLimits().serverLimits().stream().map(SettingsYaml::serverLimits).toList());
		}
		if (!settings.tray()) {
			// shown is the default; only switching it off is written (F29)
			bestnode.put("tray", Map.of("enabled", false));
		}
		// Automatic is the default and is left out (F48)
		putIfSet(bestnode, "language", settings.language());
		return "# Written by the BestNode client's web UI. It may be edited by hand while the client is not running;\n"
				+ "# comments are not kept.\n" + YAML.writeValueAsString(Map.of("bestnode", bestnode));
	}

	private static Map<String, Object> engine(EngineProperties.Engine engine) {
		Map<String, Object> map = new LinkedHashMap<>();
		map.put("name", engine.name());
		if (engine.displayName() != null) {
			map.put("display-name", engine.displayName());
		}
		map.put("enabled", engine.enabled());
		map.put("command", engine.command());
		map.put("arguments", engine.arguments());
		if (engine.workingDirectory() != null) {
			map.put("working-directory", engine.workingDirectory().toString());
		}
		Map<String, Object> options = new LinkedHashMap<>();
		engine.options().forEach((name, value) -> options.put(key(name), value(value)));
		map.put("options", options);
		if (engine.autoJoin() != null) {
			map.put("auto-join", autoJoin(engine.autoJoin()));
		}
		if (engine.footprint() != null) {
			map.put("footprint", footprint(engine.footprint()));
		}
		if (engine.catalogue() != null) {
			Map<String, Object> catalogue = new LinkedHashMap<>();
			catalogue.put("id", engine.catalogue().id());
			catalogue.put("version", engine.catalogue().version());
			putIfSet(catalogue, "build", engine.catalogue().build());
			putIfSet(catalogue, "previous", engine.catalogue().previous());
			putIfSet(catalogue, "previous-version", engine.catalogue().previousVersion());
			map.put("catalogue", catalogue);
		}
		return map;
	}

	/** Only what is set: a missing value means "any" (F21). */
	private static Map<String, Object> autoJoin(AutoJoinProperties autoJoin) {
		Map<String, Object> map = new LinkedHashMap<>();
		map.put("enabled", autoJoin.enabled());
		putIfSet(map, "variants", autoJoin.variants().isEmpty() ? null : autoJoin.variants());
		putIfSet(map, "min-seconds-per-side", autoJoin.minSecondsPerSide());
		putIfSet(map, "max-seconds-per-side", autoJoin.maxSecondsPerSide());
		putIfSet(map, "max-multi-pv", autoJoin.maxMultiPv());
		putIfSet(map, "ponder", autoJoin.ponder());
		putIfSet(map, "formats", autoJoin.formats().isEmpty() ? null : autoJoin.formats());
		putIfSet(map, "max-games", autoJoin.maxGames());
		putIfSet(map, "owners", autoJoin.owners().isEmpty() ? null : autoJoin.owners());
		putIfSet(map, "move-time", autoJoin.joinsMoveTime() ? null : Boolean.FALSE);
		return map;
	}

	private static Map<String, Object> footprint(FootprintProperties footprint) {
		Map<String, Object> map = new LinkedHashMap<>();
		map.put("threads", footprint.threads());
		map.put("memory-mb", footprint.memoryMb());
		putIfSet(map, "measured-at", footprint.measuredAt() == null ? null : footprint.measuredAt().toString());
		map.put("estimated", footprint.estimated());
		putIfSet(map, "binary", footprint.binary());
		putIfSet(map, "setup", footprint.setup());
		return map;
	}

	private static void putIfSet(Map<String, Object> map, String key, Object value) {
		if (value != null) {
			map.put(key, value);
		}
	}

	private static Map<String, Object> server(ServersProperties.Server server) {
		Map<String, Object> map = new LinkedHashMap<>();
		map.put("id", server.id());
		map.put("url", server.url().toString());
		if (server.name() != null) {
			map.put("name", server.name());
		}
		if (server.token() != null) {
			map.put("token", server.token());
		}
		map.put("connect-timeout", duration(server.connectTimeout()));
		return map;
	}

	/** The limits in force on a server and a pending lowering there (F44). */
	private static Map<String, Object> serverLimits(ServerLimitsProperties.ServerLimits limits) {
		Map<String, Object> map = new LinkedHashMap<>();
		map.put("server", limits.server());
		map.put("threads", limits.threads());
		map.put("memory-mb", limits.memoryMb());
		map.put("auto-join-percent", limits.autoJoinPercent());
		putIfSet(map, "lowering", limits.lowering());
		putIfSet(map, "tournaments", limits.tournaments().isEmpty() ? null : limits.tournaments());
		return map;
	}

	static String key(String optionName) {
		return PLAIN_KEY.matcher(optionName).matches() ? optionName : "[" + optionName + "]";
	}

	private static Object value(String value) {
		// only where the number reads back as the same text: a string option "007" stays a string
		if (WHOLE_NUMBER.matcher(value).matches() && value.length() < 19
				&& Long.toString(Long.parseLong(value)).equals(value)) {
			return Long.parseLong(value);
		}
		if (value.equals("true") || value.equals("false")) {
			return Boolean.parseBoolean(value);
		}
		return value;
	}

	private static String duration(Duration duration) {
		return duration.toMillis() % 1000 == 0 ? duration.toSeconds() + "s" : duration.toMillis() + "ms";
	}
}
