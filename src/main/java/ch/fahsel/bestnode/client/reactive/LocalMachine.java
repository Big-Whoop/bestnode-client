package ch.fahsel.bestnode.client.reactive;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.Executors;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

/**
 * The blocking calls on this machine other than the processes' pipes: writing a file and asking for the host
 * name. They run on virtual threads (ADR 1002). Closing it, as Spring does with the context, disposes them.
 */
@SchedulerWrapper
@Component
public final class LocalMachine implements AutoCloseable {

	private final Scheduler scheduler = Schedulers.fromExecutorService(Executors.newVirtualThreadPerTaskExecutor(),
			"bestnode-local");

	/** Writes a new file, with the directories it needs; fails if the file exists. Emits its path. */
	public Mono<Path> write(Path file, String content) {
		return Mono.fromCallable(() -> {
			Path parent = file.toAbsolutePath().getParent();
			if (parent != null) {
				Files.createDirectories(parent);
			}
			return Files.writeString(file, content, StandardOpenOption.CREATE_NEW);
		}).subscribeOn(scheduler);
	}

	/** This machine's name, {@code ?} when it has none it can tell. */
	public Mono<String> hostName() {
		return Mono.fromCallable(LocalMachine::lookUpHostName).subscribeOn(scheduler);
	}

	@Override
	public void close() {
		scheduler.dispose();
	}

	private static String lookUpHostName() {
		try {
			return InetAddress.getLocalHost().getHostName();
		}
		catch (UnknownHostException ex) {
			return "?";
		}
	}
}
