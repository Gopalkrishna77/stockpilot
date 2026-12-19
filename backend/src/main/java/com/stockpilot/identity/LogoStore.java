package com.stockpilot.identity;

import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.stockpilot.shared.ApiException;

/**
 * Checks, shrinks and stores logos. Uploads are judged by their content, not their name, and
 * are always re-drawn as a fresh PNG, which drops anything hidden in the original file.
 */
@Component
class LogoStore {

	static final int MAX_UPLOAD_BYTES = 256 * 1024;
	private static final int MAX_SOURCE_PIXELS_PER_SIDE = 4000;
	private static final int MAX_WIDTH = 800;
	private static final int MAX_HEIGHT = 400;
	private static final Set<String> ACCEPTED_FORMATS = Set.of("png", "jpeg");

	private final JdbcClient jdbc;

	LogoStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	boolean exists(UUID organizationId) {
		return jdbc.sql("SELECT count(*) FROM organization_logo WHERE organization_id = :org")
			.param("org", organizationId)
			.query(Integer.class)
			.single() > 0;
	}

	Optional<byte[]> read(UUID organizationId) {
		return jdbc.sql("SELECT data FROM organization_logo WHERE organization_id = :org")
			.param("org", organizationId)
			.query(byte[].class)
			.optional();
	}

	void save(UUID organizationId, byte[] upload) {
		byte[] png = toSafePng(upload);
		jdbc.sql("""
				INSERT INTO organization_logo (organization_id, content_type, data, updated_at)
				VALUES (:org, 'image/png', :data, now())
				ON CONFLICT (organization_id) DO UPDATE SET data = EXCLUDED.data, updated_at = now()
				""").param("org", organizationId).param("data", png).update();
	}

	boolean delete(UUID organizationId) {
		return jdbc.sql("DELETE FROM organization_logo WHERE organization_id = :org")
			.param("org", organizationId)
			.update() > 0;
	}

	static byte[] toSafePng(byte[] upload) {
		if (upload.length == 0) {
			throw invalid("Choose an image file.");
		}
		if (upload.length > MAX_UPLOAD_BYTES) {
			throw ApiException.field(HttpStatus.PAYLOAD_TOO_LARGE, "file_too_large", "file",
					"That file is too large. Use one under 256 KB.");
		}
		try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(upload))) {
			Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
			if (input == null || !readers.hasNext()) {
				throw invalid("Use a PNG or JPEG image.");
			}
			ImageReader reader = readers.next();
			try {
				if (!ACCEPTED_FORMATS.contains(reader.getFormatName().toLowerCase(java.util.Locale.ROOT))) {
					throw invalid("Use a PNG or JPEG image.");
				}
				reader.setInput(input, true, true);
				// Check the size from the header before decoding, so a tiny file cannot expand into a huge image.
				int width = reader.getWidth(0);
				int height = reader.getHeight(0);
				if (width > MAX_SOURCE_PIXELS_PER_SIDE || height > MAX_SOURCE_PIXELS_PER_SIDE) {
					throw invalid("That image is too large. Use one under 4000 pixels on each side.");
				}
				return encode(shrink(reader.read(0)));
			}
			finally {
				reader.dispose();
			}
		}
		catch (IOException | RuntimeException ex) {
			if (ex instanceof ApiException api) {
				throw api;
			}
			throw invalid("That image could not be read. Try saving it again as PNG or JPEG.");
		}
	}

	private static BufferedImage shrink(BufferedImage source) {
		double scale = Math.min(1.0,
				Math.min((double) MAX_WIDTH / source.getWidth(), (double) MAX_HEIGHT / source.getHeight()));
		int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
		int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
		BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		var graphics = result.createGraphics();
		try {
			graphics.drawImage(source.getScaledInstance(width, height, Image.SCALE_SMOOTH), 0, 0, null);
		}
		finally {
			graphics.dispose();
		}
		return result;
	}

	private static byte[] encode(BufferedImage image) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, "png", out);
		return out.toByteArray();
	}

	private static ApiException invalid(String message) {
		return ApiException.field(HttpStatus.BAD_REQUEST, "invalid_image", "file", message);
	}
}
