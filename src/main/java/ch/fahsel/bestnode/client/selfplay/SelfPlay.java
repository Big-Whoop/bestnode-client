package ch.fahsel.bestnode.client.selfplay;

import ch.fahsel.bestnode.client.ApplicationExit;
import ch.fahsel.bestnode.client.reactive.LocalMachine;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;

/**
 * Plays the self-play game when the client starts, if it is switched on, writes it as PGN and exits: with 0
 * when the game was played to a result, with 1 when it could not be played. Stopping the client cancels the
 * game, which ends both engines.
 */
@Component
public class SelfPlay implements SmartLifecycle {

	private static final Logger LOG = LoggerFactory.getLogger(SelfPlay.class);

	private final SelfPlayProperties settings;

	private final SelfPlayGame game;

	private final LocalMachine machine;

	private final ApplicationExit exit;

	private volatile Disposable running;

	private volatile boolean started;

	public SelfPlay(SelfPlayProperties settings, SelfPlayGame game, LocalMachine machine, ApplicationExit exit) {
		this.settings = settings;
		this.game = game;
		this.machine = machine;
		this.exit = exit;
	}

	@Override
	public void start() {
		started = true;
		if (!settings.enabled()) {
			LOG.info("Self-play is off (bestnode.selfplay.enabled)");
			return;
		}
		running = playAndWrite().subscribe(file -> {
			LOG.info("The game is in {}", file);
			exit.exit(0);
		}, error -> {
			LOG.error("Self-play failed", error);
			exit.exit(1);
		});
	}

	@Override
	public void stop() {
		started = false;
		Disposable subscription = running;
		if (subscription != null) {
			subscription.dispose();
		}
	}

	@Override
	public boolean isRunning() {
		return started;
	}

	private Mono<Path> playAndWrite() {
		return game.play()
			.flatMap(record -> machine.hostName()
				.flatMap(site -> machine.write(settings.pgnDirectory().resolve(Pgn.fileName(record)), Pgn.text(record, site))));
	}
}
