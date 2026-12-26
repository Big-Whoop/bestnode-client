package ch.fahsel.bestnode.client.process.reactive;

import ch.fahsel.bestnode.client.process.ProcessRequest;
import ch.fahsel.bestnode.client.process.ProcessResult;
import ch.fahsel.bestnode.client.process.ProcessRunner;
import java.util.concurrent.Executors;
import java.util.function.Predicate;
import ch.fahsel.bestnode.client.reactive.SchedulerWrapper;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

/**
 * The client's {@link ProcessRunner}: every process a {@link ReactiveProcess} on virtual threads, except
 * for the read of its output, which has a platform thread of its own (ADR 1011). Closing it disposes the schedulers it
 * made itself; one handed in belongs to whoever handed it in.
 */
@SchedulerWrapper
public final class ReactiveProcessRunner implements ProcessRunner, AutoCloseable {

	/** More engines than any machine runs; a thread is made only when a process starts and goes a minute after its end. */
	private static final int MOST_PIPES = 10_000;

	private final Scheduler scheduler;

	/**
	 * Reads of a process's output. On Java 25 a virtual thread that waits in one keeps its carrier thread, and once all
	 * carriers are kept and the spare ones have been idle for 30 s, no virtual thread of the client runs any more: with
	 * the engines of held games silent, the client could neither connect again nor send them a {@code go} (ADR 1011).
	 */
	private final Scheduler pipes = Schedulers.newBoundedElastic(MOST_PIPES, 1, "engine-output", 60, true);

	private final boolean ownsScheduler;

	private final Predicate<String> withheld;

	/** A runner whose processes inherit the whole environment. */
	public ReactiveProcessRunner() {
		this(WithheldEnvironment.NONE);
	}

	/** @param withheld the inherited environment variables, by name, that no process gets */
	public ReactiveProcessRunner(Predicate<String> withheld) {
		this(Schedulers.fromExecutorService(Executors.newVirtualThreadPerTaskExecutor(), "bestnode-process"), withheld,
				true);
	}

	public ReactiveProcessRunner(Scheduler scheduler, Predicate<String> withheld) {
		this(scheduler, withheld, false);
	}

	private ReactiveProcessRunner(Scheduler scheduler, Predicate<String> withheld, boolean ownsScheduler) {
		this.scheduler = scheduler;
		this.withheld = withheld;
		this.ownsScheduler = ownsScheduler;
	}

	/** Disposes the schedulers this runner made. Called by Spring when the context closes. */
	@Override
	public void close() {
		pipes.dispose();
		if (ownsScheduler) {
			scheduler.dispose();
		}
	}

	/** Whether the scheduler is disposed, for the tests. */
	boolean isClosed() {
		return scheduler.isDisposed();
	}

	@Override
	public ReactiveProcess start(ProcessRequest request) {
		return new ReactiveProcess(request, scheduler, pipes, withheld);
	}

	@Override
	public Mono<ProcessResult> run(ProcessRequest request) {
		return Mono.defer(() -> {
			ReactiveProcess process = start(request);
			request.input().forEach(process::send);
			process.closeInput();
			return process.output().then(process.exit());
		});
	}
}
