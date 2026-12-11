package com.worklyindia.aivoice

/**
 * Safety contract for JARVIS coding tasks. The eventual PRoot adapter must call
 * this policy before every package install, command dispatch, file write and completion report.
 */
enum class JarvisCodingStage { ANALYZE, PREPARE, WRITE, BUILD, TEST, DEBUG, VERIFY, COMPLETE }
enum class JarvisCodingTaskKind { CODE, ANDROID_APP, WEBSITE, SCRIPT, DOCUMENTATION }

data class JarvisCodingVerification(
    val changedFilesReviewed: Boolean,
    val buildRequired: Boolean,
    val buildPassed: Boolean,
    val testsRequired: Boolean,
    val testsPassed: Boolean,
    val executionRequired: Boolean = false,
    val executionPassed: Boolean = false
)

object JarvisCodingAgentPolicy {
    const val MAX_STEPS = 200
    const val MAX_COMMAND_ARGUMENTS = 64
    const val MAX_ARGUMENT_LENGTH = 2_048
    const val MAX_CAPTURED_OUTPUT_CHARS = 12_000
    private val packageName = Regex("^[a-z0-9][a-z0-9+.-]{0,79}$")
    private val allowedPackages = setOf(
        "python3", "python3-pip", "git", "nodejs", "npm", "openjdk-17-jdk",
        "gradle", "default-jdk", "clang", "cmake", "sqlite3", "make", "curl", "wget",
        "unzip", "zip", "aria2", "build-essential", "pkg-config", "yt-dlp", "ffmpeg"
    )

    /** Paths are always relative to ChatWork's app-private coding workspace. */
    fun validateWorkspacePath(path: String): String? {
        if (path.isBlank() || path.length > 240) return "Workspace path is empty or too long."
        if (path.startsWith("/") || path.startsWith("\\\\") || path.contains(':')) return "Absolute paths and drive prefixes are not allowed."
        if (path.any { it == '\u0000' || Character.isISOControl(it) }) return "Control characters are not allowed in paths."
        val segments = path.replace('\\', '/').split('/')
        if (segments.any { it.isBlank() || it == "." || it == ".." }) return "Path traversal and empty path segments are not allowed."
        if (segments.firstOrNull()?.let { it in setOf(".ssh", ".gnupg", "Android/data") } == true) return "This protected path is outside the coding workspace."
        return null
    }

    /** Returns the port for the one supported long-running preview-server command. */
    fun pythonHttpServerPort(arguments: List<String>): Int? {
        val executable = arguments.firstOrNull()?.substringAfterLast('/')?.lowercase() ?: return null
        if (executable !in setOf("python", "python3")) return null
        if (arguments.getOrNull(1) != "-m" || arguments.getOrNull(2) != "http.server") return null
        if (arguments.size > 4) return null
        val port = if (arguments.size == 4) arguments[3].toIntOrNull() ?: return null else 8000
        return port.takeIf { it in 1024..65535 }
    }

    fun validateCommandArguments(arguments: List<String>): String? {
        if (arguments.isEmpty()) return "Command is empty."
        if (arguments.size > MAX_COMMAND_ARGUMENTS) return "Command has too many arguments."
        if (arguments.any { it.length > MAX_ARGUMENT_LENGTH || it.any(Char::isISOControl) }) return "Command contains an oversized argument or control character."
        return null // The runner must pass argv directly; it must never interpolate a shell implicitly.
    }

    fun validatePackageInstall(packages: List<String>): String? {
        if (packages.isEmpty()) return "Select at least one package."
        if (packages.size > 20) return "Install at most 20 packages per operation."
        if (packages.any { !packageName.matches(it) || it !in allowedPackages }) return "One or more packages are not in the reviewed package catalog."
        return null
    }

    /**
     * Recognize direct software-work requests in English and common Hindi/Gujarati
     * Hinglish phrasing, without routing ordinary questions about apps into the coder.
     */
    fun isCodingTaskPrompt(prompt: String): Boolean {
        val text = prompt.lowercase(java.util.Locale.ROOT).replace(Regex("\\s+"), " ").trim()
        if (text.isBlank()) return false
        val hasTarget = Regex(
            """\b(app|application|website|web\s*site|web\s*app|software|program|project|android|apk|desktop|frontend|backend|api|repo|repository|github|code|bug|error)\b"""
        ).containsMatchIn(text)
        val hasAction = Regex(
            """\b(create|build|develop|make|write|code|implement|generate|fix|debug|check|test|update|remove|add|change|repair|verify|run|bana|banao|banado|banaye|kar|karo|kare|karna|shuru|काम|बनाओ|बनाना|બનાવો|બનાવ)\b"""
        ).containsMatchIn(text)
        val directHinglishWork = Regex(
            """\b(app|website|software|project)\s*(ka|ke|ki)?\s*(kaam|kam)\b"""
        ).containsMatchIn(text)
        val workVerbWithTarget = hasTarget && Regex(
            """\b(kaam|kam)\s*(kar|karo|kare|karke|shuru|start|fix|check)\b"""
        ).containsMatchIn(text)
        return directHinglishWork || workVerbWithTarget || (hasTarget && hasAction)
    }

    fun packageInstallNeedsConfirmation(): Boolean = true

    /**
     * Routine work inside the private Debian workspace is automatic.
     * Ask only for operations that can publish/exfiltrate data, execute an arbitrary shell,
     * alter protected system state, or install packages outside the reviewed allowlist.
     */
    fun commandNeedsConfirmation(arguments: List<String>): Boolean {
        if (arguments.isEmpty()) return true
        val executable = arguments.first().substringAfterLast('/').lowercase()
        val joined = arguments.joinToString(" ").lowercase()

        if (executable in setOf(
                "sh", "bash", "zsh", "su", "sudo", "curl", "wget", "ssh", "scp", "adb",
                "pip", "pip3", "npm", "npx", "cargo", "mvn",
                "rm", "mv", "chmod", "chown", "dd", "mkfs", "kill", "pkill", "reboot", "shutdown"
            )) return true

        if (executable == "apt" || executable == "apt-get") {
            val operation = arguments.getOrNull(1)?.lowercase()
            if (operation == "update") return false
            if (operation == "install" || operation == "reinstall") {
                val packages = arguments.drop(2).filterNot { it.startsWith("-") }
                    .map { it.substringBefore('=') }
                return validatePackageInstall(packages) != null
            }
            return true
        }

        // Local builds and tests are normal coding-agent work; they do not prompt on every run.
        if (executable in setOf("gradle", "gradlew", "make", "cmake", "gcc", "clang", "javac", "pytest")) {
            return false
        }

        if ((executable == "git" && arguments.getOrNull(1)?.let {
                it in setOf("clone", "fetch", "pull", "push", "remote", "submodule")
            } == true) ||
            (executable in setOf("python", "python3") && (arguments.contains("-c") || joined.contains("pip install"))) ||
            (executable in setOf("node", "nodejs") && arguments.contains("-e")) ||
            joined.contains("git push") || joined.contains("git remote") ||
            joined.contains("pip install") || joined.contains("npm install") ||
            joined.contains("| sh") || joined.contains("| bash") || joined.contains(">/dev/")) return true

        return false
    }

    fun canDeclareComplete(kind: JarvisCodingTaskKind, verification: JarvisCodingVerification): Boolean {
        if (!verification.changedFilesReviewed) return false
        if (verification.buildRequired && !verification.buildPassed) return false
        if (verification.testsRequired && !verification.testsPassed) return false
        if (verification.executionRequired && !verification.executionPassed) return false
        if (kind == JarvisCodingTaskKind.ANDROID_APP && (!verification.buildRequired || !verification.buildPassed)) return false
        return true
    }

    fun boundedOutput(output: String): String =
        if (output.length <= MAX_CAPTURED_OUTPUT_CHARS) output
        else output.take(MAX_CAPTURED_OUTPUT_CHARS) + "\n… output truncated by ChatWork safety limit."
}