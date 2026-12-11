/**
 * The reactive process executor: output as a {@code Flux} of lines, stdin as a conversation, the exit
 * through {@code Process.onExit()}, a timeout, cancellation that ends the process tree, secrets masked.
 * The only place that starts a process. Adapted from the process executor of PIUS, which grew out of the
 * runner in the original enginetournament project.
 */
package ch.fahsel.bestnode.client.process;
