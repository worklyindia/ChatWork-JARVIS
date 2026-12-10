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
        return root.isDirectory && File(root, "etc/debian_version").isFile && File(root, "usr/bin/apt-get").exists()
    }

    fun installedSizeMb(): Long =
        rootfsDirectory().walkTopDown().filter { it.isFile }.sumOf { it.length() } / (1024L * 1024L)

    fun prepareRuntime() {
        check(Build.VERSION.SDK_INT >= 28) {
            "Embedded Linux requires Android 9 or later. ChatWork itself still supports Android 8.0."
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

    fun installDebian(onOutput: (String) -> Unit): Int {
        prepareRuntime()
        val session = ProotLauncher(host).runCommand(listOf("install", "debian", "--override-alias", "debian"))
            ?: error("Could not start the embedded PRoot installer.")
        val report = consume(session, onOutput)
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

    fun execute(arguments: List<String>, approved: Boolean = false, onOutput: (String) -> Unit = {}): CommandResult {
        JarvisCodingAgentPolicy.validateCommandArguments(arguments)?.let { return CommandResult.Rejected(it) }
        if (JarvisCodingAgentPolicy.commandNeedsConfirmation(arguments) && !approved) {
            return CommandResult.NeedsConfirmation("This command can install packages, access the network, publish code, or change protected state.")
        }
        if (!isDebianInstalled()) return CommandResult.Rejected("Install Debian before running coding commands.")
        prepareRuntime()
        val cli = File(host.prefixDir, "bin/pr-cli").absolutePath
        val command = listOf(cli, "login", "debian", "--user", "root", "--") + arguments
        val session = ProotLauncher(host).startCustomSession(command)
            ?: return CommandResult.Rejected("Linux process could not be started.")
        return CommandResult.Completed(consume(session, onOutput))
    }

    fun installPackages(packages: List<String>, approved: Boolean, onOutput: (String) -> Unit = {}): CommandReport {
        JarvisCodingAgentPolicy.validatePackageInstall(packages)?.let { throw IllegalArgumentException(it) }
        check(approved && JarvisCodingAgentPolicy.packageInstallNeedsConfirmation()) {
            "User confirmation is required before installing Linux packages."
        }
        val update = execute(listOf("apt-get", "update"), approved = true, onOutput = onOutput)
        val updateReport = (update as? CommandResult.Completed)?.report
            ?: error((update as? CommandResult.Rejected)?.reason ?: (update as? CommandResult.NeedsConfirmation)?.reason ?: "apt-get update failed.")
        check(updateReport.exitCode == 0) { "apt-get update failed with exit code " + updateReport.exitCode + "." }
        val install = execute(listOf("apt-get", "install", "-y") + packages, approved = true, onOutput = onOutput)
        val report = (install as? CommandResult.Completed)?.report
            ?: error((install as? CommandResult.Rejected)?.reason ?: (install as? CommandResult.NeedsConfirmation)?.reason ?: "Package installation failed.")
        check(report.exitCode == 0) { "Package installation failed with exit code " + report.exitCode + "." }
        return report
    }

    fun writeWorkspaceFile(relativePath: String, content: ByteArray): File {
        JarvisCodingAgentPolicy.validateWorkspacePath(relativePath)?.let { throw SecurityException(it) }
        check(isDebianInstalled()) { "Debian is not installed." }
        val workspace = File(rootfsDirectory(), "root/chatwork-workspace")
        check(!Files.isSymbolicLink(workspace.toPath())) { "Workspace root cannot be a symbolic link." }
        check(workspace.mkdirs() || workspace.isDirectory) { "Could not create coding workspace." }
        val root = workspace.canonicalFile
        var parent = workspace
        val parts = relativePath.split('/')
        for (segment in parts.dropLast(1)) {
            parent = File(parent, segment)
            check(!Files.isSymbolicLink(parent.toPath())) { "Symbolic links are not allowed in workspace paths." }
            check(parent.mkdirs() || parent.isDirectory) { "Could not create workspace directory." }
        }
        val target = File(parent, parts.last())
        check(!Files.isSymbolicLink(target.toPath())) { "Symbolic-link writes are not allowed." }
        check(target.canonicalFile.path.startsWith(root.path + File.separator)) {
            "Workspace path escaped the coding workspace."
        }
        val partial = File(parent, "." + target.name + "." + UUID.randomUUID() + ".part")
        partial.writeBytes(content)
        check(partial.renameTo(target)) { partial.delete(); "Could not atomically save workspace file." }
        return target
    }

    private fun consume(session: ProotLauncher.Session, onOutput: (String) -> Unit): CommandReport {
        val captured = StringBuilder()
        val bytes = ByteArray(4096)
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
        }
    }
}