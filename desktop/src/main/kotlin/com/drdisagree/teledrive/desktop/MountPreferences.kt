package com.drdisagree.teledrive.desktop

import java.util.prefs.Preferences

internal object MountPreferences {
    private val prefs = Preferences.userRoot().node("TeleVault/explorer")
    private val startupKey = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    val launcher: java.io.File? get() = System.getProperty("jpackage.app-path")?.let { java.io.File(it) }
        ?.takeIf { it.isFile && it.extension.equals("exe", ignoreCase = true) }

    fun startsWithWindows(): Boolean = runCatching {
        ProcessBuilder("reg.exe", "query", startupKey, "/v", "TeleVault")
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0
    }.getOrDefault(false)

    fun setStartup(enabled: Boolean): Boolean {
        val executable = launcher ?: return false
        val command = if (enabled) listOf("reg.exe", "add", startupKey, "/v", "TeleVault", "/t", "REG_SZ",
            "/d", "\"" + executable.absolutePath + "\" --tray", "/f")
        else listOf("reg.exe", "delete", startupKey, "/v", "TeleVault", "/f")
        return runCatching { ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0 }.getOrDefault(false)
    }

    var automatic: Boolean
        get() = prefs.getBoolean("autoMount", false)
        set(value) = prefs.putBoolean("autoMount", value)
    var letter: Char
        get() = prefs.get("letter", "T").singleOrNull()?.takeIf { it in 'D'..'Z' } ?: 'T'
        set(value) = prefs.put("letter", value.toString())
}
