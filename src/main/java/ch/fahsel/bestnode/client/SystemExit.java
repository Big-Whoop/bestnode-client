package ch.fahsel.bestnode.client;

import org.springframework.stereotype.Component;

/** The client's {@link ApplicationExit}: {@link System#exit}, which runs Spring's shutdown hook. */
@Component
class SystemExit implements ApplicationExit {

	@Override
	public void exit(int code) {
		System.exit(code);
	}
}
