package ch.fahsel.bestnode.client.process;

import java.util.List;

/** A process that ran past its timeout and was ended, with the last lines it wrote. */
public class ProcessTimeoutException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public ProcessTimeoutException(ProcessRequest request, List<String> outputTail) {
		super(request + " ran past " + request.timeout() + " and was ended. Last output:\n"
				+ String.join("\n", outputTail));
	}
}
