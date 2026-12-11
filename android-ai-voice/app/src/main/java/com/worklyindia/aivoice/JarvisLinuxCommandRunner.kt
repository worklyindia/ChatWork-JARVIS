package com.worklyindia.aivoice

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import id.or.oo.pr.engine.ProotHost
import id.or.oo.pr.engine.ProotLauncher
import id.or.oo.pr.engine.NetworkDns
import java.net.Inet6Address
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** App-private Debian runtime adapter used by the terminal UI and JARVIS coding skills. */
class JarvisLinuxCommandRunner(context: Context) {
    private val app = context.applicationContext
    private val host = object : ProotHost {
        override val prefixDir = File(app.filesDir, "jarvis-linux/usr")
        override val homeDir = File(app.filesDir, "jarvis-linux/home")
        override val packageName = app.packageName
        override val cacheDir = File(app.cacheDir, "jarvis-linux").apply { mkdirs() }
        override val dnsServers: List<String>
            get() {
                val manager = app.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
                val network = manager.activeNetwork ?: return emptyList()
                val link = manager.getLinkProperties(network) ?: return emptyList()
                val hasIpv6DefaultRoute = link.routes.any {
                    it.destination.prefixLength == 0 && it.destination.address is Inet6Address
                }
                return NetworkDns.usableServers(link.dnsServers, hasIpv6DefaultRoute)
            }
    }

    data class CommandReport(val exitCode: Int, val output: String)
    sealed class CommandResult {
        data class Completed(val report: CommandReport) : CommandResult()
        data class NeedsConfirmation(val reason: String) : CommandResult()
        data class Rejected(val reason: String) : CommandResult()
    }

    private fun rootfsDirectory(): File {
        val oci = File(host.prefixDir, "var/lib/pr/containers/debian/rootfs")
        return if (oci.isDirectory) oci else File(host.prefixDir, "var/lib/pr/installed-rootfs/debian")
    }

    fun isDebianInstalled(): Boolean {
        val root = rootfsDirectory()
        val installMarker = File(host.prefixDir, "var/lib/pr/containers/.debian.pr-cli-installing")
        return !installMarker.exists() && root.isDirectory &&
            File(root, "etc/debian_version").isFile && File(root, "usr/bin/apt-get").exists()
    }

    fun installedSizeMb(): Long =
        rootfsDirectory().walkTopDown().filter { it.isFile }.sumOf { it.length() } / (1024L * 1024L)

    /** Removes only the Debian root filesystem; embedded PRoot binaries remain available. */
    fun deleteDebian(): Boolean {
        val prefix = host.prefixDir
        val roots = listOf(
            File(prefix, "var/lib/pr/containers/debian"),
            File(prefix, "var/lib/pr/installed-rootfs/debian")
        )
        val marker = File(prefix, "var/lib/pr/containers/.debian.pr-cli-installing")
        var removed = false
        roots.forEach { root ->
            if (root.exists()) {
                check(root.deleteRecursively()) { "Could not delete Debian data at ${root.path}." }
                removed = true
            }
        }
        if (marker.exists()) marker.delete()
        return removed
    }

    fun prepareRuntime() {
        check(Build.VERSION.SDK_INT >= 28) {
            "Embedded Linux requires Android 9 or later. ChatWork itself still supports Android 8.0."
        }
        // Some PRoot builds retain a legacy bind target at files/cache; create it before launch.
        check(File(app.filesDir, "cache").mkdirs() || File(app.filesDir, "cache").isDirectory) {
            "Cannot create PRoot compatibility cache directory."
        }
        val prefix = host.prefixDir
        listOf("tmp", "etc/pr", "var/lib/pr/installed-rootfs", "var/lib/pr/containers", "var/lib/pr/dlcache", "bin")
            .forEach { File(prefix, it).apply { check(mkdirs() || isDirectory) { "Cannot create Linux runtime directory: " + path } } }
        check(host.homeDir.mkdirs() || host.homeDir.isDirectory) { "Cannot create Linux home directory." }
        val native = File(app.applicationInfo.nativeLibraryDir)
        check(File(native, "libpr-cli.so").isFile && File(native, "libproot.so").isFile &&
            File(native, "libproot-loader.so").isFile && File(native, "libptyjni.so").isFile) {
            "Embedded Linux native runtime is missing. Rebuild ChatWork with the pinned ARM64 PRoot runtime."
        }
        linkNative(native, "libpr-cli.so", "pr-cli")
        linkNative(native, "libproot.so", "proot")
    }

    private fun linkNative(native: File, library: String, command: String) {
        val target = File(native, library)
        val link = File(host.prefixDir, "bin/" + command)
        if (Files.isSymbolicLink(link.toPath()) &&
            runCatching { link.canonicalFile == target.canonicalFile }.getOrDefault(false)) return
        if (link.exists() || Files.isSymbolicLink(link.toPath())) Files.delete(link.toPath())
        Files.createSymbolicLink(link.toPath(), target.toPath())
        check(link.exists()) { "Could not link embedded Linux executable: " + command }
    }

    fun installDebian(onOutput: (String) -> Unit, cancellation: JarvisAgentCancellation = JarvisAgentCancellation.NEVER): Int {
        prepareRuntime()
        val session = ProotLauncher(host).runCommand(listOf("install", "debian", "--override-alias", "debian"))
            ?: error("Could not start the embedded PRoot installer.")
        val report = consume(session, onOutput, cancellation)
        check(report.exitCode == 0 && isDebianInstalled()) {
            "Debian install did not pass post-install verification (exit " + report.exitCode + "). " + report.output.take(500)
        }
        return report.exitCode
    }

    fun openTerminal(): ProotLauncher.Session {
        check(isDebianInstalled()) { "Debian is not installed." }
        prepareRuntime()
        return ProotLauncher(host).startSession("debian", user = "root")
            ?: error("Could not start the Debian shell.")
    }

    fun execute(arguments: List<String>, approved: Boolean = false, cancellation: JarvisAgentCancellation = JarvisAgentCancellation.NEVER, onOutput: (String) -> Unit = {}): CommandResult {
        JarvisCodingAgentPolicy.validateCommandArguments(arguments)?.let { return CommandResult.Rejected(it) }
        val executable = arguments.firstOrNull()?.substringAfterLast('/')?.lowercase().orEmpty()
        if (executable in setOf("apt", "apt-get") && arguments.getOrNull(1)?.let { it in setOf("install", "reinstall") } == true) {
            val packages = arguments.drop(2).filterNot { it.startsWith("-") }.map { it.substringBefore('=') }
            JarvisCodingAgentPolicy.validatePackageInstall(packages)?.let { return CommandResult.Rejected(it) }
        }
        if (JarvisCodingAgentPolicy.commandNeedsConfirmation(arguments) && !approved) {
            return CommandResult.NeedsConfirmation("This command can install packages, access the network, publish code, or change protected state.")
        }
        if (!isDebianInstalled()) return CommandResult.Rejected("Install Debian before running coding commands.")
        prepareRuntime()
        val cli = File(host.prefixDir, "bin/pr-cli").absolutePath
        val previewPort = JarvisCodingAgentPolicy.pythonHttpServerPort(arguments)
        val commandArguments = if (previewPort == null) arguments else listOf(
            "python3",
            "-c",
            """import os, subprocess, sys, time, socket
port = int(sys.argv[1])
workspace = "/root/chatwork-workspace"
os.makedirs(workspace, exist_ok=True)
log = open(os.path.join(workspace, ".chatwork-preview.log"), "ab", buffering=0)
process = subprocess.Popen(
    [sys.executable, "-m", "http.server", str(port), "--bind", "127.0.0.1"],
    cwd=workspace, stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
    start_new_session=True, close_fds=True
)
with open(os.path.join(workspace, ".chatwork-preview.pid"), "w") as pid_file:
    pid_file.write(str(process.pid))
ready = False
for _ in range(30):
    if process.poll() is not None:
        break
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=0.2):
            ready = True
            break
    except OSError:
        time.sleep(0.1)
if not ready:
    raise SystemExit("Preview server did not become ready; inspect .chatwork-preview.log")
print("Preview server started and HTTP port verified: " + str(port) + " (PID " + str(process.pid) + ")")
""",
            previewPort.toString()
        )
        val command = listOf(cli, "login", "debian", "--user", "root", "--") + commandArguments
        val session = ProotLauncher(host).startCustomSession(command)
            ?: return CommandResult.Rejected("Linux process could not be started.")
        return CommandResult.Completed(consume(session, onOutput, cancellation))
    }

    /** Install a short-lived local CLI shim inside Debian while the authenticated MCP bridge is active. */
    fun installPrismCliBridge(token: String) {
        require(token.matches(Regex("[A-Za-z0-9_-]{40,64}"))) { "Invalid local MCP bearer token." }
        check(isDebianInstalled()) { "Install Debian before installing the Prism CLI shim." }
        val root = rootfsDirectory()
        val config = File(root, "root/.config/chatwork")
        val bin = File(root, "usr/local/bin")
        check(!Files.isSymbolicLink(config.toPath()) && !Files.isSymbolicLink(bin.toPath())) {
            "The Prism CLI directories cannot be symbolic links."
        }
        check(config.mkdirs() || config.isDirectory)
        check(bin.mkdirs() || bin.isDirectory)
        val tokenFile = File(config, "prism.token")
        val script = File(bin, "prism")
        tokenFile.writeText(token, Charsets.UTF_8)
        tokenFile.setReadable(false, false)
        tokenFile.setWritable(false, false)
        tokenFile.setReadable(true, true)
        tokenFile.setWritable(true, true)
        script.writeText("""#!/bin/sh
set -eu
TOKEN_FILE="/root/.config/chatwork/prism.token"
[ -r "${'$'}TOKEN_FILE" ] || { echo "Prism bridge is disabled. Enable it in ChatWork." >&2; exit 1; }
TOKEN="${'$'}(cat "${'$'}TOKEN_FILE")"
COMMAND="${'$'}*"
URL="http://127.0.0.1:38761/cli"
if command -v curl >/dev/null 2>&1; then
  exec curl -fsS -H "Authorization: Bearer ${'$'}TOKEN" -H "Content-Type: text/plain" --data-binary "${'$'}COMMAND" "${'$'}URL"
elif command -v wget >/dev/null 2>&1; then
  exec wget -qO- --header="Authorization: Bearer ${'$'}TOKEN" --header="Content-Type: text/plain" --post-data="${'$'}COMMAND" "${'$'}URL"
elif command -v python3 >/dev/null 2>&1; then
  exec python3 - "${'$'}TOKEN" "${'$'}COMMAND" <<'PY'
import sys, urllib.request
request = urllib.request.Request("http://127.0.0.1:38761/cli", data=sys.argv[2].encode(), headers={"Authorization": "Bearer " + sys.argv[1], "Content-Type": "text/plain"}, method="POST")
with urllib.request.urlopen(request, timeout=10) as response:
    sys.stdout.write(response.read().decode())
PY
else
  echo "Install curl or python3 in Debian to use the Prism CLI." >&2
  exit 127
fi
""", Charsets.UTF_8)
        check(script.setExecutable(true, false)) { "Could not mark the Prism CLI shim executable." }
    }

    fun removePrismCliBridge() {
        if (!isDebianInstalled()) return
        val root = rootfsDirectory()
        val config = File(root, "root/.config/chatwork")
        val bin = File(root, "usr/local/bin")
        if (!Files.isSymbolicLink(config.toPath())) File(config, "prism.token").delete()
        if (!Files.isSymbolicLink(bin.toPath())) File(bin, "prism").delete()
    }

    /** Private output directory shared by the Prism video worker and yt-dlp inside Debian. */
    fun prismVideoDirectory(): File {
        check(isDebianInstalled()) { "Install the embedded Debian environment first." }
        val directory = File(rootfsDirectory(), "root/chatwork-workspace/prism-downloads")
        check(directory.mkdirs() || directory.isDirectory) { "Could not create the private video download folder." }
        return directory
    }

    fun deletePrismVideoArtifacts(id: String) {
        require(id.matches(Regex("[A-Fa-f0-9-]{16,64}"))) { "Invalid Prism video download ID." }
        val directory = File(rootfsDirectory(), "root/chatwork-workspace/prism-downloads")
        if (!directory.isDirectory || Files.isSymbolicLink(directory.toPath())) return
        directory.listFiles().orEmpty().filter {
            it.name.startsWith("$id-") && it.isFile && !Files.isSymbolicLink(it.toPath())
        }.forEach { it.delete() }
    }

    fun installPrismVideoTools(
        cancellation: JarvisAgentCancellation = JarvisAgentCancellation.NEVER,
        onOutput: (String) -> Unit = {}
    ): CommandReport = installPackages(
        listOf("yt-dlp", "ffmpeg"),
        approved = true,
        cancellation = cancellation,
        onOutput = onOutput
    )

    fun executePrismVideoCommand(
        arguments: List<String>,
        cancellation: JarvisAgentCancellation = JarvisAgentCancellation.NEVER,
        onOutput: (String) -> Unit = {}
    ): CommandReport {
        require(arguments.firstOrNull() in setOf("yt-dlp", "ffmpeg")) {
            "Only yt-dlp and FFmpeg are allowed through the Prism media adapter."
        }
        return when (val result = execute(arguments, approved = true, cancellation = cancellation, onOutput = onOutput)) {
            is CommandResult.Completed -> result.report
            is CommandResult.Rejected -> error(result.reason)
            is CommandResult.NeedsConfirmation -> error(result.reason)
        }
    }

    fun arePrismVideoToolsInstalled(): Boolean {
        if (!isDebianInstalled()) return false
        return runCatching {
            executePrismVideoCommand(listOf("yt-dlp", "--version")).exitCode == 0 &&
                executePrismVideoCommand(listOf("ffmpeg", "-version")).exitCode == 0
        }.getOrDefault(false)
    }

    fun installPackages(packages: List<String>, approved: Boolean, cancellation: JarvisAgentCancellation = JarvisAgentCancellation.NEVER, onOutput: (String) -> Unit = {}): CommandReport {
        JarvisCodingAgentPolicy.validatePackageInstall(packages)?.let { throw IllegalArgumentException(it) }
        check(approved && JarvisCodingAgentPolicy.packageInstallNeedsConfirmation()) {
            "User confirmation is required before installing Linux packages."
        }
        val update = execute(listOf("apt-get", "update"), approved = true, cancellation = cancellation, onOutput = onOutput)
        val updateReport = (update as? CommandResult.Completed)?.report
            ?: error((update as? CommandResult.Rejected)?.reason ?: (update as? CommandResult.NeedsConfirmation)?.reason ?: "apt-get update failed.")
        check(updateReport.exitCode == 0) { "apt-get update failed with exit code " + updateReport.exitCode + "." }
        val install = execute(listOf("apt-get", "install", "-y") + packages, approved = true, cancellation = cancellation, onOutput = onOutput)
        val report = (install as? CommandResult.Completed)?.report
            ?: error((install as? CommandResult.Rejected)?.reason ?: (install as? CommandResult.NeedsConfirmation)?.reason ?: "Package installation failed.")
        check(report.exitCode == 0) { "Package installation failed with exit code " + report.exitCode + "." }
        return report
    }

    private fun resolveWorkspaceFile(relativePath: String, createParents: Boolean): File {
        JarvisCodingAgentPolicy.validateWorkspacePath(relativePath)?.let { throw SecurityException(it) }
        check(isDebianInstalled()) { "Debian is not installed." }
        val workspace = File(rootfsDirectory(), "root/chatwork-workspace")
        check(!Files.isSymbolicLink(workspace.toPath())) { "Workspace root cannot be a symbolic link." }
        check(workspace.mkdirs() || workspace.isDirectory) { "Could not create coding workspace." }
        val root = workspace.canonicalFile
        var current = workspace
        val parts = relativePath.split('/')
        for (segment in parts.dropLast(1)) {
            current = File(current, segment)
            check(!Files.isSymbolicLink(current.toPath())) { "Symbolic links are not allowed in workspace paths." }
            if (createParents) check(current.mkdirs() || current.isDirectory) { "Could not create workspace directory." }
        }
        val target = File(current, parts.last())
        check(!Files.isSymbolicLink(target.toPath())) { "Symbolic-link writes are not allowed." }
        check(target.canonicalFile.path.startsWith(root.path + File.separator)) {
            "Workspace path escaped the coding workspace."
        }
        return target
    }

    fun writeWorkspaceFile(relativePath: String, content: ByteArray, append: Boolean = false): File {
        require(content.size <= 128 * 1024) { "A coding workspace file chunk is limited to 128 KB." }
        val target = resolveWorkspaceFile(relativePath, createParents = true)
        val existing = if (append && target.isFile) target.readBytes() else ByteArray(0)
        require(existing.size + content.size <= 128 * 1024) { "Coding workspace file exceeds the 128 KB limit." }
        val combined = existing + content
        val partial = File(target.parentFile, "." + target.name + "." + UUID.randomUUID() + ".part")
        partial.writeBytes(combined)
        try {
            Files.move(partial.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (error: Exception) {
            partial.delete()
            throw error
        }
        return target
    }

    /** Export a completed file from the private Debian workspace into ChatWork-owned storage. */
    fun exportWorkspaceFile(relativePath: String, destination: File): File {
        val source = resolveWorkspaceFile(relativePath, createParents = false)
        check(source.isFile && !Files.isSymbolicLink(source.toPath())) {
            "Completed workspace download does not exist or is not a regular file."
        }
        check(destination.parentFile?.let { it.mkdirs() || it.isDirectory } == true) {
            "Could not create ChatWork export directory."
        }
        Files.copy(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        check(destination.isFile && destination.length() == source.length()) {
            "Exported download failed its file-size verification."
        }
        return destination
    }

    /** Delete only a validated file or directory beneath the private coding workspace. */
    fun deleteWorkspacePath(relativePath: String): Boolean {
        val target = resolveWorkspaceFile(relativePath, createParents = false)
        check(target.exists()) { "Workspace path does not exist." }
        return if (target.isDirectory) target.deleteRecursively() else target.delete()
    }

    fun workspaceFileSize(relativePath: String): Long {
        val target = resolveWorkspaceFile(relativePath, createParents = false)
        check(target.isFile) { "Workspace file does not exist." }
        return target.length()
    }

    /** Stable fingerprint lets the agent rerun a command only after workspace state changes. */
    fun workspaceFingerprint(): String {
        val workspace = File(rootfsDirectory(), "root/chatwork-workspace")
        if (!workspace.isDirectory || Files.isSymbolicLink(workspace.toPath())) return "empty"
        val digest = MessageDigest.getInstance("SHA-256")
        workspace.walkTopDown()
            .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }
             .sortedBy { it.relativeTo(workspace).path.replace(File.separatorChar, '/') }
            .take(300)
            .forEach { file ->
                val relative = file.relativeTo(workspace).path.replace(File.separatorChar, '/')
                digest.update(relative.toByteArray(Charsets.UTF_8))
                digest.update(0.toByte())
                digest.update(file.length().toString().toByteArray(Charsets.UTF_8))
                digest.update(0.toByte())
                digest.update(file.lastModified().toString().toByteArray(Charsets.UTF_8))
                digest.update(0.toByte())
            }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    fun readWorkspaceFile(relativePath: String, offset: Int = 0, maxBytes: Int = 800): ByteArray {
        require(offset >= 0 && maxBytes in 1..(128 * 1024)) { "Workspace read range is invalid." }
        val target = resolveWorkspaceFile(relativePath, createParents = false)
        check(target.isFile) { "Workspace file does not exist." }
        val bytes = target.readBytes()
        require(bytes.size <= 128 * 1024) { "Workspace file exceeds the 128 KB read limit." }
        if (offset >= bytes.size) return ByteArray(0)
        return bytes.copyOfRange(offset, minOf(bytes.size, offset + maxBytes))
    }

    fun workspaceFileEndsWith(relativePath: String, suffix: ByteArray): Boolean {
        val bytes = readWorkspaceFile(relativePath, offset = 0, maxBytes = 128 * 1024)
        if (suffix.size > bytes.size) return false
        return bytes.copyOfRange(bytes.size - suffix.size, bytes.size).contentEquals(suffix)
    }

    private fun consume(session: ProotLauncher.Session, onOutput: (String) -> Unit, cancellation: JarvisAgentCancellation = JarvisAgentCancellation.NEVER): CommandReport {
        val captured = StringBuilder()
        val bytes = ByteArray(4096)
        val cancellationMonitor = Thread({
            try {
                while (!session.closed && !cancellation.isCancellationRequested()) Thread.sleep(100)
                if (cancellation.isCancellationRequested()) session.close()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }, "jarvis-linux-command-cancel").apply { isDaemon = true; start() }
        try {
            while (true) {
                val count = session.read(bytes)
                if (count < 0) break
                if (count > 0) {
                    val chunk = String(bytes, 0, count, Charsets.UTF_8)
                    if (captured.length < JarvisCodingAgentPolicy.MAX_CAPTURED_OUTPUT_CHARS) {
                        captured.append(chunk.take(JarvisCodingAgentPolicy.MAX_CAPTURED_OUTPUT_CHARS - captured.length))
                    }
                    onOutput(chunk)
                }
            }
            repeat(50) {
                session.exitCode?.let { return CommandReport(it, captured.toString()) }
                Thread.sleep(100)
            }
            return CommandReport(session.exitCode ?: -1, captured.toString())
        } finally {
            session.close()
            cancellationMonitor.interrupt()
        }
    }
}