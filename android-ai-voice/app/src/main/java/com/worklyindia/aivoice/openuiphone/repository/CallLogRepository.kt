package com.worklyindia.aivoice.openuiphone.repository

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.worklyindia.aivoice.openuiphone.model.RecentCall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

interface CallLogRepository {
    fun getCallLogs(context: Context): Flow<List<RecentCall>>
}

class CallLogRepositoryImpl : CallLogRepository {
    override fun getCallLogs(context: Context): Flow<List<RecentCall>> = flow {
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CALL_LOG
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            emit(emptyList())
            return@flow
        }

        val callList = mutableListOf<RecentCall>()
        val contentResolver = context.contentResolver

        val projection = arrayOf(
            CallLog.Calls._ID,
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION
        )

        try {
            val cursor = contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                null,
                null,
                "${CallLog.Calls.DATE} DESC"
            )

            val nameLookupCache = mutableMapOf<String, Pair<String?, String?>>()

            cursor?.use { c ->
                val idIdx = c.getColumnIndex(CallLog.Calls._ID)
                val numIdx = c.getColumnIndex(CallLog.Calls.NUMBER)
                val nameIdx = c.getColumnIndex(CallLog.Calls.CACHED_NAME)
                val typeIdx = c.getColumnIndex(CallLog.Calls.TYPE)
                val dateIdx = c.getColumnIndex(CallLog.Calls.DATE)
                val durIdx = c.getColumnIndex(CallLog.Calls.DURATION)

                val todayCal = Calendar.getInstance()
                val timeFormat = SimpleDateFormat("h:mm a", Locale.ENGLISH)
                val dateFormat = SimpleDateFormat("d MMMM yyyy", Locale.ENGLISH)

                while (c.moveToNext() && callList.size < 250) {
                    val id = if (idIdx >= 0) c.getLong(idIdx) else System.currentTimeMillis()
                    val number = if (numIdx >= 0) (c.getString(numIdx) ?: "") else ""
                    // Call-log CACHED_NAME can be stale or belong to a previously matched
                    // contact. Resolve the current number against the live phone book only.
                    var name: String? = null
                    var photoUri: String? = null

                    if (number.isNotBlank()) {
                        if (nameLookupCache.containsKey(number)) {
                            val cached = nameLookupCache[number]
                            if (cached?.first != null) {
                                name = cached.first
                                photoUri = cached.second
                            }
                        } else {
                            try {
                                val lookupUri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
                                val lookupCursor = contentResolver.query(
                                    lookupUri,
                                    arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup.PHOTO_URI),
                                    null,
                                    null,
                                    null
                                )
                                lookupCursor?.use { lc ->
                                    if (lc.moveToFirst()) {
                                        val dNameIdx = lc.getColumnIndex(ContactsContract.PhoneLookup.DISPLAY_NAME)
                                        val pUriIdx = lc.getColumnIndex(ContactsContract.PhoneLookup.PHOTO_URI)
                                        val resolved = if (dNameIdx >= 0) lc.getString(dNameIdx) else null
                                        val photo = if (pUriIdx >= 0) lc.getString(pUriIdx) else null
                                        nameLookupCache[number] = Pair(resolved, photo)
                                        if (!resolved.isNullOrBlank()) {
                                            name = resolved
                                            photoUri = photo
                                        }
                                    } else {
                                        nameLookupCache[number] = Pair(null, null)
                                    }
                                }
                            } catch (_: Exception) {
                                nameLookupCache[number] = Pair(null, null)
                            }
                        }
                    }

                    val finalName = if (!name.isNullOrBlank()) name!! else if (number.isNotBlank()) number else "Unknown"

                    val callType = if (typeIdx >= 0) c.getInt(typeIdx) else CallLog.Calls.INCOMING_TYPE
                    val timestamp = if (dateIdx >= 0) c.getLong(dateIdx) else System.currentTimeMillis()
                    val durationSec = if (durIdx >= 0) c.getLong(durIdx) else 0L

                    val callCal = Calendar.getInstance().apply { timeInMillis = timestamp }
                    val dateGroup = when {
                        todayCal.get(Calendar.YEAR) == callCal.get(Calendar.YEAR) &&
                        todayCal.get(Calendar.DAY_OF_YEAR) == callCal.get(Calendar.DAY_OF_YEAR) -> "Today"

                        todayCal.get(Calendar.YEAR) == callCal.get(Calendar.YEAR) &&
                        todayCal.get(Calendar.DAY_OF_YEAR) - callCal.get(Calendar.DAY_OF_YEAR) == 1 -> "Yesterday"

                        else -> dateFormat.format(callCal.time)
                    }

                    val timeStr = timeFormat.format(callCal.time)
                    val isIncoming = callType == CallLog.Calls.INCOMING_TYPE || callType == CallLog.Calls.MISSED_TYPE || callType == CallLog.Calls.REJECTED_TYPE
                    val isMissed = callType == CallLog.Calls.MISSED_TYPE || callType == CallLog.Calls.REJECTED_TYPE

                    val mins = durationSec / 60
                    val secs = durationSec % 60
                    val durText = if (mins > 0) "$mins min $secs sec" else "$secs sec"
                    val callTypeDetails = when (callType) {
                        CallLog.Calls.INCOMING_TYPE -> "Incoming call, $durText"
                        CallLog.Calls.OUTGOING_TYPE -> "Outgoing call, $durText"
                        CallLog.Calls.MISSED_TYPE -> "Missed call"
                        CallLog.Calls.REJECTED_TYPE -> "Declined call"
                        else -> "Call, $durText"
                    }

                    callList.add(
                        RecentCall(
                            id = id,
                            name = finalName,
                            number = number,
                            time = timeStr,
                            dateGroup = dateGroup,
                            count = 1,
                            callTypeDetails = callTypeDetails,
                            phoneType = "Mobile",
                            isIncoming = isIncoming,
                            isMissed = isMissed,
                            photoUri = photoUri
                        )
                    )
                }
            }
        } catch (_: Exception) {}

        emit(callList)
    }.flowOn(Dispatchers.IO)
}
