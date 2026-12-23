package org.blackgeyer.libre1x1b.ui.Query;

import java.util.Scanner;
import org.blackgeyer.libre1x1b.ui.Log;

/**
 * Query
 */
public class Query {

	public static String minecraftVersion;

	public static void queryMinecraftVersion() {
		Scanner scanner = new Scanner(System.in);
		Log.info("Prompting user for target Minecraft release version.");

		while (true) {
			System.out.print("Enter the exact Minecraft client release version (e.g., 1.20.4, 1.21.1): ");
			String input = scanner.nextLine().trim();

			if (input.isEmpty()) {
				Log.warn("Empty version input received.");
				System.out.println("Version cannot be empty. Please try again.");
				continue;
			}

			if (!input.matches("^\\d+\\.\\d+(?:\\.\\d+)?$")) {
				Log.warn("Invalid version format entered: " + input);
				System.out.println("Invalid format. Please enter a release version like 1.20 or 1.20.4.");
				continue;
			}

			minecraftVersion = input;
			Log.info("Selected Minecraft client version: " + minecraftVersion);
			System.out.println("Selected Minecraft version: " + minecraftVersion);
			break;
		}
	}

	public static void main(String[] args) {
		queryMinecraftVersion();
	}
}