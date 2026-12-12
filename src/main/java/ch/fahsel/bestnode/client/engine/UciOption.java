package ch.fahsel.bestnode.client.engine;

import java.util.List;
import java.util.Locale;

/**
 * An option an engine reported in its {@code option} lines, typed. {@link #value} checks a wanted value
 * against the type and returns it as it goes into {@code setoption}.
 */
public sealed interface UciOption {

	/** The name as the engine reported it. UCI names are not case sensitive. */
	String name();

	/**
	 * The value as it is sent, checked against the option.
	 *
	 * @throws IllegalArgumentException when the value does not fit
	 */
	String value(String wanted);

	/** {@code type check}: true or false. */
	record Check(String name, boolean defaultValue) implements UciOption {

		@Override
		public String value(String wanted) {
			String value = wanted.strip().toLowerCase(Locale.ROOT);
			if (!value.equals("true") && !value.equals("false")) {
				throw new IllegalArgumentException(name + " is a check option and takes true or false, not " + wanted);
			}
			return value;
		}
	}

	/** {@code type spin}: a whole number from min to max. */
	record Spin(String name, long defaultValue, long min, long max) implements UciOption {

		@Override
		public String value(String wanted) {
			long value;
			try {
				value = Long.parseLong(wanted.strip());
			}
			catch (NumberFormatException ex) {
				throw new IllegalArgumentException(name + " is a spin option and takes a whole number, not " + wanted, ex);
			}
			if (value < min || value > max) {
				throw new IllegalArgumentException(name + " takes " + min + " to " + max + ", not " + value);
			}
			return Long.toString(value);
		}
	}

	/** {@code type combo}: one of its vars. */
	record Combo(String name, String defaultValue, List<String> vars) implements UciOption {

		public Combo {
			vars = List.copyOf(vars);
		}

		@Override
		public String value(String wanted) {
			return vars.stream().filter(variant -> variant.equalsIgnoreCase(wanted.strip())).findFirst()
				.orElseThrow(() -> new IllegalArgumentException(name + " takes one of " + vars + ", not " + wanted));
		}
	}

	/** {@code type button}: pressed, it takes no value; the client does not press buttons. */
	record Button(String name) implements UciOption {

		@Override
		public String value(String wanted) {
			throw new IllegalArgumentException(name + " is a button and cannot be set");
		}
	}

	/** {@code type string}: any text on one line. */
	record Text(String name, String defaultValue) implements UciOption {

		@Override
		public String value(String wanted) {
			if (wanted.contains("\n") || wanted.contains("\r")) {
				throw new IllegalArgumentException(name + " takes one line, the value has a line break");
			}
			return wanted.isEmpty() ? "<empty>" : wanted;
		}
	}
}
