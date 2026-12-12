package ch.fahsel.bestnode.client.selfplay;

import ch.fahsel.bestnode.client.engine.EngineProperties;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Puts an engine into the properties of a test context. */
public final class FakeEnginesProperties {

	private FakeEnginesProperties() {
	}

	public static void register(DynamicPropertyRegistry registry, EngineProperties.Engine engine, String prefix) {
		registry.add(prefix + ".name", engine::name);
		registry.add(prefix + ".command", engine::command);
		for (int i = 0; i < engine.arguments().size(); i++) {
			String argument = engine.arguments().get(i);
			registry.add(prefix + ".arguments[" + i + "]", () -> argument);
		}
		engine.options().forEach((name, value) -> registry.add(prefix + ".options[" + name + "]", () -> value));
	}
}
