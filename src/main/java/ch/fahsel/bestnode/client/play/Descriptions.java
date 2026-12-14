package ch.fahsel.bestnode.client.play;

import ch.fahsel.bestnode.client.engine.EngineInfo;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.UciOption;
import ch.fahsel.bestnode.protocol.EngineDescription;
import ch.fahsel.bestnode.protocol.Footprint;
import java.util.Optional;

/** The engine's typed options, as the protocol carries them. */
final class Descriptions {

	private Descriptions() {
	}

	/**
	 * The engine as the server learns it: its options, the {@code Threads} and {@code Hash} it plays with (as
	 * configured, else the engine's default; missing when the engine has no such option, F20) and since F22 its
	 * measured footprint.
	 *
	 * @param configured the engine's configuration, {@code null} when it is not known
	 * @param footprint its measured footprint, {@code null} when it is not measured
	 */
	static EngineDescription of(String name, EngineInfo info, EngineProperties.Engine configured,
			Footprint footprint) {
		return new EngineDescription(name, info.name(), info.author(),
				info.options().stream().map(Descriptions::option).toList(), value(info, configured, "Threads"),
				value(info, configured, "Hash"), null, null, footprint);
	}

	/** The value of a spin option as configured, else the engine's default; {@code null} when it has no such option. */
	static Long value(EngineInfo info, EngineProperties.Engine configured, String optionName) {
		Long engineDefault = info.options()
			.stream()
			.filter(option -> option.name().equalsIgnoreCase(optionName))
			.findFirst()
			.map(option -> option instanceof UciOption.Spin spin ? spin.defaultValue() : null)
			.orElse(null);
		if (engineDefault == null) {
			return null;
		}
		return configured == null ? engineDefault : configured.option(optionName).map(String::strip).flatMap(text -> {
			try {
				return Optional.of(Long.parseLong(text));
			}
			catch (NumberFormatException ex) {
				return Optional.empty();
			}
		}).orElse(engineDefault);
	}

	private static ch.fahsel.bestnode.protocol.UciOption option(UciOption option) {
		return switch (option) {
			case UciOption.Check check -> new ch.fahsel.bestnode.protocol.UciOption.Check(check.name(),
					check.defaultValue());
			case UciOption.Spin spin -> new ch.fahsel.bestnode.protocol.UciOption.Spin(spin.name(),
					spin.defaultValue(), spin.min(), spin.max());
			case UciOption.Combo combo -> new ch.fahsel.bestnode.protocol.UciOption.Combo(combo.name(),
					combo.defaultValue(), combo.vars());
			case UciOption.Button button -> new ch.fahsel.bestnode.protocol.UciOption.Button(button.name());
			case UciOption.Text text -> new ch.fahsel.bestnode.protocol.UciOption.Text(text.name(), text.defaultValue());
		};
	}
}
