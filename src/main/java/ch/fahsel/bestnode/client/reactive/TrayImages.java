package ch.fahsel.bestnode.client.reactive;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * The pictures of the tray icon (F29): the BestNode favicon at 16, 32 and 48 px and the app icon at 64 px, copies of
 * the files in {@code branding/png}. They are decoded here, without AWT: on Linux any AWT image class loads the
 * desktop libraries that the AppImage's runtime does not find everywhere (ADR 1007, 1008). Only the PNGs these files
 * are, 8-bit RGB or RGBA without interlacing, are read. Reading them blocks; the trays call it on their own threads.
 */
final class TrayImages {

	/** A picture: its size and its pixels as ARGB, row by row from the top. */
	record Picture(int width, int height, int[] argb) {
	}

	private static final List<String> FILES = List.of("bestnode-favicon-16.png", "bestnode-favicon-32.png",
			"bestnode-favicon-48.png", "bestnode-app-icon-64.png");

	private static final byte[] SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};

	private static final int RGB = 2;

	private static final int RGBA = 6;

	private TrayImages() {
	}

	/** The pictures, smallest first. */
	static List<Picture> read() {
		List<Picture> pictures = new ArrayList<>();
		for (String file : FILES) {
			try (InputStream in = TrayImages.class.getResourceAsStream("/tray/" + file)) {
				if (in == null) {
					throw new UncheckedIOException(new IOException("the tray picture " + file + " is missing"));
				}
				pictures.add(decode(in.readAllBytes()));
			}
			catch (IOException ex) {
				throw new UncheckedIOException(ex);
			}
		}
		return pictures;
	}

	/** The picture as AWT draws it: for Windows and macOS only. */
	static BufferedImage image(Picture picture) {
		BufferedImage image = new BufferedImage(picture.width(), picture.height(), BufferedImage.TYPE_INT_ARGB);
		image.setRGB(0, 0, picture.width(), picture.height(), picture.argb(), 0, picture.width());
		return image;
	}

	/**
	 * The picture as a StatusNotifierItem's pixmap wants it: ARGB32 in network byte order, row by row from the top.
	 */
	static byte[] networkOrder(Picture picture) {
		ByteBuffer pixels = ByteBuffer.allocate(picture.argb().length * 4);
		for (int argb : picture.argb()) {
			pixels.putInt(argb);
		}
		return pixels.array();
	}

	/** Decodes a PNG of 8-bit RGB or RGBA without interlacing. */
	static Picture decode(byte[] png) throws IOException {
		ByteBuffer in = ByteBuffer.wrap(png);
		byte[] signature = new byte[SIGNATURE.length];
		in.get(signature);
		if (!Arrays.equals(signature, SIGNATURE)) {
			throw new IOException("not a PNG");
		}
		int width = 0;
		int height = 0;
		int channels = 0;
		ByteArrayOutputStream compressed = new ByteArrayOutputStream();
		while (in.remaining() >= 12) {
			int length = in.getInt();
			byte[] type = new byte[4];
			in.get(type);
			byte[] data = new byte[length];
			in.get(data);
			in.getInt(); // the CRC; the file is part of the jar
			String name = new String(type, StandardCharsets.US_ASCII);
			if (name.equals("IHDR")) {
				ByteBuffer header = ByteBuffer.wrap(data);
				width = header.getInt();
				height = header.getInt();
				int depth = header.get();
				int colour = header.get();
				header.get(); // compression, always deflate
				header.get(); // filter method, always adaptive
				int interlace = header.get();
				if (depth != 8 || (colour != RGB && colour != RGBA) || interlace != 0) {
					throw new IOException("only 8-bit RGB or RGBA PNGs without interlacing are read");
				}
				channels = colour == RGBA ? 4 : 3;
			}
			else if (name.equals("IDAT")) {
				compressed.write(data);
			}
			else if (name.equals("IEND")) {
				break;
			}
		}
		if (channels == 0) {
			throw new IOException("the PNG has no header");
		}
		byte[] raw = inflate(compressed.toByteArray(), height * (1 + width * channels));
		return new Picture(width, height, unfilter(raw, width, height, channels));
	}

	private static byte[] inflate(byte[] compressed, int size) throws IOException {
		Inflater inflater = new Inflater();
		try {
			inflater.setInput(compressed);
			byte[] raw = new byte[size];
			int read = 0;
			while (read < size && !inflater.finished()) {
				int n = inflater.inflate(raw, read, size - read);
				if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
					break;
				}
				read += n;
			}
			if (read != size) {
				throw new IOException("the PNG's pixels are cut short");
			}
			return raw;
		}
		catch (DataFormatException ex) {
			throw new IOException("the PNG's pixels are damaged", ex);
		}
		finally {
			inflater.end();
		}
	}

	/** Undoes the filter of each row (PNG's five filter types) and packs the pixels as ARGB. */
	private static int[] unfilter(byte[] raw, int width, int height, int channels) throws IOException {
		int stride = width * channels;
		byte[] previous = new byte[stride];
		byte[] row = new byte[stride];
		int[] argb = new int[width * height];
		for (int y = 0; y < height; y++) {
			int start = y * (stride + 1);
			int filter = raw[start];
			System.arraycopy(raw, start + 1, row, 0, stride);
			for (int i = 0; i < stride; i++) {
				int left = i >= channels ? row[i - channels] & 0xff : 0;
				int up = previous[i] & 0xff;
				int upLeft = i >= channels ? previous[i - channels] & 0xff : 0;
				int add = switch (filter) {
					case 0 -> 0;
					case 1 -> left;
					case 2 -> up;
					case 3 -> (left + up) / 2;
					case 4 -> paeth(left, up, upLeft);
					default -> throw new IOException("unknown PNG filter " + filter);
				};
				row[i] = (byte) (row[i] + add);
			}
			for (int x = 0; x < width; x++) {
				int at = x * channels;
				int alpha = channels == 4 ? row[at + 3] & 0xff : 0xff;
				argb[y * width + x] = alpha << 24 | (row[at] & 0xff) << 16 | (row[at + 1] & 0xff) << 8 | row[at + 2] & 0xff;
			}
			byte[] swap = previous;
			previous = row;
			row = swap;
		}
		return argb;
	}

	private static int paeth(int left, int up, int upLeft) {
		int estimate = left + up - upLeft;
		int toLeft = Math.abs(estimate - left);
		int toUp = Math.abs(estimate - up);
		int toUpLeft = Math.abs(estimate - upLeft);
		if (toLeft <= toUp && toLeft <= toUpLeft) {
			return left;
		}
		return toUp <= toUpLeft ? up : upLeft;
	}
}
