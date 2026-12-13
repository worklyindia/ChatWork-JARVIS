package com.worklyindia.aivoice.openuiphone.util

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * A group created inside OpenUI Phone. Groups are stored locally on the device
 * (app private preferences), so they can always be created, renamed, refilled and
 * deleted, even on devices whose ContactsProvider forbids writing system groups.
 */
data class LocalContactGroup(
  val id: Long,
  val title: String,
  val memberIds: List<Long> = emptyList()
) {
  val memberCount: Int get() = memberIds.distinct().size
}

object ContactGroupsStore {
  private const val PREFS = "openui_contact_groups"
  private const val KEY_GROUPS = "groups"

  private fun prefs(context: Context) =
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  fun load(context: Context): List<LocalContactGroup> {
    val raw = try {
      prefs(context).getString(KEY_GROUPS, null)
    } catch (_: Exception) {
      null
    } ?: return emptyList()

    return try {
      val array = JSONArray(raw)
      val result = mutableListOf<LocalContactGroup>()
      for (index in 0 until array.length()) {
        val obj = array.optJSONObject(index) ?: continue
        val id = obj.optLong("id", -1L)
        val title = obj.optString("title", "").trim()
        if (id <= 0 || title.isEmpty()) continue
        val membersArray = obj.optJSONArray("members") ?: JSONArray()
        val members = mutableListOf<Long>()
        for (memberIndex in 0 until membersArray.length()) {
          val memberId = membersArray.optLong(memberIndex, -1L)
          if (memberId > 0) members.add(memberId)
        }
        result.add(LocalContactGroup(id, title, members.distinct()))
      }
      result.sortedBy { it.title.lowercase() }
    } catch (_: Exception) {
      emptyList()
    }
  }

  private fun persist(context: Context, groups: List<LocalContactGroup>) {
    try {
      val array = JSONArray()
      groups.forEach { group ->
        val obj = JSONObject()
        obj.put("id", group.id)
        obj.put("title", group.title)
        val members = JSONArray()
        group.memberIds.distinct().forEach { members.put(it) }
        obj.put("members", members)
        array.put(obj)
      }
      prefs(context).edit().putString(KEY_GROUPS, array.toString()).apply()
    } catch (_: Exception) {}
  }

  fun create(context: Context, title: String): LocalContactGroup? {
    val cleanTitle = title.trim()
    if (cleanTitle.isEmpty()) return null
    val groups = load(context).toMutableList()
    val newId = (groups.maxOfOrNull { it.id } ?: 0L) + 1L
    val group = LocalContactGroup(newId, cleanTitle)
    groups.add(group)
    persist(context, groups)
    return group
  }

  fun rename(context: Context, groupId: Long, title: String): Boolean {
    val cleanTitle = title.trim()
    if (cleanTitle.isEmpty()) return false
    val groups = load(context).toMutableList()
    val index = groups.indexOfFirst { it.id == groupId }
    if (index < 0) return false
    groups[index] = groups[index].copy(title = cleanTitle)
    persist(context, groups)
    return true
  }

  fun delete(context: Context, groupId: Long): Boolean {
    val groups = load(context).toMutableList()
    val removed = groups.removeAll { it.id == groupId }
    if (removed) persist(context, groups)
    return removed
  }

  fun setMembers(context: Context, groupId: Long, memberIds: Collection<Long>): Boolean {
    val groups = load(context).toMutableList()
    val index = groups.indexOfFirst { it.id == groupId }
    if (index < 0) return false
    groups[index] = groups[index].copy(memberIds = memberIds.distinct())
    persist(context, groups)
    return true
  }

  fun toggleMember(context: Context, groupId: Long, contactId: Long): Boolean {
    val groups = load(context).toMutableList()
    val index = groups.indexOfFirst { it.id == groupId }
    if (index < 0) return false
    val group = groups[index]
    val members = group.memberIds.toMutableList()
    if (members.contains(contactId)) {
      members.remove(contactId)
    } else {
      members.add(contactId)
    }
    groups[index] = group.copy(memberIds = members.distinct())
    persist(context, groups)
    return true
  }

  /** Drops members that no longer exist in the phone book. */
  fun pruneMissingMembers(context: Context, existingContactIds: Set<Long>): List<LocalContactGroup> {
    val groups = load(context)
    var changed = false
    val cleaned = groups.map { group ->
      val filtered = group.memberIds.filter { existingContactIds.contains(it) }
      if (filtered.size != group.memberIds.size) {
        changed = true
        group.copy(memberIds = filtered)
      } else {
        group
      }
    }
    if (changed) persist(context, cleaned)
    return cleaned
  }
}
