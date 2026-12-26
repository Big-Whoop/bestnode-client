package ch.fahsel.bestnode.client.update;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A release's signed {@code update.json} (F25, server ADR 0041), once its signature verified.
 * <p>
 * The signature is Ed25519 over the manifest's canonical form without its {@code signature} field: keys sorted,
 * no spaces, UTF-8, strings escaped as JSON requires and nothing else, which is what Python's
 * {@code json.dumps(m, sort_keys=True, separators=(",", ":"), ensure_ascii=False)} writes. Only objects, strings,
 * whole numbers and booleans are accepted.
 *
 * @param version the release's version, {@code 0.9.0}
 * @param published when it was published
 * @param runtime the Java feature version it needs
 * @param java the Java version the release's installations bring along, {@code null} in older
 *        releases (server ADR 0069)
 * @param protocol the protocol version it speaks
 * @param jar the client jar
 * @param appImages the Linux AppImages by architecture ({@code x86_64}, {@code aarch64}), for a new runtime
 * @param notes the release notes
 */
public record Manifest(String version, Instant published, int runtime, Runtime.Version java, String protocol,
		Download jar, Map<String, Download> appImages, URI notes) {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

	/** The most a manifest may have. */
	static final int MAX_BYTES = 64 * 1024;

	/**
	 * The manifest in the bytes, if its signature verifies with one of the keys.
	 *
	 * @throws UpdateException naming what is wrong with it
	 */
	static Manifest verified(byte[] bytes, List<PublicKey> keys) {
		JsonNode root;
		try {
			root = JSON.readTree(bytes);
		}
		catch (JacksonException ex) {
			throw new UpdateException("the update manifest is no JSON: " + ex.getOriginalMessage(), ex);
		}
		if (root == null || !root.isObject() || !root.path("signature").isString()) {
			throw new UpdateException("the update manifest has no signature");
		}
		byte[] signature;
		try {
			signature = Base64.getDecoder().decode(root.get("signature").asString());
		}
		catch (IllegalArgumentException ex) {
			throw new UpdateException("the update manifest's signature is not Base64", ex);
		}
		StringBuilder canonical = new StringBuilder();
		write(root, canonical, true);
		byte[] signed = canonical.toString().getBytes(StandardCharsets.UTF_8);
		if (keys.stream().noneMatch(key -> signedBy(key, signed, signature))) {
			throw new UpdateException("the update manifest's signature does not verify");
		}
		return of(root);
	}

	private static boolean signedBy(PublicKey key, byte[] signed, byte[] signature) {
		try {
			Signature verifier = Signature.getInstance("Ed25519");
			verifier.initVerify(key);
			verifier.update(signed);
			return verifier.verify(signature);
		}
		catch (GeneralSecurityException ex) {
			// a signature of the wrong length is no signature of this key
			return false;
		}
	}

	/** The public update keys, separated by commas, each its PEM text or its Base64. */
	static List<PublicKey> keys(String text) {
		return Arrays.stream(text.split(",")).map(Manifest::key).toList();
	}

	private static PublicKey key(String text) {
		String base64 = text.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
		try {
			return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder()
				.decode(base64)));
		}
		catch (GeneralSecurityException | IllegalArgumentException ex) {
			throw new IllegalArgumentException("bestnode.update.public-key is no Ed25519 public key", ex);
		}
	}

	/** The canonical form, as signed. */
	static String canonical(JsonNode node) {
		StringBuilder out = new StringBuilder();
		write(node, out, true);
		return out.toString();
	}

	private static void write(JsonNode node, StringBuilder out, boolean top) {
		if (node.isObject()) {
			List<String> names = new ArrayList<>(node.propertyNames());
			names.sort(null);
			out.append('{');
			boolean first = true;
			for (String name : names) {
				if (top && name.equals("signature")) {
					continue;
				}
				if (!first) {
					out.append(',');
				}
				first = false;
				string(name, out);
				out.append(':');
				write(node.get(name), out, false);
			}
			out.append('}');
		}
		else if (node.isString()) {
			string(node.asString(), out);
		}
		else if (node.isIntegralNumber()) {
			out.append(node.bigIntegerValue());
		}
		else if (node.isBoolean()) {
			out.append(node.asBoolean());
		}
		else {
			throw new UpdateException("the update manifest has a value that is not signed canonically: " + node);
		}
	}

	private static void string(String text, StringBuilder out) {
		out.append('"');
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			switch (c) {
				case '"' -> out.append("\\\"");
				case '\\' -> out.append("\\\\");
				case '\n' -> out.append("\\n");
				case '\r' -> out.append("\\r");
				case '\t' -> out.append("\\t");
				case '\b' -> out.append("\\b");
				case '\f' -> out.append("\\f");
				default -> {
					if (c < 0x20) {
						out.append(String.format("\\u%04x", (int) c));
					}
					else {
						out.append(c);
					}
				}
			}
		}
		out.append('"');
	}

	private static Manifest of(JsonNode root) {
		String version = root.path("version").asString(null);
		if (!Versions.valid(version)) {
			throw new UpdateException("the update manifest names no valid version: " + version);
		}
		Instant published;
		try {
			published = Instant.parse(root.path("published").asString(""));
		}
		catch (java.time.format.DateTimeParseException ex) {
			throw new UpdateException("the update manifest's published is no time", ex);
		}
		int runtime = root.path("runtime").asInt(0);
		if (runtime < 21) {
			throw new UpdateException("the update manifest names no Java runtime");
		}
		Map<String, Download> appImages = new java.util.TreeMap<>();
		JsonNode images = root.path("appimage");
		for (String arch : images.propertyNames()) {
			appImages.put(arch, download(images.get(arch), "appimage." + arch));
		}
		return new Manifest(version, published, runtime, java(root.path("runtimeVersion").asString(null)), root.path("protocol").asString(""),
				download(root.path("jar"), "jar"), Map.copyOf(appImages),
				Optional.ofNullable(root.path("notes").asString(null)).map(URI::create).orElse(null));
	}

	private static Runtime.Version java(String text) {
		try {
			return text == null ? null : Runtime.Version.parse(text);
		}
		catch (IllegalArgumentException ex) {
			throw new UpdateException("the update manifest's runtimeVersion is no Java version: " + text, ex);
		}
	}

	/** Whether the release's installations bring a newer Java than the running one, down to the security patch. */
	boolean newerJavaThan(Runtime.Version running) {
		return java != null && Arrays.compare(numbers(java), numbers(running)) > 0;
	}

	/** The version numbers alone, without the build and what vendors append to it. */
	private static int[] numbers(Runtime.Version version) {
		return version.version().stream().mapToInt(Integer::intValue).toArray();
	}

	private static Download download(JsonNode node, String name) {
		String url = node.path("url").asString(null);
		String sha256 = node.path("sha256").asString(null);
		long size = node.path("size").asLong(0);
		if (url == null || sha256 == null || !SHA256.matcher(sha256).matches() || size <= 0) {
			throw new UpdateException("the update manifest's " + name + " needs a url, a sha256 and a size");
		}
		URI uri = URI.create(url);
		if (!"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme())) {
			throw new UpdateException("the update manifest's " + name + " is not an http or https URL: " + url);
		}
		return new Download(uri, sha256, size);
	}

	/**
	 * A file of the release.
	 *
	 * @param url where it is
	 * @param sha256 its SHA-256 in lower-case hex
	 * @param size its bytes
	 */
	public record Download(URI url, String sha256, long size) {
	}
}
