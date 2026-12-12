package ch.fahsel.bestnode.client.ui;

import ch.fahsel.bestnode.client.engine.Engine;
import ch.fahsel.bestnode.client.engine.EngineInfo;
import ch.fahsel.bestnode.client.engine.EngineLauncher;
import ch.fahsel.bestnode.client.engine.UciOption;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.client.settings.SettingsNotFoundException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Reads what a configured engine reports about itself, for the options form: the engine is started, runs the UCI
 * handshake without any option set, and is quit. What was read last is kept in memory, not in the settings file.
 */
@Component
class EngineOptions {

	/** Set by the client per game from the tournament (F04, protocol 0.4); not editable. */
	static final Set<String> SET_BY_THE_TOURNAMENT = Set.of("multipv", "ponder", "uci_showwdl");

	private final EngineLauncher launcher;

	private final Settings settings;

	private final Map<String, EngineInfo> read = new ConcurrentHashMap<>();

	EngineOptions(EngineLauncher launcher, Settings settings) {
		this.launcher = launcher;
		this.settings = settings;
	}

	/** Starts the engine, reads its {@code id} and options and quits it. */
	Mono<EngineInfo> read(String name) {
		return Mono.defer(() -> {
			settings.current().engine(name).orElseThrow(() -> new SettingsNotFoundException("no engine named " + name));
			Engine engine = launcher.launch(name);
			Duration quitTimeout = settings.engines().uci().quitTimeout();
			Mono<EngineInfo> info = engine.start(Map.of())
				.flatMap(reported -> Mono.fromRunnable(engine::quit)
					.then(engine.exited().timeout(quitTimeout, Mono.empty()))
					.thenReturn(reported));
			return Flux.merge(engine.run().then(Mono.<EngineInfo>empty()), info).next();
		}).doOnNext(info -> read.put(name, info));
	}

	/** What the engine reported when it was read last, if it was read since the client started. */
	Optional<EngineInfo> known(String name) {
		return Optional.ofNullable(read.get(name));
	}

	/** Forgets what was read, when the engine was removed or its executable changed. */
	void forget(String name) {
		read.remove(name);
	}

	/** Moves what was read to the engine's new name. */
	void rename(String from, String to) {
		EngineInfo info = read.remove(from);
		if (info != null) {
			read.put(to, info);
		}
	}

	/**
	 * The values to keep, checked against what the engine reported, without those equal to the engine's default,
	 * in the engine's order.
	 *
	 * @throws IllegalArgumentException when an option is unknown to the engine, does not take its value or is set
	 *         by the tournament
	 */
	static Map<String, String> toKeep(EngineInfo info, Map<String, String> wanted) {
		Map<String, String> byLowerName = new LinkedHashMap<>();
		wanted.forEach((name, value) -> byLowerName.put(name.strip().toLowerCase(Locale.ROOT), value));
		for (String name : byLowerName.keySet()) {
			if (SET_BY_THE_TOURNAMENT.contains(name)) {
				throw new IllegalArgumentException(name + " is set by the tournament");
			}
			if (info.option(name).isEmpty()) {
				throw new IllegalArgumentException(name + " is unknown to the engine");
			}
		}
		Map<String, String> keep = new LinkedHashMap<>();
		for (UciOption option : info.options()) {
			String value = byLowerName.get(option.name().toLowerCase(Locale.ROOT));
			if (value == null || option instanceof UciOption.Button) {
				continue;
			}
			String checked = option.value(value);
			if (!isDefault(option, checked)) {
				keep.put(option.name(), option instanceof UciOption.Text ? value : checked);
			}
		}
		return keep;
	}

	/** The option for the form. */
	static OptionView view(UciOption option) {
		boolean tournament = SET_BY_THE_TOURNAMENT.contains(option.name().toLowerCase(Locale.ROOT));
		return switch (option) {
			case UciOption.Check check -> new OptionView(check.name(), "check", Boolean.toString(check.defaultValue()),
					null, null, List.of(), tournament);
			case UciOption.Spin spin -> new OptionView(spin.name(), "spin", Long.toString(spin.defaultValue()), spin.min(),
					spin.max(), List.of(), tournament);
			case UciOption.Combo combo -> new OptionView(combo.name(), "combo", combo.defaultValue(), null, null,
					combo.vars(), tournament);
			case UciOption.Button button -> new OptionView(button.name(), "button", null, null, null, List.of(),
					tournament);
			case UciOption.Text text -> new OptionView(text.name(), "string", text.defaultValue(), null, null, List.of(),
					tournament);
		};
	}

	private static boolean isDefault(UciOption option, String checked) {
		return switch (option) {
			case UciOption.Check check -> Boolean.toString(check.defaultValue()).equals(checked);
			case UciOption.Spin spin -> Long.toString(spin.defaultValue()).equals(checked);
			case UciOption.Combo combo -> combo.defaultValue().equalsIgnoreCase(checked);
			case UciOption.Text text -> text.defaultValue().equals(checked)
					|| text.defaultValue().isEmpty() && checked.equals("<empty>");
			case UciOption.Button button -> true;
		};
	}

	/**
	 * An option as the form shows it.
	 *
	 * @param name as the engine reported it
	 * @param type {@code check}, {@code spin}, {@code combo}, {@code button} or {@code string}
	 * @param defaultValue the engine's default, as text; {@code null} for a button
	 * @param min a spin's minimum
	 * @param max a spin's maximum
	 * @param vars a combo's values
	 * @param tournament whether the client sets it per game from the tournament
	 */
	record OptionView(String name, String type, String defaultValue, Long min, Long max, List<String> vars,
			boolean tournament) {
	}
}
