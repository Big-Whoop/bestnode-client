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
 * The client's {@link ProcessRunner}: every process a {@link ReactiveProcess} on virtual threads. Closing it
 * disposes the scheduler it made itself; one handed in belongs to whoever handed it in.
 */
@SchedulerWrapper
public final class ReactiveProcessRunner implements ProcessRunner, AutoCloseable {

	private final Scheduler scheduler;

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

	/** Disposes the scheduler, if this runner made it. Called by Spring when the context closes. */
	@Override
	public void close() {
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
		return new ReactiveProcess(request, scheduler, withheld);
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
