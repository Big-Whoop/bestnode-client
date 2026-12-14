package ch.fahsel.bestnode.client.process;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** A process in conversation. Single use: one subscriber to {@link #output()}, one process. */
public interface RunningProcess {

	/**
	 * Standard output and standard error, merged, line by line. Subscribing starts the process.
	 * The stream completes when the process has exited. Cancelling the subscription ends the
	 * process and everything it started.
	 */
	Flux<String> output();

	/** Sends one line to stdin. Lines sent before the process has started are kept in order. */
	void send(String line);

	/** Closes stdin, for processes that read until the end of their input. */
	void closeInput();

	/** The process's id, once it has started (F22: its footprint is measured by it). */
	Mono<Long> pid();

	/** The exit code and the output tail, once the process has exited. */
	Mono<ProcessResult> exit();
}
