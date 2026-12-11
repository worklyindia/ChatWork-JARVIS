package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class JarvisCodingAgentPolicyTest {
    @Test fun codingIntentRecognizesDirectHinglishSoftwareTasks() {
        assertTrue(JarvisCodingAgentPolicy.isCodingTaskPrompt("Website ka kaam karo"))
        assertTrue(JarvisCodingAgentPolicy.isCodingTaskPrompt("App ka kaam fix karo"))
        assertTrue(JarvisCodingAgentPolicy.isCodingTaskPrompt("Software ka kaam shuru karo"))
        assertTrue(JarvisCodingAgentPolicy.isCodingTaskPrompt("Website bana do"))
        assertTrue(JarvisCodingAgentPolicy.isCodingTaskPrompt("App ka kaam fix karo"))
        assertTrue(JarvisCodingAgentPolicy.isCodingTaskPrompt("Please fix the Android app crash"))
        assertTrue(JarvisCodingAgentPolicy.isCodingTaskPrompt("Check and update the website"))
    }

    @Test fun ordinaryQuestionsAboutSoftwareDoNotStartCodingAgent() {
        assertFalse(JarvisCodingAgentPolicy.isCodingTaskPrompt("What is software development?"))
        assertFalse(JarvisCodingAgentPolicy.isCodingTaskPrompt("Which app is best for notes?"))
        assertFalse(JarvisCodingAgentPolicy.isCodingTaskPrompt("Explain how websites work"))
    }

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
    @Test fun pythonPreviewServerIsRecognizedAndInvalidPortsAreNotDetached() {
        assertEquals(8080, JarvisCodingAgentPolicy.pythonHttpServerPort(listOf("python3", "-m", "http.server", "8080")))
        assertEquals(8000, JarvisCodingAgentPolicy.pythonHttpServerPort(listOf("python", "-m", "http.server")))
        assertNull(JarvisCodingAgentPolicy.pythonHttpServerPort(listOf("python3", "-m", "http.server", "80")))
        assertNull(JarvisCodingAgentPolicy.pythonHttpServerPort(listOf("python3", "-c", "print(1)")))
        assertNull(JarvisCodingAgentPolicy.pythonHttpServerPort(listOf("node", "server.js")))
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
    @Test fun routineCodingAndAllowlistedPackagesRunWithoutRepeatedApproval() {
        assertFalse(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("apt-get", "update")))
        assertFalse(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("apt-get", "install", "-y", "python3", "git")))
        assertFalse(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("gradle", "test")))
        assertFalse(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("git", "status")))
        assertTrue(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("apt-get", "install", "-y", "unknown-package")))
    }

    @Test fun externalAndDestructiveActionsStillRequireApproval() {
        assertTrue(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("git", "clone", "https://example.invalid/repo")))
        assertTrue(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("npm", "install")))
        assertTrue(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("rm", "generated.py")))
        assertTrue(JarvisCodingAgentPolicy.commandNeedsConfirmation(listOf("python3", "-c", "print(1)")))
    }

    @Test fun outputCaptureIsBounded() {
        val clipped = JarvisCodingAgentPolicy.boundedOutput("x".repeat(20_000))
        assertTrue(clipped.length < 12_100)
        assertTrue(clipped.contains("output truncated"))
    }
}