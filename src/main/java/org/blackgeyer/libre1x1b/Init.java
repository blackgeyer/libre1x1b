package org.blackgeyer.libre1x1b;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.blackgeyer.libre1x1b.ui.Log;
import org.blackgeyer.libre1x1b.ui.Query.Query;

public class Init {

	public static final String TARGET_DIR_NAME = "libre1x1b";
	public static final String TEXTUREPACK_RESOURCES_DIR = "texturepack_resources";
	public static final String CONFIG_FILE_NAME = "config.properties";

	private static Path libreDirPath;

	public static void main(String[] args) throws Exception {
		general(args);
	}

	public static void general(String[] args) throws Exception {
		Path targetDir = extractResourcesNextToJar();
		Log.init(targetDir);
		Log.info("Initialized libre1x1b directory at: " + targetDir.toAbsolutePath());

		ensureTexturepackResources(targetDir);
		ensureConfigFile(targetDir);

		Query.main(args);

		if (Query.minecraftVersion == null || Query.minecraftVersion.isBlank()) {
			Log.error("Minecraft version was not set. Aborting.");
			Log.printCurrentOperationLogs();
			return;
		}

		Installer.run(targetDir, Query.minecraftVersion);
		Log.info("Pipeline completed.");
		Log.printCurrentOperationLogs();
	}

	public static Path getLibreDir() throws IOException, URISyntaxException {
		if (libreDirPath == null) {
			libreDirPath = extractResourcesNextToJar();
		}
		return libreDirPath;
	}

	public static Path extractResourcesNextToJar() throws IOException, URISyntaxException {
		Path jarPath = getJarLocation();
		Path jarDir = Files.isDirectory(jarPath) ? jarPath : jarPath.getParent();
		Path targetDir = jarDir.resolve(TARGET_DIR_NAME);

		Files.createDirectories(targetDir);
		libreDirPath = targetDir;

		if (Files.isRegularFile(jarPath)) {
			extractFromJarArchive(jarPath, targetDir);
		} else {
			extractFromDirectory(jarPath, targetDir);
		}

		return targetDir;
	}

	private static void ensureTexturepackResources(Path targetDir) throws IOException {
		Path tpResDir = targetDir.resolve(TEXTUREPACK_RESOURCES_DIR);
		Files.createDirectories(tpResDir);
		Log.info("Ensured texturepack_resources directory: " + tpResDir.toAbsolutePath());

		Path packPng = tpResDir.resolve("pack.png");
		if (!Files.exists(packPng)) {
			BufferedImage fallbackIcon = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
			for (int y = 0; y < 64; y++) {
				for (int x = 0; x < 64; x++) {
					int color = ((x / 8 + y / 8) % 2 == 0) ? 0xFF2B2D42 : 0xFF8D99AE;
					fallbackIcon.setRGB(x, y, color);
				}
			}
			ImageIO.write(fallbackIcon, "PNG", packPng.toFile());
			Log.warn("pack.png not found in texturepack_resources; generated default pack.png.");
		}
	}

	private static void ensureConfigFile(Path targetDir) throws IOException {
		Path configFile = targetDir.resolve(CONFIG_FILE_NAME);
		if (!Files.exists(configFile)) {
			String defaultConfig = "# Target resolution N for N x N texture downscaling\ndownscale_to=1\n";
			Files.writeString(configFile, defaultConfig, StandardCharsets.UTF_8);
			Log.info("Created default config.properties with downscale_to=1 at: " + configFile.toAbsolutePath());
		}
	}

	private static Path getJarLocation() throws URISyntaxException {
		URL location = Init.class.getProtectionDomain().getCodeSource().getLocation();
		return Paths.get(location.toURI()).toAbsolutePath().normalize();
	}

	private static void extractFromJarArchive(Path jarPath, Path targetDir) throws IOException {
		try (FileSystem jarFs = FileSystems.newFileSystem(jarPath, Collections.emptyMap())) {
			for (Path root : jarFs.getRootDirectories()) {
				copyTree(root, targetDir);
			}
		}
	}

	private static void extractFromDirectory(Path sourceDir, Path targetDir) throws IOException {
		copyTree(sourceDir, targetDir);
	}

	private static void copyTree(Path sourceRoot, Path targetRoot) throws IOException {
	try (Stream<Path> walk = Files.walk(sourceRoot)) {
		walk.forEach(source -> {
			try {
				Path relative = sourceRoot.relativize(source);
				String normalizedRelative = relative.toString().replace('\\', '/');

				if (normalizedRelative.isEmpty()
						|| normalizedRelative.equals("META-INF")
						|| normalizedRelative.startsWith("META-INF/")) {
					return;
				}

				String[] parts = normalizedRelative.split("/");
				Path destination = targetRoot;
				for (String part : parts) {
					if (!part.isEmpty()) {
						destination = destination.resolve(part);
					}
				}

				if (Files.isDirectory(source)) {
					Files.createDirectories(destination);
				} else {
					if (destination.getParent() != null) {
						Files.createDirectories(destination.getParent());
					}
					try (InputStream in = Files.newInputStream(source)) {
						Files.copy(in, destination, StandardCopyOption.REPLACE_EXISTING);
					}
				}
			} catch (IOException e) {
				throw new RuntimeException("Error while copying file " + source, e);
			}
		});
	}
}
	}
