package ch.fahsel.bestnode.client.update;

/**
 * Compares release versions such as {@code 0.9.0} and {@code 0.10.1} part by part as numbers; a version with a
 * suffix ({@code 0.9.0-SNAPSHOT}) comes before the same version without it. The launcher has the same rule.
 */
public final class Versions {

	private Versions() {
	}

	public static int compare(String left, String right) {
		String[] a = core(left).split("\\.");
		String[] b = core(right).split("\\.");
		for (int i = 0; i < Math.max(a.length, b.length); i++) {
			long x = i < a.length ? number(a[i]) : 0;
			long y = i < b.length ? number(b[i]) : 0;
			if (x != y) {
				return Long.compare(x, y);
			}
		}
		return Boolean.compare(!left.contains("-"), !right.contains("-"));
	}

	/** Whether the text can name a folder of the app folder: digits, dots and a suffix of letters and digits. */
	public static boolean valid(String version) {
		return version != null && version.matches("[0-9]{1,4}(\\.[0-9]{1,4}){1,3}(-[A-Za-z0-9.]{1,20})?");
	}

	private static String core(String version) {
		int dash = version.indexOf('-');
		return dash < 0 ? version : version.substring(0, dash);
	}

	private static long number(String part) {
		try {
			return Long.parseLong(part);
		}
		catch (NumberFormatException ex) {
			return -1;
		}
	}
}
