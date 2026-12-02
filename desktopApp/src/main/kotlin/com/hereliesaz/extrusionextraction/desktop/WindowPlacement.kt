package com.hereliesaz.extrusionextraction.desktop

import java.io.File
import java.io.IOException
import java.util.Properties

/** Default and minimum window sizes in dp-like AWT pixels. */
internal const val DEFAULT_WINDOW_WIDTH = 1100
internal const val DEFAULT_WINDOW_HEIGHT = 760
internal const val MIN_WINDOW_WIDTH = 720
internal const val MIN_WINDOW_HEIGHT = 540

/** A screen's bounds (the union of usable areas is what a window position must overlap). */
internal data class ScreenBounds(val x: Int, val y: Int, val width: Int, val height: Int)

/**
 * Where the window goes. [x]/[y] are null when no valid saved position exists (the OS then centres it).
 * [maximized] restores a maximised window; size is still kept so un-maximising returns to it.
 */
internal data class WindowPlacement(
    val width: Int = DEFAULT_WINDOW_WIDTH,
    val height: Int = DEFAULT_WINDOW_HEIGHT,
    val x: Int? = null,
    val y: Int? = null,
    val maximized: Boolean = false,
)

private fun Properties.int(key: String): Int? = getProperty(key)?.trim()?.toIntOrNull()

/**
 * Reads a saved placement defensively: sizes below the minimum are raised, absurd sizes fall back to the default,
 * and a position is dropped unless a useful part of the window (its top-left 80x40 area) would land on one of
 * [screens] -- a disconnected monitor must never leave the window off screen. With no screen information the
 * position is kept only when it is not wildly out of range.
 */
internal fun placementFrom(properties: Properties, screens: List<ScreenBounds>): WindowPlacement {
    fun size(key: String, default: Int, min: Int): Int {
        val v = properties.int(key) ?: return default
        return if (v in min..16_384) v else if (v in 1 until min) min else default
    }
    val width = size("width", DEFAULT_WINDOW_WIDTH, MIN_WINDOW_WIDTH)
    val height = size("height", DEFAULT_WINDOW_HEIGHT, MIN_WINDOW_HEIGHT)
    val x = properties.int("x")
    val y = properties.int("y")
    val visible = x != null && y != null && if (screens.isEmpty()) x in -4_000..32_000 && y in -4_000..32_000
    else screens.any { s -> x!! + 80 > s.x && x < s.x + s.width && y!! + 40 > s.y && y < s.y + s.height - 40 }
    return WindowPlacement(width, height, if (visible) x else null, if (visible) y else null,
        properties.getProperty("maximized")?.trim().equals("true", ignoreCase = true))
}

internal fun WindowPlacement.toProperties(): Properties = Properties().also {
    it.setProperty("width", width.toString())
    it.setProperty("height", height.toString())
    if (x != null && y != null) { it.setProperty("x", x.toString()); it.setProperty("y", y.toString()) }
    it.setProperty("maximized", maximized.toString())
}

/** Per-OS configuration directory for the app; pure so each platform's rule is testable. */
internal fun appConfigDirectory(
    osName: String = System.getProperty("os.name", ""),
    home: File = File(System.getProperty("user.home")),
    env: Map<String, String> = System.getenv(),
): File = when {
    osName.startsWith("Windows", ignoreCase = true) ->
        File(env["APPDATA"]?.takeIf { it.isNotBlank() } ?: File(home, "AppData/Roaming").path, "ExtrusionExtraction")
    osName.startsWith("Mac", ignoreCase = true) -> File(home, "Library/Application Support/ExtrusionExtraction")
    else -> File(env["XDG_CONFIG_HOME"]?.takeIf { it.isNotBlank() } ?: File(home, ".config").path, "extrusionextraction")
}

internal fun windowPlacementFile(configDirectory: File = appConfigDirectory()) = File(configDirectory, "window.properties")

/** Loads the saved placement; any I/O or parse problem yields the default. */
internal fun loadWindowPlacement(file: File, screens: List<ScreenBounds>): WindowPlacement = try {
    if (file.isFile) Properties().also { p -> file.inputStream().use(p::load) }.let { placementFrom(it, screens) } else WindowPlacement()
} catch (_: IOException) { WindowPlacement() } catch (_: IllegalArgumentException) { WindowPlacement() }

/** Saves atomically; failures are returned, not thrown, because losing a window position must never break exit. */
internal fun saveWindowPlacement(file: File, placement: WindowPlacement): Result<Unit> = runCatching {
    writeAtomically(file) { out -> placement.toProperties().store(out, "Extrusion Extraction window") }
}
