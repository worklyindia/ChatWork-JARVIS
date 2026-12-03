package com.worklyindia.aivoice

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Durable, bounded persistence for the reusable JARVIS skill catalogue.
 *
 * This stores descriptors only: executable code is never persisted or loaded.
 * Every skill still requires a separately registered, trusted executor and
 * the capability checks in JarvisSkillRegistry.
 */
class JarvisPersistentSkillRegistry(context: Context) : JarvisSkillCatalog {
    private val lock = Any()
    private val file = AtomicFile(File(context.noBackupFilesDir, FILE_NAME))
    private val registry = JarvisSkillRegistry()

    init {
        synchronized(lock) { loadFromDisk() }
    }

    fun register(skill: JarvisSkillDescriptor) = synchronized(lock) {
        registry.register(skill)
        persist()
    }

    fun replace(skill: JarvisSkillDescriptor) = synchronized(lock) {
        registry.replace(skill)
        persist()
    }

    override fun find(id: String): JarvisSkillDescriptor? = synchronized(lock) {
        registry.find(id)
    }

    override fun list(): List<JarvisSkillDescriptor> = synchronized(lock) {
        registry.list()
    }

    override fun allowed(id: String, grantedCapabilities: Set<String>): Boolean = synchronized(lock) {
        registry.allowed(id, grantedCapabilities)
    }

    private fun persist() {
        val snapshot = registry.list()
        require(snapshot.size <= MAX_SKILLS) { "Skill catalogue exceeds the limit." }
        val array = JSONArray()
        snapshot.forEach { skill ->
            val capabilities = JSONArray()
            skill.requiredCapabilities.sorted().forEach { capabilities.put(it) }
            array.put(JSONObject()
                .put("id", skill.id)
                .put("version", skill.version)
                .put("description", skill.description)
                .put("requiredCapabilities", capabilities)
                .put("risk", skill.risk.name)
                .put("requiresConfirmation", skill.requiresConfirmation))
        }
        val bytes = array.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_FILE_BYTES) { "Skill catalogue is too large." }

        var output: FileOutputStream? = null
        try {
            output = file.startWrite()
            output.write(bytes)
            output.fd.sync()
            file.finishWrite(output)
        } catch (error: Exception) {
            output?.let(file::failWrite)
            throw IllegalStateException("Could not persist the JARVIS skill catalogue.", error)
        }
    }

    private fun loadFromDisk() {
        if (!file.baseFile.exists()) return
        val bytes = try {
            FileInputStream(file.baseFile).use { input ->
                val data = input.readBytes()
                require(data.size <= MAX_FILE_BYTES) { "Stored skill catalogue is too large." }
                data
            }
        } catch (error: Exception) {
            throw IllegalStateException("Could not read the JARVIS skill catalogue.", error)
        }
        val array = try {
            JSONArray(String(bytes, Charsets.UTF_8))
        } catch (error: Exception) {
            throw IllegalStateException("Stored JARVIS skill catalogue is invalid.", error)
        }
        require(array.length() <= MAX_SKILLS) { "Stored skill catalogue exceeds the limit." }

        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index)
                ?: error("Stored skill entry is invalid.")
            val capabilitiesJson = item.optJSONArray("requiredCapabilities")
                ?: error("Stored skill capabilities are missing.")
            require(capabilitiesJson.length() <= MAX_CAPABILITIES) {
                "Stored skill has too many capabilities."
            }
            val capabilities = linkedSetOf<String>()
            for (capabilityIndex in 0 until capabilitiesJson.length()) {
                val capability = capabilitiesJson.optString(capabilityIndex)
                require(capability.isNotBlank() && capabilities.add(capability)) {
                    "Stored skill capability is invalid or duplicated."
                }
            }
            val risk = runCatching {
                JarvisSkillRisk.valueOf(item.getString("risk"))
            }.getOrElse { error("Stored skill risk is invalid.") }
            registry.register(
                JarvisSkillDescriptor(
                    id = item.getString("id"),
                    version = item.getInt("version"),
                    description = item.getString("description"),
                    requiredCapabilities = capabilities,
                    risk = risk,
                    requiresConfirmation = item.getBoolean("requiresConfirmation")
                )
            )
        }
    }

    private companion object {
        const val FILE_NAME = "jarvis-skills-v1.json"
        const val MAX_SKILLS = 256
        const val MAX_CAPABILITIES = 32
        const val MAX_FILE_BYTES = 256 * 1024
    }
}
