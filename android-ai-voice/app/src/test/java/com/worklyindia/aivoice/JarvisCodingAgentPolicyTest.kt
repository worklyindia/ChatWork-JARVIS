package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class JarvisCodingAgentPolicyTest {
    @Test fun workspaceRejectsTraversalAndAbsolutePaths() {
        assertNotNull(JarvisCodingAgentPolicy.validateWorkspacePath("../outside"))
        assertNotNull(JarvisCodingAgentPolicy.validateWorkspacePath("/data/local/tmp"))
        assertNotNull(JarvisCodingAgentPolicy.validateWorkspacePath("src/../../secret"))
        assertNull(JarvisCodingAgentPolicy.validateWorkspacePath("project/src/Main.kt"))
    }
    @Test fun commandsAreArgvAndBounded() {
        assertNotNull(JarvisCodingAgentPolicy.validateCommandArguments(emptyList()))
        assertNotNull(JarvisCodingAgentPolicy.validateCommandArguments(listOf("python3", "x".repeat(2049))))
        assertNull(JarvisCodingAgentPolicy.validateCommandArguments(listOf("python3", "--version")))
    }
    @Test fun packageInstallUsesReviewedCatalogAndAlwaysNeedsApproval() {
        assertNull(JarvisCodingAgentPolicy.validatePackageInstall(listOf("python3", "git", "nodejs", "default-jdk")))
        assertNotNull(JarvisCodingAgentPolicy.validatePackageInstall(listOf("python3", "unknown-package")))
        assertTrue(JarvisCodingAgentPolicy.packageInstallNeedsConfirmation())
    }
    @Test fun networkShellAndDestructiveCommandsRequireConfirmation() {
        assertTrue(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("bash", "-c", "echo hi")))
        assertTrue(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("git", "push", "origin", "main")))
        assertTrue(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("rm", "-rf", "project")))
        assertFalse(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("python3", "--version")))
    }
    @Test fun codingTaskCannotCompleteWithoutReviewAndRequiredChecks() {
        val good = JarvisCodingVerification(true, true, true, true, true)
        assertTrue(JarvisCodingAgentPolicy.canDeclareComplete(JarvisCodingTaskKind.CODE, good))
        assertFalse(JarvisCodingAgentPolicy.canDeclareComplete(JarvisCodingTaskKind.CODE, good.copy(changedFilesReviewed = false)))
        assertFalse(JarvisCodingAgentPolicy.canDeclareComplete(JarvisCodingTaskKind.CODE, good.copy(testsPassed = false)))
        assertFalse(JarvisCodingAgentPolicy.canDeclareComplete(JarvisCodingTaskKind.ANDROID_APP, good.copy(buildRequired = false)))
        assertFalse(JarvisCodingAgentPolicy.canDeclareComplete(JarvisCodingTaskKind.CODE, good.copy(executionRequired = true, executionPassed = false)))
        assertTrue(JarvisCodingAgentPolicy.canDeclareComplete(JarvisCodingTaskKind.CODE, good.copy(executionRequired = true, executionPassed = true)))
        assertTrue(JarvisCodingAgentPolicy.canDeclareComplete(JarvisCodingTaskKind.ANDROID_APP, good))
    }
    @Test fun packageAndNetworkCommandsRequireApproval() {
        assertTrue(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("apt-get", "install", "python3")))
        assertTrue(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("git", "clone", "https://example.invalid/repo")))
        assertTrue(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("npm", "install")))
        assertTrue(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("rm", "generated.py")))
        assertTrue(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("python3", "-c", "print(1)")))
        assertFalse(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("git", "status")))
    }

    @Test fun outputCaptureIsBounded() {
        val clipped = JarvisCodingAgentPolicy.boundedOutput("x".repeat(20_000))
        assertTrue(clipped.length < 12_100)
        assertTrue(clipped.contains("output truncated"))
    }
}