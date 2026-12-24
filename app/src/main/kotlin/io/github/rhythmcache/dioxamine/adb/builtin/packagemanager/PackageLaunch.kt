package io.github.rhythmcache.dioxamine.adb.builtin.packagemanager

private val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

internal fun isSafePackageName(packageName: String): Boolean = PACKAGE_NAME.matches(packageName)

/**
 * Resolves a TV leanback activity first, then a phone launcher activity, then falls back to monkey.
 */
internal fun launchAppCommand(packageName: String): String {
    require(isSafePackageName(packageName)) { "Invalid package name" }
    return """
        pkg='$packageName'
        resolve() { cmd package resolve-activity --brief ${'$'}1 "${'$'}pkg" 2>/dev/null | tail -n 1; }
        comp="${'$'}(resolve -c android.intent.category.LEANBACK_LAUNCHER)"
        case "${'$'}comp" in
          */*) ;;
          *) comp="${'$'}(resolve -c android.intent.category.LAUNCHER)" ;;
        esac
        case "${'$'}comp" in
          */*) am start -n "${'$'}comp" ;;
          *) monkey -p "${'$'}pkg" -c android.intent.category.LEANBACK_LAUNCHER 1 || monkey -p "${'$'}pkg" -c android.intent.category.LAUNCHER 1 ;;
        esac
    """.trimIndent()
}

internal fun launchAppSucceeded(output: String): Boolean {
    val text = output.lowercase()
    if (text.contains("error") || text.contains("exception") || text.contains("no activities found")) {
        return false
    }
    return text.contains("starting:") || text.contains("events injected") || text.isBlank()
}
