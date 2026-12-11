package ch.fahsel.bestnode.client.reactive;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks one of the few classes that hand work to a scheduler or touch a JDK concurrency type at the edge,
 * where blocking I/O exists only as blocking calls: process pipes and files. The architecture rules allow
 * {@code subscribeOn}, {@code publishOn}, {@code Schedulers}, executors and futures in these classes only.
 * Adding the annotation to another class is a decision and gets an ADR.
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface SchedulerWrapper {
}
