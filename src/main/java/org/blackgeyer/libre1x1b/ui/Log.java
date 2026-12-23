package org.blackgeyer.libre1x1b.ui;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class Log {

	private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
	private static final DateTimeFormatter FILE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
	private static final List<String> CURRENT_OPERATION_LOGS = Collections.synchronizedList(new ArrayList<>());

	private static Path logFile;

	public static synchronized void init(Path libreDir) {
		CURRENT_OPERATION_LOGS.clear();
		try {
			Path logsDir = libreDir.resolve("logs");
			Files.createDirectories(logsDir);
			logFile = logsDir.resolve("libre1x1b_" + LocalDateTime.now().format(FILE_FORMAT) + ".log");
		} catch (IOException e) {
			System.err.println("[WARN] Unable to initialize log file: " + e.getMessage());
		}
	}

	public static void info(String message) {
		write("INFO", message, false);
	}

	public static void warn(String message) {
		write("WARN", message, true);
	}

	public static void error(String message) {
		write("ERROR", message, true);
	}

	public static List<String> getCurrentOperationLogs() {
		synchronized (CURRENT_OPERATION_LOGS) {
			return new ArrayList<>(CURRENT_OPERATION_LOGS);
		}
	}

	public static void printCurrentOperationLogs() {
		System.out.println("=== Current Operation Logs ===");
		for (String entry : getCurrentOperationLogs()) {
			System.out.println(entry);
		}
		System.out.println("==============================");
	}

	private static synchronized void write(String level, String message, boolean stderr) {
		String timestamp = LocalDateTime.now().format(TIME_FORMAT);
		String line = "[" + timestamp + "] [" + level + "] " + message;
		CURRENT_OPERATION_LOGS.add(line);

		if (stderr) {
			System.err.println(line);
		} else {
			System.out.println(line);
		}

		if (logFile != null) {
			try {
				Files.writeString(
						logFile,
						line + System.lineSeparator(),
						StandardCharsets.UTF_8,
						StandardOpenOption.CREATE,
						StandardOpenOption.APPEND
				);
			} catch (IOException e) {
				System.err.println("[WARN] Failed to write log line to file: " + e.getMessage());
			}
		}
	}
}
