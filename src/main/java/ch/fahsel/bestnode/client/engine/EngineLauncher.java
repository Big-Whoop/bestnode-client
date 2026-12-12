package ch.fahsel.bestnode.client.engine;

import ch.fahsel.bestnode.client.process.ProcessRequest;
import ch.fahsel.bestnode.client.process.ProcessRunner;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Prepares the configured engines, through the process executor. Starts nothing that is not configured now: the
 * catalog is asked at every launch.
 */
@Component
public class EngineLauncher {

	private final ProcessRunner processes;

	private final EngineCatalog catalog;

	public EngineLauncher(ProcessRunner processes, EngineCatalog catalog) {
		this.processes = processes;
		this.catalog = catalog;
	}

	/**
	 * The conversation with a configured engine. Its process starts when {@link Engine#run()} is subscribed to.
	 *
	 * @throws IllegalArgumentException when no engine of this name is configured
	 */
	public Engine launch(String name) {
		EngineProperties properties = catalog.engines();
		EngineProperties.Engine engine = properties.engine(name)
			.orElseThrow(() -> new IllegalArgumentException("No engine named " + name + " is configured"));
		List<String> command = new ArrayList<>();
		command.add(engine.command());
		command.addAll(engine.arguments());
		ProcessRequest request = new ProcessRequest(command, Map.of(), engine.workingDirectory(),
				Charset.forName(System.getProperty("native.encoding")), null, List.of(), Set.of());
		return new Engine(engine.name(), processes.start(request), properties.uci());
	}
}
