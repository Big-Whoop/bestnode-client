package ch.fahsel.bestnode.client.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import ch.fahsel.bestnode.client.reactive.SchedulerWrapper;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.lang.ArchRule;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.stream.BaseStream;
import org.springframework.context.Lifecycle;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * The reactive working rules of {@code CLAUDE.md}, as ArchUnit rules. A rule, or an exception in it, is
 * changed only by a decision with an ADR, never to make a build green.
 */
final class ReactiveRules {

	/** Calls that make a thread wait, by the type that declares them and their names. */
	private static final Map<Class<?>, Set<String>> WAITING_CALLS = Map.ofEntries(
			Map.entry(Mono.class, Set.of("block", "blockOptional", "toFuture")),
			Map.entry(Flux.class, Set.of("blockFirst", "blockLast", "toIterable", "toStream", "toFuture")),
			Map.entry(Thread.class, Set.of("sleep", "join")),
			Map.entry(Future.class, Set.of("get", "join")),
			Map.entry(Process.class, Set.of("waitFor")),
			Map.entry(Object.class, Set.of("wait")),
			Map.entry(CountDownLatch.class, Set.of("await")),
			Map.entry(Semaphore.class, Set.of("acquire", "acquireUninterruptibly")),
			Map.entry(Lock.class, Set.of("lock", "lockInterruptibly")),
			Map.entry(Condition.class, Set.of("await", "awaitNanos", "awaitUninterruptibly", "awaitUntil")),
			Map.entry(BlockingQueue.class, Set.of("take", "put")));

	/** Calls that wait only in their overload with a timeout. */
	private static final Map<Class<?>, Set<String>> WAITING_CALLS_WITH_A_TIMEOUT = Map.of(
			BlockingQueue.class, Set.of("poll", "offer"));

	/** Calls that create or start a thread of our own. */
	private static final Set<String> THREAD_FACTORIES = Set.of("startVirtualThread", "ofVirtual", "ofPlatform");

	/** Rule 1: nothing waits. Main code composes with operators instead of blocking a thread. */
	static final ArchRule NOTHING_WAITS = noClasses().should().callMethodWhere(DescribedPredicate.describe(
			"a call that waits: block, join, get, waitFor, sleep and their kin", ReactiveRules::waits))
		.because("a blocking call inside a reactive pipeline stalls unrelated work (CLAUDE.md, \"Nothing waits\")");

	/** Rule 2: Reactor is the only asynchronous model; JDK concurrency only at the edge, in a wrapper. */
	static final ArchRule ONLY_REACTOR_IS_ASYNCHRONOUS = noClasses().that()
		.areNotAnnotatedWith(SchedulerWrapper.class)
		.should()
		.dependOnClassesThat()
		.areAssignableTo(Executor.class)
		.orShould()
		.dependOnClassesThat()
		.areAssignableTo(CompletableFuture.class)
		.orShould()
		.dependOnClassesThat()
		.areAssignableTo(ForkJoinPool.class)
		.orShould()
		.dependOnClassesThat()
		.areAssignableTo(ThreadFactory.class)
		.orShould()
		.callConstructorWhere(DescribedPredicate.describe("a new Thread",
				call -> call.getTargetOwner().isAssignableTo(Thread.class)))
		.orShould()
		.callMethodWhere(DescribedPredicate.describe("a thread of our own or a parallel stream",
				ReactiveRules::startsAThreadOrAParallelStream))
		.because("a cancel does not travel through executors, futures or threads of our own and would leave work, "
				+ "or an engine process, running (CLAUDE.md, \"Reactor only\")");

	/** Rule 2: no Spring scheduling or async annotations either. */
	static final ArchRule NO_ASYNC_OR_SCHEDULED = methods().should()
		.notBeAnnotatedWith("org.springframework.scheduling.annotation.Async")
		.andShould()
		.notBeAnnotatedWith("org.springframework.scheduling.annotation.Scheduled")
		.because("timers are Mono.delay and Flux.interval, so that a cancel reaches them")
		.allowEmptyShould(true);

	/** Rule 2: the same annotations on a class. */
	static final ArchRule NO_ASYNC_OR_SCHEDULED_CLASSES = classes().should()
		.notBeAnnotatedWith("org.springframework.scheduling.annotation.Async")
		.andShould()
		.notBeAnnotatedWith("org.springframework.scheduling.annotation.Scheduled")
		.because("timers are Mono.delay and Flux.interval, so that a cancel reaches them");

	/** Rule 3: a hand-off to a scheduler happens only in a named wrapper. */
	static final ArchRule HANDS_OFF_ONLY_IN_WRAPPERS = noClasses().that()
		.areNotAnnotatedWith(SchedulerWrapper.class)
		.should()
		.callMethodWhere(DescribedPredicate.describe("subscribeOn or publishOn", ReactiveRules::handsOff))
		.orShould()
		.dependOnClassesThat()
		.belongToAnyOf(Schedulers.class)
		.because("where work changes threads must stay findable (CLAUDE.md, \"Hand-off only in wrappers\")");

	/** Rule 4: subscribe is called only in the start of a Lifecycle; everything else is a branch of a stream. */
	static final ArchRule SUBSCRIBED_ONLY_IN_THE_START_OF_A_LIFECYCLE = noClasses().should()
		.callMethodWhere(DescribedPredicate.describe("subscribe outside the start of a Lifecycle",
				ReactiveRules::subscribesOutsideALifecycleStart))
		.because("a subscription nobody holds cannot be cancelled (CLAUDE.md, \"Subscribe only in a Lifecycle\")");

	private ReactiveRules() {
	}

	private static boolean waits(JavaMethodCall call) {
		JavaClass owner = call.getTargetOwner();
		String name = call.getName();
		boolean timed = call.getTarget().getRawParameterTypes().stream().anyMatch(type -> type.isEquivalentTo(TimeUnit.class));
		return WAITING_CALLS.entrySet().stream()
			.anyMatch(entry -> owner.isAssignableTo(entry.getKey()) && entry.getValue().contains(name))
				|| timed && WAITING_CALLS_WITH_A_TIMEOUT.entrySet().stream()
					.anyMatch(entry -> owner.isAssignableTo(entry.getKey()) && entry.getValue().contains(name));
	}

	private static boolean startsAThreadOrAParallelStream(JavaMethodCall call) {
		JavaClass owner = call.getTargetOwner();
		String name = call.getName();
		return owner.isAssignableTo(Thread.class) && THREAD_FACTORIES.contains(name)
				|| owner.isAssignableTo(Thread.Builder.class)
				|| owner.isAssignableTo(Collection.class) && name.equals("parallelStream")
				|| owner.isAssignableTo(BaseStream.class) && name.equals("parallel");
	}

	private static boolean handsOff(JavaMethodCall call) {
		JavaClass owner = call.getTargetOwner();
		return (owner.isAssignableTo(Mono.class) || owner.isAssignableTo(Flux.class))
				&& Set.of("subscribeOn", "publishOn").contains(call.getName());
	}

	private static boolean subscribesOutsideALifecycleStart(JavaMethodCall call) {
		JavaClass owner = call.getTargetOwner();
		boolean subscribe = (owner.isAssignableTo(Mono.class) || owner.isAssignableTo(Flux.class))
				&& call.getName().equals("subscribe");
		boolean inLifecycleStart = call.getOrigin().getName().equals("start")
				&& call.getOriginOwner().isAssignableTo(Lifecycle.class);
		return subscribe && !inLifecycleStart;
	}
}
