package ch.fahsel.bestnode.client.update;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** A test update key, and manifests signed with it as the release workflow signs them. */
final class TestKeys {

	static final KeyPair KEY = generate();

	static final KeyPair OTHER = generate();

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private TestKeys() {
	}

	/** The public half as {@code openssl pkey -pubout} prints it. */
	static String publicPem(KeyPair pair) {
		return "-----BEGIN PUBLIC KEY-----\n" + Base64.getMimeEncoder().encodeToString(pair.getPublic().getEncoded())
				+ "\n-----END PUBLIC KEY-----\n";
	}

	/** The manifest with its signature by the key. */
	static byte[] signed(String json, KeyPair pair) {
		try {
			ObjectNode root = (ObjectNode) JSON.readTree(json);
			Signature signer = Signature.getInstance("Ed25519");
			signer.initSign(pair.getPrivate());
			signer.update(Manifest.canonical(root).getBytes(StandardCharsets.UTF_8));
			root.put("signature", Base64.getEncoder().encodeToString(signer.sign()));
			return JSON.writeValueAsBytes((JsonNode) root);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static KeyPair generate() {
		try {
			return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
