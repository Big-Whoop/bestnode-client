package ch.fahsel.bestnode.client.reactive;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import reactor.core.publisher.Hooks;

/**
 * Fails every test during which Reactor dropped a signal: a value or an error that arrived after its stream
 * had ended is a bug that otherwise only shows in a log. Registered for every test through
 * {@code META-INF/services} and {@code junit.jupiter.extensions.autodetection.enabled}.
 */
public final class DroppedSignalsExtension implements BeforeEachCallback, AfterEachCallback {

	private final List<String> dropped = new CopyOnWriteArrayList<>();

	@Override
	public void beforeEach(ExtensionContext context) {
		dropped.clear();
		Hooks.onNextDropped(value -> dropped.add("onNext dropped: " + value));
		Hooks.onErrorDropped(error -> dropped.add("onError dropped: " + error));
	}

	@Override
	public void afterEach(ExtensionContext context) {
		Hooks.resetOnNextDropped();
		Hooks.resetOnErrorDropped();
		if (!dropped.isEmpty()) {
			throw new AssertionError("Reactor dropped signals during " + context.getDisplayName() + ": " + dropped);
		}
	}
}
