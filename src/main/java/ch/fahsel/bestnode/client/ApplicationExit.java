package ch.fahsel.bestnode.client;

/** Ends the client with an exit code, once its work is done. */
public interface ApplicationExit {

	/** Ends the client: the shutdown hook closes the application context, then the JVM ends with the code. */
	void exit(int code);
}
