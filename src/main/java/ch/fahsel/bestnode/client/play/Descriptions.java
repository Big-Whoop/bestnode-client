package ch.fahsel.bestnode.client.play;

import ch.fahsel.bestnode.client.engine.EngineInfo;
import ch.fahsel.bestnode.client.engine.UciOption;
import ch.fahsel.bestnode.protocol.EngineDescription;

/** The engine's typed options, as the protocol carries them. */
final class Descriptions {

	private Descriptions() {
	}

	static EngineDescription of(String name, EngineInfo info) {
		return new EngineDescription(name, info.name(), info.author(),
				info.options().stream().map(Descriptions::option).toList());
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
