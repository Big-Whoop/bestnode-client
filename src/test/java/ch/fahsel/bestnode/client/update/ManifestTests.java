package ch.fahsel.bestnode.client.update;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The signed update manifest (F25, server ADR 0041): verified with BestNode's key, refused otherwise. */
class ManifestTests {

	static final String MANIFEST = """
			{"version": "0.9.0", "published": "2026-12-20T10:00:00Z", "runtime": 25, "protocol": "0.15",
			 "jar": {"url": "https://github.com/Big-Whoop/bestnode-client/releases/download/v0.9.0/bestnode-client-0.9.0.jar",
			         "sha256": "%s", "size": 41234567},
			 "appimage": {"x86_64": {"url": "https://github.com/x.AppImage", "sha256": "%s", "size": 70000000}},
			 "notes": "https://github.com/Big-Whoop/bestnode-client/releases/tag/v0.9.0"}
			""".formatted("a".repeat(64), "b".repeat(64));

	@Test
	void verifiesWithTheKey() {
		Manifest manifest = Manifest.verified(TestKeys.signed(MANIFEST, TestKeys.KEY),
				Manifest.keys(TestKeys.publicPem(TestKeys.KEY)));
		assertThat(manifest.version()).isEqualTo("0.9.0");
		assertThat(manifest.runtime()).isEqualTo(25);
		assertThat(manifest.jar().size()).isEqualTo(41234567);
		assertThat(manifest.appImages()).containsKey("x86_64");
	}

	@Test
	void refusesAnotherKeyAndAChangedField() {
		byte[] signed = TestKeys.signed(MANIFEST, TestKeys.OTHER);
		assertThatThrownBy(() -> Manifest.verified(signed, Manifest.keys(TestKeys.publicPem(TestKeys.KEY))))
			.isInstanceOf(UpdateException.class)
			.hasMessageContaining("does not verify");

		String tampered = new String(TestKeys.signed(MANIFEST, TestKeys.KEY), StandardCharsets.UTF_8)
			.replace("41234567", "41234568");
		assertThatThrownBy(() -> Manifest.verified(tampered.getBytes(StandardCharsets.UTF_8),
				Manifest.keys(TestKeys.publicPem(TestKeys.KEY))))
			.isInstanceOf(UpdateException.class)
			.hasMessageContaining("does not verify");
		assertThatThrownBy(() -> Manifest.verified("{\"version\":\"1.0.0\"}".getBytes(StandardCharsets.UTF_8),
				Manifest.keys(TestKeys.publicPem(TestKeys.KEY))))
			.hasMessageContaining("no signature");
	}

	@Test
	void countsWhenEitherOfTwoKeysSigned() {
		var keys = Manifest.keys(TestKeys.publicPem(TestKeys.KEY) + "," + TestKeys.publicPem(TestKeys.OTHER));
		assertThat(Manifest.verified(TestKeys.signed(MANIFEST, TestKeys.KEY), keys).version()).isEqualTo("0.9.0");
		assertThat(Manifest.verified(TestKeys.signed(MANIFEST, TestKeys.OTHER), keys).version()).isEqualTo("0.9.0");
	}

	@Test
	void theCompiledInKeysAreKeys() {
		assertThat(Manifest.keys(UpdateProperties.BESTNODE_KEYS)).isNotEmpty();
	}

	@Test
	void tellsANewerJavaDownToTheSecurityPatch() {
		assertThat(bringing("25.0.5.1").newerJavaThan(Runtime.Version.parse("25.0.5+2-LTS"))).isTrue();
		assertThat(bringing("25.0.5.1").newerJavaThan(Runtime.Version.parse("25.0.5.1+2-LTS"))).isFalse();
		assertThat(bringing("25.0.5.1").newerJavaThan(Runtime.Version.parse("25.0.6"))).isFalse();
		assertThat(Manifest.verified(TestKeys.signed(MANIFEST, TestKeys.KEY),
				Manifest.keys(TestKeys.publicPem(TestKeys.KEY))).newerJavaThan(Runtime.Version.parse("25"))).isFalse();
		assertThatThrownBy(() -> bringing("new")).isInstanceOf(UpdateException.class);
	}

	private static Manifest bringing(String java) {
		return Manifest.verified(TestKeys.signed(MANIFEST.replace("\"runtime\": 25,",
				"\"runtime\": 25, \"runtimeVersion\": \"" + java + "\","), TestKeys.KEY),
				Manifest.keys(TestKeys.publicPem(TestKeys.KEY)));
	}

	@Test
	void signsTheFormPythonWrites() {
		// json.dumps(m, sort_keys=True, separators=(",", ":"), ensure_ascii=False), as the release workflow signs
		String canonical = Manifest.canonical(JsonMapper.builder().build().readTree("""
				{"b": 1, "a": {"z": "é\\n\\u0001\\"", "y": true}, "signature": "dropped"}
				"""));
		assertThat(canonical).isEqualTo("{\"a\":{\"y\":true,\"z\":\"é\\n\\u0001\\\"\"},\"b\":1}");
	}

	@Test
	void comparesVersions() {
		assertThat(Versions.compare("0.10.0", "0.9.1")).isPositive();
		assertThat(Versions.compare("0.9.0-SNAPSHOT", "0.9.0")).isNegative();
		assertThat(Versions.valid("0.9.0")).isTrue();
		assertThat(Versions.valid("../x")).isFalse();
	}
}
