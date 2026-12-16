package ch.fahsel.bestnode.client.reactive;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The one entry each system reads at login (F25). */
class LoginItemsTests {

	private static final Path HOME = Path.of("/home/anna");

	@Test
	void knowsTheLauncherOnlyFromAnInstaller() {
		assertThat(LoginItems.launcher(Map.of("APPIMAGE", "/home/anna/BestNode.AppImage"), null))
			.contains(Path.of("/home/anna/BestNode.AppImage"));
		assertThat(LoginItems.launcher(Map.of(), "/opt/bestnode/bin/BestNode")).contains(Path.of("/opt/bestnode/bin/BestNode"));
		assertThat(LoginItems.launcher(Map.of(), null)).isEmpty();
	}

	@Test
	void writesADesktopEntryOnLinux() {
		assertThat(LoginItems.file(LoginItems.Platform.LINUX, HOME, Map.of()))
			.contains(Path.of("/home/anna/.config/autostart/bestnode-client.desktop"));
		assertThat(LoginItems.file(LoginItems.Platform.LINUX, HOME, Map.of("XDG_CONFIG_HOME", "/cfg")))
			.contains(Path.of("/cfg/autostart/bestnode-client.desktop"));
		assertThat(LoginItems.content(LoginItems.Platform.LINUX, Path.of("/home/anna/My Apps/BestNode.AppImage")))
			.contains("Exec=\"/home/anna/My Apps/BestNode.AppImage\" --bestnode.ui.open-browser=false")
			.contains("Type=Application");
		assertThat(LoginItems.desktopQuoted("/a/$b%c")).isEqualTo("\"/a/\\$b%%c\"");
	}

	@Test
	void writesALaunchAgentOnMacOs() {
		assertThat(LoginItems.file(LoginItems.Platform.MACOS, HOME, Map.of()))
			.contains(Path.of("/home/anna/Library/LaunchAgents/ch.fahsel.bestnode.client.plist"));
		assertThat(LoginItems.content(LoginItems.Platform.MACOS, Path.of("/Applications/BestNode.app/Contents/MacOS/BestNode")))
			.contains("<string>/Applications/BestNode.app/Contents/MacOS/BestNode</string>")
			.contains("<string>--bestnode.ui.open-browser=false</string>")
			.contains("<key>RunAtLoad</key>");
	}

	@Test
	void writesARunValueOnWindows() {
		assertThat(LoginItems.file(LoginItems.Platform.WINDOWS, HOME, Map.of())).isEmpty();
		assertThat(LoginItems.content(LoginItems.Platform.WINDOWS, Path.of("C:/Program Files/BestNode/BestNode.exe")))
			.endsWith("BestNode.exe\" --bestnode.ui.open-browser=false")
			.startsWith("\"");
	}

	@Test
	void readsBackTheProgramAnEntryStarts() {
		Path linux = Path.of("/home/anna/My $Apps/100%/BestNode Client/bin/BestNode Client");
		assertThat(LoginItems.target(LoginItems.Platform.LINUX, LoginItems.content(LoginItems.Platform.LINUX, linux)))
			.contains(linux);
		Path mac = Path.of("/Applications/BestNode & Co.app/Contents/MacOS/BestNode Client");
		assertThat(LoginItems.target(LoginItems.Platform.MACOS, LoginItems.content(LoginItems.Platform.MACOS, mac)))
			.contains(mac);
		Path windows = Path.of("/Users/anna/AppData/Local/BestNode Client/BestNode Client.exe");
		assertThat(LoginItems.target(LoginItems.Platform.WINDOWS,
				LoginItems.content(LoginItems.Platform.WINDOWS, windows)))
			.contains(windows);
		assertThat(LoginItems.target(LoginItems.Platform.LINUX, "[Desktop Entry]\nExec=bestnode\n")).isEmpty();
		assertThat(LoginItems.target(LoginItems.Platform.WINDOWS, "bestnode.exe")).isEmpty();
		assertThat(LoginItems.target(LoginItems.Platform.MACOS, "<plist/>")).isEmpty();
	}

	@Test
	void readsTheEntryFile(@TempDir Path folder) throws Exception {
		Path file = folder.resolve("bestnode-client.desktop");
		assertThat(LoginItems.read(LoginItems.Platform.LINUX, Optional.of(file))).isEmpty();
		Files.writeString(file, "Exec=x");
		assertThat(LoginItems.read(LoginItems.Platform.LINUX, Optional.of(file))).contains("Exec=x");
	}

	@Test
	void namesTheSystems() {
		assertThat(LoginItems.Platform.of("Windows 11")).contains(LoginItems.Platform.WINDOWS);
		assertThat(LoginItems.Platform.of("Mac OS X")).contains(LoginItems.Platform.MACOS);
		assertThat(LoginItems.Platform.of("Linux")).contains(LoginItems.Platform.LINUX);
		assertThat(LoginItems.Platform.of("FreeBSD")).isEmpty();
	}
}
