package ch.fahsel.bestnode.client.ui;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

/**
 * The last {@value #SIZE} log events at INFO and above of the client's own packages, for the status page, and
 * each new one as it is logged.
 */
@Component
class LogTail implements DisposableBean {

	static final int SIZE = 200;

	private static final String PACKAGE = "ch.fahsel.bestnode.client";

	private final Deque<Line> lines = new ArrayDeque<>();

	private final Sinks.Many<Line> added = Sinks.many().multicast().directBestEffort();

	private final Appender appender = new Appender();

	LogTail() {
		if (LoggerFactory.getLogger(PACKAGE) instanceof Logger logger) {
			appender.setContext(logger.getLoggerContext());
			appender.setName("bestnode-ui");
			appender.start();
			logger.addAppender(appender);
		}
	}

	/** The lines kept now, oldest first. */
	List<Line> lines() {
		synchronized (lines) {
			return new ArrayList<>(lines);
		}
	}

	/** Every line logged from now on. */
	Flux<Line> added() {
		return added.asFlux();
	}

	@Override
	public void destroy() {
		if (LoggerFactory.getLogger(PACKAGE) instanceof Logger logger) {
			logger.detachAppender(appender);
		}
		appender.stop();
	}

	private void add(ILoggingEvent event) {
		String logger = event.getLoggerName();
		Line line = new Line(Instant.ofEpochMilli(event.getTimeStamp()), event.getLevel().toString(),
				logger.substring(logger.lastIndexOf('.') + 1), event.getFormattedMessage());
		synchronized (lines) {
			lines.addLast(line);
			while (lines.size() > SIZE) {
				lines.removeFirst();
			}
			added.tryEmitNext(line);
		}
	}

	/**
	 * A log event.
	 *
	 * @param time when it was logged
	 * @param level its level
	 * @param logger the simple name of the class that logged it
	 * @param message its message
	 */
	record Line(Instant time, String level, String logger, String message) {
	}

	private final class Appender extends AppenderBase<ILoggingEvent> {

		@Override
		protected void append(ILoggingEvent event) {
			if (event.getLevel().isGreaterOrEqual(Level.INFO)) {
				add(event);
			}
		}
	}
}
