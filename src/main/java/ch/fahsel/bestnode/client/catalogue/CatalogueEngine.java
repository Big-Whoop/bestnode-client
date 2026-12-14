package ch.fahsel.bestnode.client.catalogue;

import ch.fahsel.bestnode.client.reactive.Archives;
import ch.fahsel.bestnode.client.settings.Processor;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * An engine of the catalogue (F25).
 *
 * @param id its id in the catalogue, {@code [a-z0-9-]}
 * @param name its name
 * @param version the pinned version
 * @param description one sentence for newcomers
 * @param licence its SPDX licence id
 * @param licenceUrl its licence at the pinned tag
 * @param source its source at the pinned tag
 * @param recommended whether the wizard ticks it
 * @param idName what its UCI {@code id name} starts with
 * @param options the options it is configured with
 * @param builds its builds, the first that fits a machine wins
 */
public record CatalogueEngine(String id, String name, String version, String description, String licence,
		URI licenceUrl, URI source, boolean recommended, String idName, Map<String, String> options, List<Build> builds) {

	private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,30}");

	private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

	/** A shared library's file name, as the dynamic linker looks it up: {@code libnuma.so.1}. */
	private static final Pattern LIBRARY = Pattern.compile("lib[A-Za-z0-9_+-]+(\\.[A-Za-z0-9_+-]+)*\\.so(\\.[0-9]+)*");

	/** Whether the text is a catalogue id, so that it can name a folder. */
	public static boolean validId(String id) {
		return id != null && ID.matcher(id).matches();
	}

	/** @throws IllegalArgumentException naming what breaks the catalogue's rules */
	public CatalogueEngine {
		if (id == null || !ID.matcher(id).matches()) {
			throw new IllegalArgumentException("the catalogue id " + id + " is not [a-z0-9-]");
		}
		if (name == null || version == null || idName == null || licence == null || licenceUrl == null
				|| source == null) {
			throw new IllegalArgumentException(id + " needs a name, version, id-name, licence, licence-url and source");
		}
		if (version.contains("/") || version.contains("\\") || version.contains("..")) {
			throw new IllegalArgumentException(id + "'s version " + version + " cannot be a folder name");
		}
		options = options == null ? Map.of() : Map.copyOf(options);
		builds = builds == null ? List.of() : List.copyOf(builds);
		if (builds.isEmpty()) {
			throw new IllegalArgumentException(id + " has no builds");
		}
	}

	/** The builds this machine can run, best first. */
	public List<Build> fitting(Processor processor) {
		return builds.stream().filter(build -> build.fits(processor)).toList();
	}

	/** The build of this name for this machine, if the catalogue still has it. */
	public Optional<Build> build(String buildName, Processor processor) {
		return fitting(processor).stream().filter(build -> build.name().equals(buildName)).findFirst();
	}

	/**
	 * A download of the engine.
	 *
	 * @param name its name, e.g. {@code avx2} or {@code universal}
	 * @param os the systems it runs on: {@code linux}, {@code windows}, {@code macos}
	 * @param arch the architectures it runs on: {@code x86-64}, {@code arm64}
	 * @param requires the levels and features the processor needs (see {@link Processor})
	 * @param avoid the features that make another build the better choice, e.g. {@code slow-pext}
	 * @param libraries the shared libraries the program loads that a Linux system does not always have, e.g.
	 *     {@code libnuma.so.1}; a build is installed only where every one of them is found
	 * @param archive {@code none}, {@code zip}, {@code tar} or {@code tar.gz}
	 * @param url where it is downloaded from, over HTTPS
	 * @param sha256 the SHA-256 of the download, lower-case hex
	 * @param size the bytes of the download
	 * @param executable the program's path in the archive, or the file name it is saved under for {@code none}
	 */
	public record Build(String name, List<String> os, List<String> arch, List<String> requires, List<String> avoid,
			List<String> libraries, String archive, URI url, String sha256, long size, String executable) {

		/** A build that needs no shared library beyond the system's own. */
		public Build(String name, List<String> os, List<String> arch, List<String> requires, List<String> avoid,
				String archive, URI url, String sha256, long size, String executable) {
			this(name, os, arch, requires, avoid, List.of(), archive, url, sha256, size, executable);
		}

		/** @throws IllegalArgumentException naming what breaks the catalogue's rules */
		public Build {
			os = os == null ? List.of() : List.copyOf(os);
			arch = arch == null ? List.of() : List.copyOf(arch);
			requires = requires == null ? List.of() : List.copyOf(requires);
			avoid = avoid == null ? List.of() : List.copyOf(avoid);
			libraries = libraries == null ? List.of() : List.copyOf(libraries);
			if (name == null || os.isEmpty() || arch.isEmpty() || url == null || executable == null) {
				throw new IllegalArgumentException("a build needs a name, os, arch, url and executable");
			}
			if (os.stream().anyMatch(label -> Processor.Os.ofLabel(label) == Processor.Os.OTHER)
					|| arch.stream().anyMatch(label -> Processor.Arch.ofLabel(label) == Processor.Arch.OTHER)) {
				throw new IllegalArgumentException("the build " + name + " names an unknown system or architecture: "
						+ os + " " + arch);
			}
			if (libraries.stream().anyMatch(library -> !LIBRARY.matcher(library).matches())) {
				throw new IllegalArgumentException("the build " + name + " names a library that is not a file name: "
						+ libraries);
			}
			Archives.Kind.ofLabel(archive);
			if (!"https".equals(url.getScheme()) && !("http".equals(url.getScheme()) && loopback(url.getHost()))) {
				throw new IllegalArgumentException("the build " + name + " is not downloaded over HTTPS: " + url);
			}
			if (sha256 == null || !SHA256.matcher(sha256).matches()) {
				throw new IllegalArgumentException("the build " + name + " has no SHA-256");
			}
			if (size <= 0) {
				throw new IllegalArgumentException("the build " + name + " has no size");
			}
			String normal = executable.replace('\\', '/');
			if (normal.isBlank() || normal.startsWith("/") || normal.matches("^[A-Za-z]:.*")
					|| ("/" + normal + "/").contains("/../")) {
				throw new IllegalArgumentException("the build " + name + "'s executable " + executable + " is not safe");
			}
		}

		/** Whether the host is this machine; only there a build may be served over plain HTTP, in tests. */
		static boolean loopback(String host) {
			return "localhost".equals(host) || "127.0.0.1".equals(host) || "[::1]".equals(host);
		}

		/** Whether this machine can run it, and no build after it is the better choice. */
		public boolean fits(Processor processor) {
			return os.contains(processor.os().label()) && arch.contains(processor.arch().label())
					&& processor.has(requires) && avoid.stream().noneMatch(processor.features()::contains);
		}

		public Archives.Kind archiveKind() {
			return Archives.Kind.ofLabel(archive);
		}

		/** The file name the program is saved under: the last part of its path in the archive. */
		public String fileName() {
			int slash = Math.max(executable.lastIndexOf('/'), executable.lastIndexOf('\\'));
			return slash < 0 ? executable : executable.substring(slash + 1);
		}
	}
}
