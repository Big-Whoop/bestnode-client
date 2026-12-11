package ch.fahsel.bestnode.client.process;

import java.util.List;

/**
 * How a process ended.
 *
 * @param exitCode the exit code
 * @param outputTail the last lines of its output, secrets masked, for an error message
 */
public record ProcessResult(int exitCode, List<String> outputTail) {

	public ProcessResult {
		outputTail = List.copyOf(outputTail);
	}

	/** The output tail as one text, newline separated. */
	public String tail() {
		return String.join("\n", outputTail);
	}
}
