package ch.fahsel.bestnode.client.reactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.zip.Deflater;
import org.junit.jupiter.api.Test;

class TrayImagesTests {

	/** Three pixels per row, one row per filter type, so that each filter is undone once. */
	private static final int[][] PIXELS = {
			{0xff102030, 0x80405060, 0x00000000},
			{0xfffefdfc, 0xff010203, 0x7f7f7f7f},
			{0x11223344, 0x55667788, 0x99aabbcc},
			{0xffffffff, 0xff000000, 0xffff0000},
			{0x01020304, 0xfffefdfc, 0x80808080}};

	@Test
	void readsTheFourPicturesWithoutAwt() {
		List<TrayImages.Picture> pictures = TrayImages.read();

		assertThat(pictures).extracting(TrayImages.Picture::width).containsExactly(16, 32, 48, 64);
		assertThat(pictures).allSatisfy(picture -> {
			assertThat(picture.height()).isEqualTo(picture.width());
			assertThat(picture.argb()).hasSize(picture.width() * picture.height());
			assertThat(Arrays.stream(picture.argb()).anyMatch(argb -> argb >>> 24 == 0xff)).isTrue();
		});
	}

	@Test
	void undoesEveryFilterOfRgba() throws IOException {
		TrayImages.Picture picture = TrayImages.decode(png(PIXELS, true));

		assertThat(picture.width()).isEqualTo(3);
		assertThat(picture.height()).isEqualTo(5);
		for (int y = 0; y < PIXELS.length; y++) {
			for (int x = 0; x < 3; x++) {
				assertThat(Integer.toHexString(picture.argb()[y * 3 + x])).isEqualTo(Integer.toHexString(PIXELS[y][x]));
			}
		}
	}

	@Test
	void readsRgbAsOpaque() throws IOException {
		TrayImages.Picture picture = TrayImages.decode(png(PIXELS, false));

		assertThat(Integer.toHexString(picture.argb()[1])).isEqualTo("ff405060");
		assertThat(Integer.toHexString(picture.argb()[14])).isEqualTo("ff808080");
	}

	@Test
	void writesPixmapsInNetworkOrder() {
		byte[] bytes = TrayImages.networkOrder(new TrayImages.Picture(1, 1, new int[] {0x80102030}));

		assertThat(bytes).containsExactly(0x80, 0x10, 0x20, 0x30);
	}

	@Test
	void refusesWhatIsNotAPng() {
		assertThatThrownBy(() -> TrayImages.decode("GIF89a and more".getBytes(StandardCharsets.US_ASCII)))
			.isInstanceOf(IOException.class)
			.hasMessage("not a PNG");
	}

	/** Encodes the pixels with filter type y on row y, the way an encoder would. */
	private static byte[] png(int[][] pixels, boolean alpha) {
		int channels = alpha ? 4 : 3;
		int stride = pixels[0].length * channels;
		ByteArrayOutputStream raw = new ByteArrayOutputStream();
		byte[] previous = new byte[stride];
		for (int y = 0; y < pixels.length; y++) {
			byte[] row = new byte[stride];
			for (int x = 0; x < pixels[y].length; x++) {
				int argb = pixels[y][x];
				row[x * channels] = (byte) (argb >> 16);
				row[x * channels + 1] = (byte) (argb >> 8);
				row[x * channels + 2] = (byte) argb;
				if (alpha) {
					row[x * channels + 3] = (byte) (argb >>> 24);
				}
			}
			raw.write(y);
			for (int i = 0; i < stride; i++) {
				int left = i >= channels ? row[i - channels] & 0xff : 0;
				int up = previous[i] & 0xff;
				int upLeft = i >= channels ? previous[i - channels] & 0xff : 0;
				int predicted = switch (y) {
					case 0 -> 0;
					case 1 -> left;
					case 2 -> up;
					case 3 -> (left + up) / 2;
					default -> paeth(left, up, upLeft);
				};
				raw.write((row[i] - predicted) & 0xff);
			}
			previous = row;
		}
		Deflater deflater = new Deflater();
		deflater.setInput(raw.toByteArray());
		deflater.finish();
		byte[] buffer = new byte[4096];
		int length = deflater.deflate(buffer);
		deflater.end();

		ByteBuffer header = ByteBuffer.allocate(13).putInt(pixels[0].length).putInt(pixels.length);
		header.put((byte) 8).put((byte) (alpha ? 6 : 2)).put((byte) 0).put((byte) 0).put((byte) 0);
		ByteArrayOutputStream png = new ByteArrayOutputStream();
		png.writeBytes(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'});
		chunk(png, "IHDR", header.array());
		chunk(png, "IDAT", Arrays.copyOf(buffer, length));
		chunk(png, "IEND", new byte[0]);
		return png.toByteArray();
	}

	private static void chunk(ByteArrayOutputStream png, String type, byte[] data) {
		png.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
		png.writeBytes(type.getBytes(StandardCharsets.US_ASCII));
		png.writeBytes(data);
		png.writeBytes(new byte[4]);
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
