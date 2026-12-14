package ch.fahsel.bestnode.client.reactive;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Takes one file out of a downloaded archive (F25): {@code zip} with {@code java.util.zip}, {@code tar} and
 * {@code tar.gz} with the small reader below, or the download itself for {@code none}. Only the one entry the
 * catalogue names is written, to a path the caller chose, so nothing in the archive decides where a file goes; an
 * entry whose path is absolute or holds {@code ..}, and a link, are refused all the same. Blocking: called on the
 * local machine's virtual threads ({@link LocalMachine#unpack}).
 */
public final class Archives {

	private static final int BLOCK = 512;

	private Archives() {
	}

	/** The kinds of archive the catalogue names. */
	public enum Kind {

		/** The download is the executable. */
		NONE("none"),

		ZIP("zip"),

		TAR("tar"),

		TAR_GZ("tar.gz");

		private final String label;

		Kind(String label) {
			this.label = label;
		}

		public String label() {
			return label;
		}

		/** @throws IllegalArgumentException for a kind not listed */
		public static Kind ofLabel(String label) {
			for (Kind kind : values()) {
				if (kind.label.equals(label)) {
					return kind;
				}
			}
			throw new IllegalArgumentException("unknown archive kind " + label + "; known are none, zip, tar, tar.gz");
		}
	}

	/**
	 * Writes the entry of the archive to the target, replacing it. For {@link Kind#NONE} the archive is moved there.
	 *
	 * @throws ArchiveException when the entry is missing, unsafe or a link, or the archive is broken
	 */
	static void extract(Path archive, Kind kind, String entry, Path target) throws IOException {
		checkSafe(entry);
		switch (kind) {
			case NONE -> Files.move(archive, target, StandardCopyOption.REPLACE_EXISTING);
			case ZIP -> {
				try (var zip = new ZipInputStream(Files.newInputStream(archive))) {
					fromZip(zip, entry, target);
				}
			}
			case TAR -> {
				try (InputStream in = Files.newInputStream(archive)) {
					fromTar(in, entry, target);
				}
			}
			case TAR_GZ -> {
				try (InputStream in = new GZIPInputStream(Files.newInputStream(archive))) {
					fromTar(in, entry, target);
				}
			}
		}
	}

	private static void fromZip(ZipInputStream zip, String entry, Path target) throws IOException {
		for (ZipEntry next = zip.getNextEntry(); next != null; next = zip.getNextEntry()) {
			if (next.getName().equals(entry)) {
				if (next.isDirectory()) {
					throw new ArchiveException("the archive's entry " + entry + " is a folder");
				}
				Files.copy(zip, target, StandardCopyOption.REPLACE_EXISTING);
				return;
			}
		}
		throw new ArchiveException("the archive has no entry " + entry);
	}

	/**
	 * Reads a POSIX (ustar) tar stream up to the entry: 512-byte headers, the GNU long name ({@code L}) and the pax
	 * {@code path} record ({@code x}) included, since both can carry a long path.
	 */
	static void fromTar(InputStream in, String entry, Path target) throws IOException {
		String longName = null;
		byte[] header = new byte[BLOCK];
		while (readBlock(in, header)) {
			if (isZero(header)) {
				break;
			}
			long size = octal(header, 124, 12);
			char type = (char) header[156];
			String name = longName != null ? longName : name(header);
			longName = null;
			switch (type) {
				case 'L' -> longName = trimNul(new String(readData(in, size), StandardCharsets.UTF_8));
				case 'x' -> longName = paxPath(new String(readData(in, size), StandardCharsets.UTF_8));
				case '0', '\0', '7' -> {
					if (name.equals(entry)) {
						Files.copy(limited(in, size), target, StandardCopyOption.REPLACE_EXISTING);
						skip(in, padding(size));
						return;
					}
					skip(in, size + padding(size));
				}
				case '1', '2' -> {
					if (name.equals(entry)) {
						throw new ArchiveException("the archive's entry " + entry + " is a link");
					}
					skip(in, size + padding(size));
				}
				default -> {
					if (name.equals(entry)) {
						throw new ArchiveException("the archive's entry " + entry + " is not a file");
					}
					skip(in, size + padding(size));
				}
			}
		}
		throw new ArchiveException("the archive has no entry " + entry);
	}

	/**
	 * Refuses a path that is absolute or climbs out of its folder.
	 *
	 * @throws ArchiveException naming it
	 */
	static void checkSafe(String entry) throws ArchiveException {
		String normal = entry.replace('\\', '/');
		boolean absolute = normal.startsWith("/") || normal.matches("^[A-Za-z]:.*");
		boolean climbs = ("/" + normal + "/").contains("/../");
		if (entry.isBlank() || absolute || climbs) {
			throw new ArchiveException("the archive path " + entry + " is not safe");
		}
	}

	private static String name(byte[] header) {
		String name = string(header, 0, 100);
		boolean ustar = string(header, 257, 6).startsWith("ustar");
		String prefix = ustar ? string(header, 345, 155) : "";
		return prefix.isEmpty() ? name : prefix + "/" + name;
	}

	private static String paxPath(String records) {
		// records are "<length> <key>=<value>\n"
		for (String record : records.split("\n")) {
			int space = record.indexOf(' ');
			if (space > 0 && record.startsWith("path=", space + 1)) {
				return record.substring(space + 1 + "path=".length());
			}
		}
		return null;
	}

	private static String string(byte[] header, int offset, int length) {
		return trimNul(new String(header, offset, length, StandardCharsets.UTF_8));
	}

	private static String trimNul(String value) {
		int nul = value.indexOf('\0');
		return nul < 0 ? value : value.substring(0, nul);
	}

	private static long octal(byte[] header, int offset, int length) throws ArchiveException {
		String value = string(header, offset, length).trim();
		if (value.isEmpty()) {
			return 0;
		}
		try {
			return Long.parseLong(value, 8);
		}
		catch (NumberFormatException ex) {
			throw new ArchiveException("the archive has a broken header: size " + value.toLowerCase(Locale.ROOT));
		}
	}

	private static long padding(long size) {
		return (BLOCK - size % BLOCK) % BLOCK;
	}

	private static boolean isZero(byte[] block) {
		for (byte value : block) {
			if (value != 0) {
				return false;
			}
		}
		return true;
	}

	private static boolean readBlock(InputStream in, byte[] block) throws IOException {
		int read = in.readNBytes(block, 0, BLOCK);
		if (read == 0) {
			return false;
		}
		if (read < BLOCK) {
			throw new ArchiveException("the archive ends inside a header");
		}
		return true;
	}

	private static byte[] readData(InputStream in, long size) throws IOException {
		if (size > 1 << 20) {
			throw new ArchiveException("the archive has a header record of " + size + " bytes");
		}
		byte[] data = in.readNBytes((int) size);
		if (data.length < size) {
			throw new ArchiveException("the archive ends inside an entry");
		}
		skip(in, padding(size));
		return data;
	}

	private static void skip(InputStream in, long bytes) throws IOException {
		long left = bytes;
		while (left > 0) {
			long skipped = in.skip(left);
			if (skipped <= 0) {
				if (in.read() < 0) {
					throw new ArchiveException("the archive ends inside an entry");
				}
				skipped = 1;
			}
			left -= skipped;
		}
	}

	private static InputStream limited(InputStream in, long size) {
		return new InputStream() {

			private long left = size;

			@Override
			public int read() throws IOException {
				if (left <= 0) {
					return -1;
				}
				int value = in.read();
				if (value < 0) {
					throw new ArchiveException("the archive ends inside an entry");
				}
				left--;
				return value;
			}

			@Override
			public int read(byte[] buffer, int offset, int length) throws IOException {
				if (left <= 0) {
					return -1;
				}
				int read = in.read(buffer, offset, (int) Math.min(length, left));
				if (read < 0) {
					throw new ArchiveException("the archive ends inside an entry");
				}
				left -= read;
				return read;
			}
		};
	}

	/** An archive that cannot be unpacked safely. */
	public static final class ArchiveException extends IOException {

		private static final long serialVersionUID = 1L;

		public ArchiveException(String message) {
			super(message);
		}
	}
}
