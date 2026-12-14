package ch.fahsel.bestnode.client.selfplay;

import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.FootprintProperties;
import ch.fahsel.bestnode.client.reactive.LocalMachine;
import java.time.Duration;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Puts an engine into the properties of a test context. */
public final class FakeEnginesProperties {

	private FakeEnginesProperties() {
	}

	/** Puts the engine with a footprint measured for it (F22), so that it is announced to a server. */
	public static void register(DynamicPropertyRegistry registry, EngineProperties.Engine engine, String prefix) {
		registerUnmeasured(registry, engine, prefix);
		String binary;
		try (var machine = new LocalMachine()) {
			binary = machine.stamp(engine.command(), engine.workingDirectory()).block(Duration.ofSeconds(10));
		}
		registry.add(prefix + ".footprint.threads", () -> "1");
		registry.add(prefix + ".footprint.memory-mb", () -> "100");
		registry.add(prefix + ".footprint.measured-at", () -> "2026-12-14T03:00:00Z");
		registry.add(prefix + ".footprint.binary", () -> binary);
		registry.add(prefix + ".footprint.setup", () -> FootprintProperties.setup(engine));
	}

	/** Puts the engine without a footprint: it is not announced until it is measured (F22). */
	public static void registerUnmeasured(DynamicPropertyRegistry registry, EngineProperties.Engine engine,
			String prefix) {
		registry.add(prefix + ".name", engine::name);
		registry.add(prefix + ".command", engine::command);
		for (int i = 0; i < engine.arguments().size(); i++) {
			String argument = engine.arguments().get(i);
			registry.add(prefix + ".arguments[" + i + "]", () -> argument);
		}
		engine.options().forEach((name, value) -> registry.add(prefix + ".options[" + name + "]", () -> value));
	}
}
