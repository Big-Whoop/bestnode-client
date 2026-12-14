package ch.fahsel.bestnode.client.reactive;

import static org.assertj.core.api.Assertions.assertThat;

import io.netty.channel.DefaultEventLoop;
import io.netty.resolver.AddressResolver;
import io.netty.util.concurrent.Future;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** ADR 1006: Reactor Netty's clients resolve host names the way the operating system does. */
class LocalMachineHostNamesTests {

	@Test
	void resolvesAsTheSystemDoesOffTheEventLoop() {
		DefaultEventLoop loop = new DefaultEventLoop();
		try (LocalMachine machine = new LocalMachine()) {
			AddressResolver<InetSocketAddress> resolver = machine.hostNames().getResolver(loop);

			Future<InetSocketAddress> one = resolver.resolve(InetSocketAddress.createUnresolved("localhost", 8357));
			assertThat(one.awaitUninterruptibly(10, TimeUnit.SECONDS)).isTrue();
			assertThat(one.isSuccess()).as("%s", one.cause()).isTrue();
			assertThat(one.getNow().getAddress().isLoopbackAddress()).isTrue();
			assertThat(one.getNow().getPort()).isEqualTo(8357);

			Future<List<InetSocketAddress>> all = resolver.resolveAll(InetSocketAddress.createUnresolved("localhost", 1));
			assertThat(all.awaitUninterruptibly(10, TimeUnit.SECONDS)).isTrue();
			assertThat(all.getNow()).isNotEmpty().allMatch(address -> address.getAddress().isLoopbackAddress());

			Future<InetSocketAddress> missing = resolver
				.resolve(InetSocketAddress.createUnresolved("bestnode-missing.invalid", 443));
			assertThat(missing.awaitUninterruptibly(30, TimeUnit.SECONDS)).isTrue();
			assertThat(missing.cause()).isInstanceOf(UnknownHostException.class);
		}
		finally {
			loop.shutdownGracefully(0, 0, TimeUnit.SECONDS);
		}
	}
}
