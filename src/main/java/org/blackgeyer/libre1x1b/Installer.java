package org.blackgeyer.libre1x1b;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.blackgeyer.libre1x1b.ui.Log;

public class Installer {

	private static final String VERSION_MANIFEST_URL =
			"https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";

	private record VersionRule(int major, int minor, int patch, int packFormat) {
		boolean matchesOrAfter(int maj, int min, int pat) {
			if (maj != major) {
				return maj > major;
			}
			if (min != minor) {
				return min > minor;
			}
			return pat >= patch;
		}
	}

	private static final List<VersionRule> PACK_FORMAT_RULES = List.of(
			new VersionRule(1, 21, 4, 46),
			new VersionRule(1, 21, 2, 42),
			new VersionRule(1, 21, 0, 34),
			new VersionRule(1, 20, 5, 32),
			new VersionRule(1, 20, 3, 22),
			new VersionRule(1, 20, 2, 18),
			new VersionRule(1, 20, 0, 15),
			new VersionRule(1, 19, 4, 13),
			new VersionRule(1, 19, 3, 12),
			new VersionRule(1, 19, 0, 9),
			new VersionRule(1, 18, 0, 8),
			new VersionRule(1, 17, 0, 7),
			new VersionRule(1, 16, 2, 6),
			new VersionRule(1, 15, 0, 5),
			new VersionRule(1, 13, 0, 4),
			new VersionRule(1, 0, 0, 1)
	);

	public static void run(Path libreDir, String minecraftVersion) throws Exception {
		int downscaleTo = readDownscaleTo(libreDir);
		Log.info("Read downscale_to = " + downscaleTo + " (" + downscaleTo + "x" + downscaleTo + ")");

		Path cacheDir = libreDir.resolve("cache");
		Files.createDirectories(cacheDir);

		VersionMeta meta = fetchVersionMeta(minecraftVersion);
		Log.info("Resolved client.jar URL for " + minecraftVersion + ": " + meta.clientUrl);

		Path clientJar = cacheDir.resolve("client-" + minecraftVersion + ".jar");
		downloadFile(meta.clientUrl, clientJar);
		verifySha1(clientJar, meta.clientSha1);

		Path tpResourcesDir = libreDir.resolve(Init.TEXTUREPACK_RESOURCES_DIR);
		Path packPngPath = tpResourcesDir.resolve("pack.png");
		if (!Files.exists(packPngPath)) {
			throw new IOException("pack.png not found in " + tpResourcesDir.toAbsolutePath());
		}

		Path outputZip = libreDir.resolve(
				"libre1x1b-" + minecraftVersion + "-" + downscaleTo + "x" + downscaleTo + ".zip"
		);
		buildResourcePackZip(clientJar, outputZip, minecraftVersion, downscaleTo, packPngPath);
		Log.info("Resource pack built: " + outputZip.toAbsolutePath());
	}

	private static int readDownscaleTo(Path libreDir) throws IOException {
		Path configFile = libreDir.resolve(Init.CONFIG_FILE_NAME);
		if (!Files.exists(configFile)) {
			throw new IOException("Config file not found: " + configFile.toAbsolutePath());
		}

		Properties props = new Properties();
		try (InputStream in = Files.newInputStream(configFile)) {
			props.load(in);
		}

		String raw = props.getProperty("downscale_to");
		if (raw == null || raw.isBlank()) {
			throw new IllegalArgumentException("Missing 'downscale_to' in " + configFile.getFileName());
		}

		int value = Integer.parseInt(raw.trim());
		if (value <= 0) {
			throw new IllegalArgumentException("'downscale_to' must be > 0, got: " + value);
		}
		return value;
	}

	private static VersionMeta fetchVersionMeta(String targetVersion) throws Exception {
		String manifestJson = httpGetString(VERSION_MANIFEST_URL);

		Pattern entryPattern = Pattern.compile(
				"\\{[^{}]*\"id\"\\s*:\\s*\"" + Pattern.quote(targetVersion)
						+ "\"[^{}]*\"url\"\\s*:\\s*\"([^\"]+)\"[^{}]*\\}"
		);
		Matcher matcher = entryPattern.matcher(manifestJson);
		if (!matcher.find()) {
			throw new IOException("Version not found in Mojang manifest: " + targetVersion);
		}

		String versionJsonUrl = matcher.group(1);
		Log.info("Fetching version metadata: " + versionJsonUrl);
		String versionJson = httpGetString(versionJsonUrl);

		Pattern shaFirst = Pattern.compile(
				"\"client\"\\s*:\\s*\\{[^}]*\"sha1\"\\s*:\\s*\"([a-fA-F0-9]{40})\"[^}]*\"url\"\\s*:\\s*\"([^\"]+)\"[^}]*\\}"
		);
		Matcher m1 = shaFirst.matcher(versionJson);
		if (m1.find()) {
			return new VersionMeta(m1.group(2), m1.group(1));
		}

		Pattern urlFirst = Pattern.compile(
				"\"client\"\\s*:\\s*\\{[^}]*\"url\"\\s*:\\s*\"([^\"]+)\"[^}]*\"sha1\"\\s*:\\s*\"([a-fA-F0-9]{40})\"[^}]*\\}"
		);
		Matcher m2 = urlFirst.matcher(versionJson);
		if (m2.find()) {
			return new VersionMeta(m2.group(1), m2.group(2));
		}

		throw new IOException("Could not parse client download metadata for " + targetVersion);
	}

	private static void downloadFile(String url, Path targetFile) throws Exception {
		Log.info("Downloading client.jar from " + url);
		HttpClient client = HttpClient.newBuilder()
				.followRedirects(HttpClient.Redirect.NORMAL)
				.build();
		HttpRequest request = HttpRequest.newBuilder(URI.create(url)).GET().build();

		Path tempFile = targetFile.resolveSibling(targetFile.getFileName() + ".part");
		HttpResponse<Path> response = client.send(request, HttpResponse.BodyHandlers.ofFile(tempFile));
		if (response.statusCode() != 200) {
			Files.deleteIfExists(tempFile);
			throw new IOException("Failed to download client.jar. HTTP status: " + response.statusCode());
		}
		Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING);
		Log.info("Downloaded client.jar (" + Files.size(targetFile) + " bytes) to " + targetFile.toAbsolutePath());
	}

	private static void verifySha1(Path file, String expectedSha1) throws Exception {
		Log.info("Verifying SHA-1 for " + file.getFileName());
		MessageDigest digest = MessageDigest.getInstance("SHA-1");
		byte[] buffer = new byte[8192];
		try (InputStream in = Files.newInputStream(file)) {
			int read;
			while ((read = in.read(buffer)) != -1) {
				digest.update(buffer, 0, read);
			}
		}
		String actualSha1 = HexFormat.of().formatHex(digest.digest());
		if (!actualSha1.equalsIgnoreCase(expectedSha1)) {
			throw new IOException("SHA-1 mismatch! Expected: " + expectedSha1 + ", got: " + actualSha1);
		}
		Log.info("SHA-1 verified: " + actualSha1);
	}

	private static void buildResourcePackZip(
			Path clientJar,
			Path outputZip,
			String minecraftVersion,
			int downscaleTo,
			Path packPngPath
	) throws IOException {
		Log.info("Packing resource zip: " + outputZip.toAbsolutePath());
		int packFormat = resolvePackFormat(minecraftVersion);
		String packMcmeta = buildPackMcmeta(packFormat, minecraftVersion, downscaleTo);

		int downscaledCount = 0;
		int preservedCount = 0;
		int copiedRawCount = 0;

		try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(clientJar));
			 ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outputZip))) {

			writeZipEntry(zos, "pack.mcmeta", packMcmeta.getBytes(StandardCharsets.UTF_8));
			Log.info("Wrote pack.mcmeta (pack_format=" + packFormat + ", author=blackgeyer)");

			writeZipEntry(zos, "pack.png", Files.readAllBytes(packPngPath));
			Log.info("Wrote pack.png from " + packPngPath.toAbsolutePath());

			ZipEntry entry;
			while ((entry = zis.getNextEntry()) != null) {
				String name = entry.getName().replace('\\', '/');
				if (entry.isDirectory() || shouldSkipEntry(name)) {
					zis.closeEntry();
					continue;
				}

				byte[] entryBytes = zis.readAllBytes();
				zis.closeEntry();

				if (isExcludedFromDownscale(name)) {
					writeZipEntry(zos, name, entryBytes);
					preservedCount++;
					continue;
				}

				if (name.endsWith(".png")) {
					BufferedImage original = ImageIO.read(new ByteArrayInputStream(entryBytes));
					if (original != null) {
						BufferedImage resized = downscaleImage(original, downscaleTo, downscaleTo);
						writeZipEntry(zos, name, toPngBytes(resized));
						downscaledCount++;
						continue;
					}
				}

				writeZipEntry(zos, name, entryBytes);
				copiedRawCount++;
			}
		}

		Log.info("Summary -> downscaled: " + downscaledCount
				+ ", preserved (entity/font/gui/hud): " + preservedCount
				+ ", other assets copied: " + copiedRawCount);
	}

	private static boolean shouldSkipEntry(String normalizedPath) {
		return !normalizedPath.startsWith("assets/") || normalizedPath.contains("/shaders/");
	}

	private static boolean isExcludedFromDownscale(String normalizedEntryPath) {
		return normalizedEntryPath.contains("/textures/entity/")
				|| normalizedEntryPath.contains("/textures/font/")
				|| normalizedEntryPath.contains("/font/")
				|| normalizedEntryPath.contains("/textures/gui/")
				|| normalizedEntryPath.contains("/textures/hud/")
				|| normalizedEntryPath.contains("/textures/mob_effect/");
	}

	private static BufferedImage downscaleImage(BufferedImage source, int targetWidth, int targetHeight) {
		BufferedImage argb = toArgb(source);
		int currentW = argb.getWidth();
		int currentH = argb.getHeight();

		if (currentW == targetWidth && currentH == targetHeight) {
			return argb;
		}

		if (targetWidth == 1 && targetHeight == 1) {
			return resizeStepAlphaAware(argb, 1, 1, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		}

		BufferedImage current = argb;
		while (currentW > targetWidth || currentH > targetHeight) {
			int nextW = (currentW > targetWidth)
					? Math.max(targetWidth, (currentW + 1) / 2)
					: currentW;
			int nextH = (currentH > targetHeight)
					? Math.max(targetHeight, (currentH + 1) / 2)
					: currentH;

			current = resizeStepAlphaAware(current, nextW, nextH, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			currentW = nextW;
			currentH = nextH;
		}

		return current;
	}

	private static BufferedImage resizeStepAlphaAware(
			BufferedImage src,
			int dstW,
			int dstH,
			Object interpolationHint
	) {
		BufferedImage alphaChannel = new BufferedImage(dstW, dstH, BufferedImage.TYPE_BYTE_GRAY);
		Graphics2D gAlpha = alphaChannel.createGraphics();
		try {
			gAlpha.setRenderingHint(RenderingHints.KEY_INTERPOLATION, interpolationHint);
			gAlpha.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
			gAlpha.drawImage(extractAlphaAsGray(src), 0, 0, dstW, dstH, null);
		} finally {
			gAlpha.dispose();
		}

		BufferedImage premulSrc = toPremultipliedArgb(src);
		BufferedImage premulDst = new BufferedImage(dstW, dstH, BufferedImage.TYPE_INT_ARGB_PRE);
		Graphics2D gRgb = premulDst.createGraphics();
		try {
			gRgb.setRenderingHint(RenderingHints.KEY_INTERPOLATION, interpolationHint);
			gRgb.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
			gRgb.drawImage(premulSrc, 0, 0, dstW, dstH, null);
		} finally {
			gRgb.dispose();
		}

		BufferedImage result = new BufferedImage(dstW, dstH, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < dstH; y++) {
			for (int x = 0; x < dstW; x++) {
				int a = alphaChannel.getRaster().getSample(x, y, 0) & 0xFF;
				if (a == 0) {
					result.setRGB(x, y, 0x00000000);
					continue;
				}
				int premulRgb = premulDst.getRGB(x, y);
				int srcA = (premulRgb >>> 24) & 0xFF;
				int r = (premulRgb >>> 16) & 0xFF;
				int g = (premulRgb >>> 8) & 0xFF;
				int b = premulRgb & 0xFF;

				if (srcA > 0 && srcA < 255) {
					r = Math.min(255, (r * 255 + srcA / 2) / srcA);
					g = Math.min(255, (g * 255 + srcA / 2) / srcA);
					b = Math.min(255, (b * 255 + srcA / 2) / srcA);
				}

				result.setRGB(x, y, (a << 24) | (r << 16) | (g << 8) | b);
			}
		}
		return result;
	}

	private static BufferedImage extractAlphaAsGray(BufferedImage argb) {
		int w = argb.getWidth();
		int h = argb.getHeight();
		BufferedImage gray = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				int a = (argb.getRGB(x, y) >>> 24) & 0xFF;
				gray.getRaster().setSample(x, y, 0, a);
			}
		}
		return gray;
	}

	private static BufferedImage toPremultipliedArgb(BufferedImage argb) {
		int w = argb.getWidth();
		int h = argb.getHeight();
		BufferedImage premul = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				int px = argb.getRGB(x, y);
				int a = (px >>> 24) & 0xFF;
				if (a == 0) {
					premul.setRGB(x, y, 0x00000000);
					continue;
				}
				int r = (px >>> 16) & 0xFF;
				int g = (px >>> 8) & 0xFF;
				int b = px & 0xFF;
				int pr = (r * a + 127) / 255;
				int pg = (g * a + 127) / 255;
				int pb = (b * a + 127) / 255;
				premul.setRGB(x, y, (a << 24) | (pr << 16) | (pg << 8) | pb);
			}
		}
		return premul;
	}

	private static BufferedImage toArgb(BufferedImage source) {
		if (source.getType() == BufferedImage.TYPE_INT_ARGB) {
			return source;
		}
		BufferedImage copy = new BufferedImage(
				source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_ARGB
		);
		Graphics2D g = copy.createGraphics();
		try {
			g.drawImage(source, 0, 0, null);
		} finally {
			g.dispose();
		}
		return copy;
	}

	private static byte[] toPngBytes(BufferedImage image) throws IOException {
		ByteArrayOutputStream baos = new ByteArrayOutputStream();
		if (!ImageIO.write(image, "PNG", baos)) {
			throw new IOException("No PNG ImageWriter available");
		}
		return baos.toByteArray();
	}

	private static void writeZipEntry(ZipOutputStream zos, String entryName, byte[] content) throws IOException {
		zos.putNextEntry(new ZipEntry(entryName));
		zos.write(content);
		zos.closeEntry();
	}

	private static String buildPackMcmeta(int packFormat, String minecraftVersion, int downscaleTo) {
		String description = "Automatically generated resource pack for Minecraft "
				+ minecraftVersion + " (" + downscaleTo + "x" + downscaleTo + ") using libre1x1b";
		return "{\n"
				+ "  \"pack\": {\n"
				+ "    \"pack_format\": " + packFormat + ",\n"
				+ "    \"description\": \"" + escapeJson(description) + "\",\n"
				+ "    \"author\": \"blackgeyer\"\n"
				+ "  }\n"
				+ "}\n";
	}

	private static int resolvePackFormat(String version) {
		String[] parts = version.split("\\.");
		int major = parseIntOrDefault(parts, 0, 1);
		int minor = parseIntOrDefault(parts, 1, 21);
		int patch = parseIntOrDefault(parts, 2, 0);

		for (VersionRule rule : PACK_FORMAT_RULES) {
			if (rule.matchesOrAfter(major, minor, patch)) {
				return rule.packFormat();
			}
		}
		return 46;
	}

	private static int parseIntOrDefault(String[] parts, int index, int fallback) {
		if (index >= parts.length) {
			return fallback;
		}
		try {
			return Integer.parseInt(parts[index].replaceAll("\\D.*", ""));
		} catch (NumberFormatException e) {
			return fallback;
		}
	}

	private static String escapeJson(String value) {
		return value.replace("\\", "\\\\").replace("\"", "\\\"");
	}

	private static String httpGetString(String url) throws Exception {
		HttpClient client = HttpClient.newBuilder()
				.followRedirects(HttpClient.Redirect.NORMAL)
				.build();
		HttpRequest request = HttpRequest.newBuilder(URI.create(url)).GET().build();
		HttpResponse<String> response =
				client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (response.statusCode() != 200) {
			throw new IOException("HTTP GET failed for " + url + " with status " + response.statusCode());
		}
		return response.body();
	}

	private record VersionMeta(String clientUrl, String clientSha1) {
	}
}