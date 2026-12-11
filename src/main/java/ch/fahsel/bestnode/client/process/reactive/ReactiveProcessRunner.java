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

/** The client's {@link ProcessRunner}: every process a {@link ReactiveProcess} on virtual threads. */
@SchedulerWrapper
public final class ReactiveProcessRunner implements ProcessRunner {

	private final Scheduler scheduler;

	private final Predicate<String> withheld;

	/** A runner whose processes inherit the whole environment. */
	public ReactiveProcessRunner() {
		this(WithheldEnvironment.NONE);
	}

	/** @param withheld the inherited environment variables, by name, that no process gets */
	public ReactiveProcessRunner(Predicate<String> withheld) {
		this(Schedulers.fromExecutorService(Executors.newVirtualThreadPerTaskExecutor(), "bestnode-process"), withheld);
	}

	public ReactiveProcessRunner(Scheduler scheduler, Predicate<String> withheld) {
		this.scheduler = scheduler;
		this.withheld = withheld;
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
