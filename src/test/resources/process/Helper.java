import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * A stand-in process for the tests of ReactiveProcess, started with the single-file source
 * launcher: {@code java Helper.java <mode> [args]}.
 */
public class Helper {

	public static void main(String[] args) throws Exception {
		switch (args[0]) {
			case "exit" -> {
				System.out.println("one");
				System.out.println("two");
				System.out.println("three");
				System.exit(Integer.parseInt(args[1]));
			}
			case "echo" -> {
				System.out.println("ready");
				BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
				for (String line = in.readLine(); line != null && !line.equals("quit"); line = in.readLine()) {
					System.out.println("got: " + line);
				}
			}
			case "count" -> {
				BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
				System.out.println(in.lines().count() + " lines");
			}
			case "sleep" -> {
				System.out.println("sleeping");
				Thread.sleep(600_000);
			}
			case "orphan" -> {
				// a child that inherits stdout and outlives its parent, so the pipe stays open after the exit
				String java = ProcessHandle.current().info().command().orElseThrow();
				Process child = new ProcessBuilder(java, args[1], "sleep").inheritIO().start();
				System.out.println("orphan " + child.pid());
			}
			case "tree" -> {
				String java = ProcessHandle.current().info().command().orElseThrow();
				Process child = new ProcessBuilder(java, args[1], "sleep").start();
				System.out.println("self " + ProcessHandle.current().pid());
				System.out.println("child " + child.pid());
				Thread.sleep(600_000);
			}
			case "spawner" -> {
				// a child every 100 ms, each one's pid appended to the file, until the spawner is ended
				String java = ProcessHandle.current().info().command().orElseThrow();
				Path file = Path.of(args[2]);
				while (true) {
					Process child = new ProcessBuilder(java, args[1], "sleep").start();
					Files.writeString(file, child.pid() + System.lineSeparator(), StandardOpenOption.CREATE,
							StandardOpenOption.APPEND);
					System.out.println("child " + child.pid());
					Thread.sleep(100);
				}
			}
			case "env" -> {
				for (int i = 1; i < args.length; i++) {
					System.out.println(args[i] + "=" + System.getenv(args[i]));
				}
			}
			default -> throw new IllegalArgumentException(args[0]);
		}
	}
}
