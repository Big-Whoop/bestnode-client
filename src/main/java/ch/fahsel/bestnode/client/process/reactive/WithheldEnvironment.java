package ch.fahsel.bestnode.client.process.reactive;

import java.util.List;
import java.util.function.Predicate;

/**
 * The inherited environment variables a started process does not get, by name, ignoring case as Windows does. A
 * name ending in {@code *} stands for every variable that starts with what is before it. What a request sets itself
 * is put in afterwards and stays, whatever its name.
 *
 * @param names the names and prefixes, {@code bestnode.process.withheld-environment}
 */
public record WithheldEnvironment(List<String> names) implements Predicate<String> {

	/** Withholds nothing: a process inherits the whole environment. */
	public static final WithheldEnvironment NONE = new WithheldEnvironment(List.of());

	public WithheldEnvironment {
		names = List.copyOf(names);
	}

	@Override
	public boolean test(String variable) {
		return names.stream().anyMatch(name -> name.endsWith("*")
				? variable.regionMatches(true, 0, name, 0, name.length() - 1)
				: variable.equalsIgnoreCase(name));
	}
}
