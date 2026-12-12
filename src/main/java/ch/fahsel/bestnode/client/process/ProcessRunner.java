package ch.fahsel.bestnode.client.process;

import reactor.core.publisher.Mono;

/** Starts processes. The only way the client starts one: engines run through it. */
public interface ProcessRunner {

	/**
	 * Prepares a process for a conversation: read its output, send lines, close its input. The
	 * process starts when {@link RunningProcess#output()} is subscribed to.
	 */
	RunningProcess start(ProcessRequest request);

	/**
	 * Runs a process to its end once subscribed: sends {@link ProcessRequest#input()}, closes
	 * stdin, and emits the exit code and the tail of the output. Any exit code is emitted, the
	 * caller decides what counts as success. Fails when the process cannot start or runs past its
	 * timeout, if it has one. Cancelling ends the process and everything it started.
	 */
	Mono<ProcessResult> run(ProcessRequest request);
}
