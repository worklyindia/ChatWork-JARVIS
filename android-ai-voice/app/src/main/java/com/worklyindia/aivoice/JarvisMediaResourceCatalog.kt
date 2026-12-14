package com.worklyindia.aivoice

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Account-scoped resource catalogue for provider voices, speech models and avatars.
 * Only resources explicitly selected by the user are persisted as active choices.
 */
internal object JarvisMediaResourceCatalog {
    data class Resource(val id:String,val name:String,val detail:String="",val previewUrl:String="",val imageUrl:String="",val videoUrl:String="",val metadata:String="")

    private const val PREF="chatwork_jarvis_media_resources_v1"
    private const val FETCH_CACHE_TTL_MS = 6L * 60L * 60L * 1000L
    private fun prefs(c:Context)=c.getSharedPreferences(PREF,Context.MODE_PRIVATE)
    private fun key(providerId:String,category:JarvisMediaApiStore.Category)="${category.id}_${providerId}"

    private fun encodeResources(resources:List<Resource>):String {
        val array=JSONArray()
        resources.distinctBy{it.id}.forEach{array.put(JSONObject()
            .put("id",it.id).put("name",it.name).put("detail",it.detail)
            .put("preview_url",it.previewUrl).put("image_url",it.imageUrl)
            .put("video_url",it.videoUrl).put("metadata",it.metadata))}
        return array.toString()
    }

    private fun decodeResources(raw:String?):List<Resource> = runCatching {
        val array=JSONArray(raw ?: "[]")
        (0 until array.length()).mapNotNull{i->array.optJSONObject(i)?.let{o->
            val id=o.optString("id").trim()
            if(id.isBlank()) null else Resource(id,o.optString("name",id),o.optString("detail"),
                o.optString("preview_url"),o.optString("image_url"),o.optString("video_url"),o.optString("metadata"))
        }}
    }.getOrDefault(emptyList())

    fun cachedFetched(c:Context,providerId:String,category:JarvisMediaApiStore.Category):List<Resource> =
        decodeResources(prefs(c).getString("fetched_${key(providerId,category)}",null))

    /** True only when the provider has a documented list endpoint or a curated built-in catalogue. */
    fun supportsAutomatic(providerId:String):Boolean = providerId in setOf(
        "elevenlabs", "groq-whisper", "tavus", "heygen", "simli",
        "groq-tts", "elevenlabs-stt", "sarvam-stt", "sarvam",
        "deepgram-stt", "deepgram-tts", "maya-clone"
    )

    fun modeLabel(providerId:String):String = when(providerId) {
        "elevenlabs", "groq-whisper", "tavus", "heygen", "simli" -> "Account resources · Automatic Fetch"
        "groq-tts" -> "Verified built-in Orpheus voice catalogue"
        "elevenlabs-stt" -> "Verified built-in Scribe model catalogue"
        "sarvam-stt" -> "Verified built-in Saaras model catalogue"
        "sarvam" -> "Verified built-in Bulbul v4 speaker catalogue"
        "deepgram-stt", "deepgram-tts" -> "Provider model catalogue · Automatic Fetch"
        "maya-clone" -> "Saved personal voice profiles · Automatic Fetch"
        else -> "Automatic resource discovery unavailable"
    }

    fun fetch(context:Context,entry:JarvisMediaApiStore.Entry,forceRefresh:Boolean=false):List<Resource> {
        val id=entry.provider.id
        val category=entry.provider.category
        val cachePrefs=prefs(context)
        val cacheKey="fetched_${key(id,category)}"
        val cached=decodeResources(cachePrefs.getString(cacheKey,null))
        val cachedAt=cachePrefs.getLong("${cacheKey}_at",0L)
        if(!forceRefresh && cached.isNotEmpty() && System.currentTimeMillis()-cachedAt in 0..FETCH_CACHE_TTL_MS) {
            return cached
        }
        val base=entry.endpoint.trimEnd('/')
        val fetched=when(id) {
            "elevenlabs" -> {
                val all=mutableListOf<Resource>()
                var token:String?=null
                var page=0
                var more=true
                val seenTokens=mutableSetOf<String>()
                while(more){
                    val suffix=token?.let{"&next_page_token="+java.net.URLEncoder.encode(it,"UTF-8")}.orEmpty()
                    val root=getJson("$base/v2/voices?page_size=100"+suffix,entry.apiKey,"xi-api-key","")
                    all+=root.optJSONArray("voices").toResources("voice_id","name","preview_url")
                    token=root.optString("next_page_token").takeIf{it.isNotBlank()&&it!="null"}
                    more=token!=null&&root.optBoolean("has_more")&&seenTokens.add(token)
                    page++
                }
                all
            }
            "tavus" -> {
                val all=mutableListOf<Resource>()
                var page=1
                var more=true
                while(more){
                    val root=getJson("$base/v2/replicas?limit=100&page="+page,entry.apiKey,"x-api-key","")
                    val batch=(root.optJSONArray("data") ?: root.optJSONArray("replicas")).toResources("replica_id","replica_name")
                    all+=batch
                    more=batch.size>=100
                    page++
                }
                all
            }
            "heygen" -> {
                val all=mutableListOf<Resource>()
                var token:String?=null
                val seen=mutableSetOf<String>()
                var more=true
                while(more){
                    val suffix=token?.let{"?page_token="+java.net.URLEncoder.encode(it,"UTF-8")}.orEmpty()
                    val root=getJson("$base/v1/avatars"+suffix,entry.apiKey,"X-API-KEY","")
                    val data=root.optJSONObject("data")
                    val list=root.optJSONArray("avatars") ?: data?.optJSONArray("avatars") ?: root.optJSONArray("data")
                    all+=list.toResources("avatar_id","avatar_name")
                    token=(root.optString("next_page_token").takeIf{it.isNotBlank()&&it!="null"}
                        ?: data?.optString("next_page_token")?.takeIf{it.isNotBlank()&&it!="null"})
                    more=token!=null&&seen.add(token)
                }
                all
            }
            "simli" -> getJsonArray("$base/faces",entry.apiKey,"x-simli-api-key","")
                .toResources("id","name")
            "groq-tts" -> listOf(
                Resource("autumn","Autumn","English · Female"),
                Resource("diana","Diana","English · Female"),
                Resource("hannah","Hannah","English · Female"),
                Resource("austin","Austin","English · Male"),
                Resource("daniel","Daniel","English · Male"),
                Resource("troy","Troy","English · Male"),
                Resource("abdullah","Abdullah","Arabic · Male"),
                Resource("fahad","Fahad","Arabic · Male"),
                Resource("sultan","Sultan","Arabic · Male"),
                Resource("lulwa","Lulwa","Arabic · Female"),
                Resource("noura","Noura","Arabic · Female"),
                Resource("aisha","Aisha","Arabic · Female")
            )
            "groq-whisper" -> {
                val root=getJson("$base/models",entry.apiKey,"Authorization","Bearer ")
                root.optJSONArray("data").toResources("id","id").filter{it.id.contains("whisper",true)}
            }
            "deepgram-stt", "deepgram-tts" -> {
                val root=getJson("$base/v1/models",entry.apiKey,"Authorization","Token ")
                val array=if(id=="deepgram-stt")root.optJSONArray("stt") else root.optJSONArray("tts")
                val field=if(id=="deepgram-stt")"canonical_name" else "canonical_name"
                array.toResources(field,field).ifEmpty {
                    val fallback=if(id=="deepgram-stt") listOf("nova-3","nova-2") else listOf("aura-2-thalia-en","aura-2-asteria-en")
                    fallback.map{Resource(it,it,"Provider-supported model catalogue")}
                }
            }
            "maya-clone" -> {
                val root=getJson("$base/v1/voices",entry.apiKey,"Authorization","Bearer ")
                val array=root.optJSONArray("voices") ?: JSONArray()
                (0 until array.length()).mapNotNull { index ->
                    val item=array.optJSONObject(index) ?: return@mapNotNull null
                    val voiceId=item.optString("id").trim()
                    val mode=item.optString("mode")
                    if(voiceId.isBlank() || mode !in setOf("spk","icl","icl_spk")) null
                    else Resource(voiceId,voiceId,"Personal clone · "+item.optString("ref_lang").ifBlank{"Multilingual"})
                }
            }
            "elevenlabs-stt" -> listOf(
                Resource("scribe_v2","Scribe v2","Speech recognition"),
                Resource("scribe_v2_realtime","Scribe v2 Realtime","Live speech recognition")
            )
            "sarvam" -> listOf(
                // The current ChatWork Sarvam adapter calls bulbul:v4-flash.
                // Do not mix Bulbul v3 speakers into this v4-only selector.
                Resource("shubh_enhi_ads","Shubh · English/Hindi","Bulbul v4 speaker"),
                Resource("simran_en_customer","Simran · English","Bulbul v4 speaker")
            )
            "sarvam-stt" -> listOf(Resource("saaras:v4","Saaras v4","Speech recognition · 23 languages"))
            else -> error("Automatic Fetch is not available for this provider. Use Manual Add.")
        }
        val result=fetched.distinctBy{it.id}
        check(result.isNotEmpty()){"Provider returned no selectable resources."}
        cachePrefs.edit()
            .putString(cacheKey,encodeResources(result))
            .putLong("${cacheKey}_at",System.currentTimeMillis())
            .apply()
        return result
    }

    fun saveSelected(c:Context,providerId:String,category:JarvisMediaApiStore.Category,resources:List<Resource>) {
        check(prefs(c).edit().putString(key(providerId,category),encodeResources(resources)).commit()){"Could not save selected resources."}
    }

    fun mergeFetched(c:Context,providerId:String,category:JarvisMediaApiStore.Category,resources:List<Resource>) {
        // Refresh replaces the provider-fetched selection but preserves every manual item.
        val manual=selected(c,providerId,category).filter{it.detail=="Manual"}
        saveSelected(c,providerId,category,manual+resources)
    }

    fun selected(c:Context,providerId:String,category:JarvisMediaApiStore.Category):List<Resource> =
        decodeResources(prefs(c).getString(key(providerId,category),"[]"))

    /**
     * Migrate the single-resource fields stored on older API entries into the
     * current provider resource catalogue. The Manager can display that legacy
     * default while Text To Voice reads the catalogue; without this migration the
     * Manager shows a voice name but the TTS voice spinner is empty.
     */
    fun ensureLegacyEntryResource(c:Context,entry:JarvisMediaApiStore.Entry) {
        if (entry.resourceId.isBlank()) return
        val category=entry.provider.category
        if (selected(c,entry.provider.id,category).isEmpty()) {
            addManual(c,entry.provider.id,category,entry.resourceId,entry.resourceName.ifBlank{entry.resourceId})
        }
        if (default(c,entry.provider.id,category)==null) {
            selectDefault(c,entry.provider.id,category,entry.resourceId)
        }
    }

    fun addManual(c:Context,providerId:String,category:JarvisMediaApiStore.Category,id:String,name:String) {
        val cleanId=id.trim()
        require(cleanId.isNotBlank()){"Enter a resource ID."}
        val all=selected(c,providerId,category).filterNot{it.id==cleanId}
        saveSelected(c,providerId,category,all+Resource(cleanId,name.trim().ifBlank{cleanId},"Manual"))
        if(default(c,providerId,category)==null)selectDefault(c,providerId,category,cleanId)
    }

    fun remove(c:Context,providerId:String,category:JarvisMediaApiStore.Category,id:String) {
        val remaining=selected(c,providerId,category).filterNot{it.id==id}
        saveSelected(c,providerId,category,remaining)
        // Never leave a deleted resource as the provider's default selection.
        if(default(c,providerId,category)?.id==id) {
            selectDefault(c,providerId,category,remaining.firstOrNull()?.id)
        }
    }

    fun selectDefault(c:Context,providerId:String,category:JarvisMediaApiStore.Category,id:String?) {
        val valid=selected(c,providerId,category)
        require(id==null||valid.any{it.id==id}){"Choose a saved resource."}
        prefs(c).edit().apply{
            val k="default_${key(providerId,category)}"
            if(id==null)remove(k) else putString(k,id)
        }.commit()
    }

    fun default(c:Context,providerId:String,category:JarvisMediaApiStore.Category):Resource? {
        val id=prefs(c).getString("default_${key(providerId,category)}",null) ?: return null
        return selected(c,providerId,category).firstOrNull{it.id==id}
    }

    private fun getJsonArray(url:String,secret:String,header:String,prefix:String):JSONArray {
        val connection=(URL(url).openConnection() as HttpURLConnection).apply{
            requestMethod="GET";connectTimeout=12000;readTimeout=20000
            setRequestProperty("Accept","application/json")
            setRequestProperty(header,prefix+secret.trim())
        }
        try{
            val code=connection.responseCode
            val raw=(if(code in 200..299)connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use{it.readText()}.orEmpty()
            check(code in 200..299){"Resource fetch failed · HTTP $code · "+raw.take(180)}
            return JSONArray(raw)
        }finally{connection.disconnect()}
    }

    private fun getJson(url:String,secret:String,header:String,prefix:String):JSONObject {
        val connection=(URL(url).openConnection() as HttpURLConnection).apply{
            requestMethod="GET";connectTimeout=12000;readTimeout=20000
            setRequestProperty("Accept","application/json")
            setRequestProperty(header,prefix+secret.trim())
        }
        try{
            val code=connection.responseCode
            val raw=(if(code in 200..299)connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use{it.readText()}.orEmpty()
            check(code in 200..299){"Resource fetch failed · HTTP $code · "+raw.take(180)}
            return JSONObject(raw)
        }finally{connection.disconnect()}
    }

    private fun JSONArray?.toResources(idField:String,nameField:String,previewField:String?=null):List<Resource> {
        val array=this ?: return emptyList()
        return (0 until array.length()).mapNotNull{i->
            val o=array.optJSONObject(i) ?: return@mapNotNull null
            val id=o.optString(idField).trim()
            if(id.isBlank()) null else Resource(id,o.optString(nameField).ifBlank{id},detail=buildString{listOf("description","gender","language","type","status").forEach{field->o.optString(field).takeIf{it.isNotBlank()&&it!="null"}?.let{if(isNotEmpty())append(" · ");append(it)}}},previewUrl=previewField?.let{o.optString(it)}.orEmpty().ifBlank{o.optString("preview_url")},imageUrl=listOf("image_url","thumbnail_url","preview_image_url","avatar_image_url","image").firstNotNullOfOrNull{field->o.optString(field).takeIf{it.startsWith("https://")}}.orEmpty(),videoUrl=listOf("video_url","preview_video_url","sample_video_url").firstNotNullOfOrNull{field->o.optString(field).takeIf{it.startsWith("https://")}}.orEmpty(),metadata=o.toString())
        }
    }
}
