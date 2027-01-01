package io.github.jlyon9.dekphone

import android.annotation.SuppressLint
import android.os.UserManager

/** The contents of essentials.txt. */
data class Preset(
    val kinds: Set<String>,
    val packages: Set<String>,
    val hide: Set<String>,
    val rules: Set<String>,
) {
    companion object {
        val KINDS = setOf("messages", "contacts", "clock", "calculator", "calendar", "camera", "photos")

        @SuppressLint("InlinedApi") // Policy skips private-space before Android 15.
        val RULES = mapOf(
            "install-apps" to UserManager.DISALLOW_INSTALL_APPS,
            "uninstall-apps" to UserManager.DISALLOW_UNINSTALL_APPS,
            "unknown-sources" to UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY,
            "add-users" to UserManager.DISALLOW_ADD_USER,
            "work-profile" to UserManager.DISALLOW_ADD_MANAGED_PROFILE,
            "private-space" to UserManager.DISALLOW_ADD_PRIVATE_PROFILE,
            "safe-mode" to UserManager.DISALLOW_SAFE_BOOT,
            "usb-debugging" to UserManager.DISALLOW_DEBUGGING_FEATURES,
            "hotspot" to UserManager.DISALLOW_CONFIG_TETHERING,
            "date-time" to UserManager.DISALLOW_CONFIG_DATE_TIME,
        )

        /** Lifted during a pause. */
        val PAUSABLE = setOf("install-apps", "uninstall-apps", "unknown-sources", "date-time")

        fun parse(text: String): Preset {
            val kinds = mutableSetOf<String>()
            val packages = mutableSetOf<String>()
            val hide = mutableSetOf<String>()
            val rules = mutableSetOf<String>()
            text.lines().forEachIndexed { index, raw ->
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) return@forEachIndexed
                val words = line.split(Regex("\\s+"))
                val value = words.getOrNull(1)
                val isPackage = value != null && '.' in value
                when {
                    words.size != 2 || value == null -> fail(index, raw)
                    words[0] == "allow" && value in KINDS -> kinds += value
                    words[0] == "allow" && isPackage -> packages += value
                    words[0] == "hide" && isPackage -> hide += value
                    words[0] == "block" && value in RULES -> rules += value
                    else -> fail(index, raw)
                }
            }
            return Preset(kinds, packages, hide, rules)
        }

        private fun fail(index: Int, line: String): Nothing =
            throw IllegalArgumentException("Preset line ${index + 1} is not understood: $line")
    }
}
