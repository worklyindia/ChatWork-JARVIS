package com.worklyindia.aivoice

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Separate, encrypted credentials for speech and live-avatar providers. */
object JarvisMediaApiStore {
 enum class Category(val id:String,val title:String) { STT("stt","Voice to Text · STT"), TTS("tts","Text to Voice · TTS"), AVATAR("avatar","AI Video Call · Avatar") }
 data class Provider(val id:String,val label:String,val category:Category,val endpoint:String,val testPath:String,val authHeader:String="Authorization",val authPrefix:String="Bearer ")
 data class Entry(val id:String,val provider:Provider,val apiKey:String,val endpoint:String,val resourceId:String="",val resourceName:String="")
 val providers=listOf(
  Provider("groq-whisper","Groq Whisper · STT",Category.STT,"https://api.groq.com/openai/v1","/models"),
  Provider("deepgram-stt","Deepgram Nova · STT",Category.STT,"https://api.deepgram.com","/v1/projects","Authorization","Token "),
  Provider("elevenlabs-stt","ElevenLabs Scribe · STT",Category.STT,"https://api.elevenlabs.io","/v1/user","xi-api-key",""),
  Provider("sarvam-stt","Sarvam Saaras · STT",Category.STT,"https://api.sarvam.ai","/speech-to-text","api-subscription-key",""),
  Provider("groq-tts","Groq Orpheus · TTS",Category.TTS,"https://api.groq.com/openai/v1","/models"),
  Provider("elevenlabs","ElevenLabs Multilingual · TTS",Category.TTS,"https://api.elevenlabs.io","/v1/user","xi-api-key",""),
  Provider("deepgram-tts","Deepgram Aura · TTS",Category.TTS,"https://api.deepgram.com","/v1/projects","Authorization","Token "),
  Provider("sarvam","Sarvam Bulbul · TTS",Category.TTS,"https://api.sarvam.ai","/text-to-speech","api-subscription-key",""),
  Provider("maya-clone","Maya 2 Native · Personal Voice Clone",Category.TTS,"https://your-maya-clone-host.example","/health"),
  Provider("tavus","Tavus Conversational Video",Category.AVATAR,"https://tavusapi.com","/v2/replicas","x-api-key",""),
  Provider("heygen","HeyGen LiveAvatar",Category.AVATAR,"https://api.liveavatar.com","/v1/avatars","X-API-KEY",""),
  Provider("simli","Simli Avatar",Category.AVATAR,"https://api.simli.ai","/faces","x-simli-api-key","")
 )
 private const val PREF="chatwork_jarvis_media_apis"
 private const val ALIAS="chatwork_jarvis_media_api_key_v1"
 private fun prefs(c:Context)=c.getSharedPreferences(PREF,Context.MODE_PRIVATE)
 private fun encrypt(value:String):String { val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key());return Base64.encodeToString(cipher.iv+cipher.doFinal(value.toByteArray()),Base64.NO_WRAP) }
 private fun decrypt(value:String):String { val bytes=Base64.decode(value,Base64.NO_WRAP);require(bytes.size>12);val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes.copyOfRange(0,12)));return cipher.doFinal(bytes.copyOfRange(12,bytes.size)).toString(Charsets.UTF_8) }
 private fun key():SecretKey { val ks=java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null)};(ks.getKey(ALIAS,null) as? SecretKey)?.let{return it};val gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");gen.init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build());return gen.generateKey() }
 fun entries(c:Context,category:Category?=null):List<Entry> = runCatching { val a=JSONArray(prefs(c).getString("entries","[]")?:"[]");(0 until a.length()).mapNotNull { i->val o=a.optJSONObject(i)?:return@mapNotNull null;val p=providers.firstOrNull{it.id==o.optString("provider")}?:return@mapNotNull null;val secret=runCatching{decrypt(o.optString("key"))}.getOrNull().orEmpty();if(secret.isBlank())null else Entry(o.optString("id"),p,secret,o.optString("endpoint",p.endpoint),o.optString("resource_id"),o.optString("resource_name")) }.filter{category==null||it.provider.category==category} }.getOrDefault(emptyList())
 fun selected(c:Context,category:Category):Entry? {
  val id=prefs(c).getString("selected_"+category.id,null)?:return null
  val entry=entries(c,category).firstOrNull{it.id==id}?:return null
  val resource=JarvisMediaResourceCatalog.default(c,entry.provider.id,category)
  return if(resource!=null)entry.copy(resourceId=resource.id,resourceName=resource.name) else entry
 }
 fun select(c:Context,category:Category,id:String?) { require(id==null||entries(c,category).any{it.id==id}){"Select a tested, saved "+category.title+" API."};prefs(c).edit().apply{if(id==null)remove("selected_"+category.id) else putString("selected_"+category.id,id)}.commit() }
 @Synchronized fun save(c:Context,providerId:String,secret:String,endpoint:String,resourceId:String="",resourceName:String="") {
  val p=providers.firstOrNull{it.id==providerId}?:error("Choose a supported speech or avatar platform.")
  require(secret.isNotBlank()){"Enter the API key."};require(endpoint.startsWith("https://")){"Use a secure HTTPS endpoint."}
  val old=entries(c).filterNot{it.provider.id==providerId}
  val a=JSONArray()
  (old+Entry(providerId,p,secret,endpoint.trimEnd('/'),resourceId.trim(),resourceName.trim())).forEach{e->a.put(JSONObject().put("id",e.id).put("provider",e.provider.id).put("key",encrypt(e.apiKey)).put("endpoint",e.endpoint).put("resource_id",e.resourceId).put("resource_name",e.resourceName))}
  check(prefs(c).edit().putString("entries",a.toString()).commit()){"Could not save API credentials."}
 }
 @Synchronized fun move(c:Context,category:Category,id:String,delta:Int) {
  val all=entries(c).toMutableList()
  val categoryItems=all.filter{it.provider.category==category}.toMutableList()
  val from=categoryItems.indexOfFirst{it.id==id}
  val to=from+delta
  if(from<0||to !in categoryItems.indices)return
  val moved=categoryItems.removeAt(from)
  categoryItems.add(to,moved)
  val reordered=mutableListOf<Entry>()
  Category.values().forEach{cat->reordered.addAll(if(cat==category)categoryItems else all.filter{it.provider.category==cat})}
  val a=JSONArray()
  reordered.forEach{e->a.put(JSONObject().put("id",e.id).put("provider",e.provider.id).put("key",encrypt(e.apiKey)).put("endpoint",e.endpoint).put("resource_id",e.resourceId).put("resource_name",e.resourceName))}
  check(prefs(c).edit().putString("entries",a.toString()).commit()){"Could not reorder API cards."}
 }
 fun remove(c:Context,id:String) { val old=entries(c);val removed=old.firstOrNull{it.id==id}?:return;val a=JSONArray();old.filterNot{it.id==id}.forEach{e->a.put(JSONObject().put("id",e.id).put("provider",e.provider.id).put("key",encrypt(e.apiKey)).put("endpoint",e.endpoint).put("resource_id",e.resourceId).put("resource_name",e.resourceName))};val edit=prefs(c).edit().putString("entries",a.toString());if(prefs(c).getString("selected_"+removed.provider.category.id,null)==id)edit.remove("selected_"+removed.provider.category.id);check(edit.commit()){"Could not remove API."} }
 /** Real provider smoke tests: STT submits audio, TTS requests audio bytes, Avatar validates its resource endpoint. */
 fun test(context:Context,providerId:String,secret:String,baseEndpoint:String):String {
  val provider=providers.firstOrNull{it.id==providerId}?:error("Unsupported provider.")
  val entry=Entry("test_"+providerId,provider,secret,baseEndpoint.trimEnd('/'))
  val started=android.os.SystemClock.elapsedRealtime()
  return try {
   val message=testInternal(providerId,secret,baseEndpoint)
   JarvisApiLogStore.record(context,entry,200,android.os.SystemClock.elapsedRealtime()-started,responseSizeBytes=message.toByteArray(Charsets.UTF_8).size.toLong())
   message
  } catch(error:Throwable) {
   val status=Regex("HTTP\\s+(\\d{3})").find(error.message.orEmpty())?.groupValues?.getOrNull(1)?.toIntOrNull() ?: -1
   JarvisApiLogStore.record(context,entry,status,android.os.SystemClock.elapsedRealtime()-started,errorMessage=error.message)
   throw error
  }
 }
 private fun testInternal(providerId:String,secret:String,baseEndpoint:String):String {
  val p=providers.firstOrNull{it.id==providerId}?:error("Unsupported provider.")
  require(secret.isNotBlank()){"Enter the API key."}
  val base=baseEndpoint.trim().trimEnd('/')
  require(base.startsWith("https://")){"Endpoint must use HTTPS."}
  when(providerId) {
   "groq-whisper" -> {
    val raw=testMultipart(base+"/audio/transcriptions",secret,"Authorization","Bearer ",mapOf("model" to "whisper-large-v3-turbo","response_format" to "json"),"chatwork-test.wav","audio/wav",testWav())
    check(JSONObject(raw).has("text")){"Groq STT returned no transcript field."}
    return "Groq STT audio endpoint verified"
   }
   "deepgram-stt" -> {
    val raw=testRawAudio(base+"/v1/listen?model=nova-3&smart_format=true",secret,"Authorization","Token ",testWav())
    check(JSONObject(raw).optJSONObject("results")!=null){"Deepgram STT returned no results object."}
    return "Deepgram STT audio endpoint verified"
   }
   "elevenlabs-stt" -> {
    val raw=testMultipart(base+"/v1/speech-to-text",secret,"xi-api-key","",mapOf("model_id" to "scribe_v2"),"chatwork-test.wav","audio/wav",testWav())
    check(JSONObject(raw).has("text")){"ElevenLabs STT returned no transcript field."}
    return "ElevenLabs Scribe audio endpoint verified"
   }
   "sarvam-stt" -> {
    val raw=testMultipart(base+"/speech-to-text",secret,"api-subscription-key","",mapOf("model" to "saaras:v4","mode" to "transcribe","language_code" to "en-IN"),"chatwork-test.wav","audio/wav",testWav())
    check(JSONObject(raw).has("transcript")){"Sarvam STT returned no transcript field."}
    return "Sarvam Saaras audio endpoint verified"
   }
   "groq-tts" -> {
    val body=JSONObject().put("model","canopylabs/orpheus-v1-english").put("input","ChatWork API voice test").put("voice","autumn").put("response_format","wav").toString()
    val bytes=testAudioPost(base+"/audio/speech",secret,"Authorization","Bearer ",body)
    check(bytes.size>44){"Groq TTS returned empty audio."}
    return "Groq Orpheus audio generation verified"
   }
   "deepgram-tts" -> {
    val body=JSONObject().put("text","ChatWork API voice test").toString()
    val bytes=testAudioPost(base+"/v1/speak?model=aura-2-thalia-en",secret,"Authorization","Token ",body)
    check(bytes.size>44){"Deepgram TTS returned empty audio."}
    return "Deepgram Aura audio generation verified"
   }
   "elevenlabs" -> {
    val body=JSONObject().put("text","ChatWork API voice test").put("model_id","eleven_multilingual_v2").toString()
    val bytes=testAudioPost(base+"/v1/text-to-speech/JBFqnCBsd6RMkjVDRZzb?output_format=mp3_44100_128",secret,"xi-api-key","",body)
    check(bytes.size>128){"ElevenLabs TTS returned empty audio."}
    return "ElevenLabs TTS audio generation verified"
   }
   "sarvam" -> {
    val body=JSONObject().put("text","ChatWork API voice test").put("language_code","en-IN").put("model","bulbul:v4-flash").put("speaker","shubh_enhi_ads").toString()
    val connection=(URL(base+"/text-to-speech").openConnection() as HttpURLConnection).apply{requestMethod="POST";connectTimeout=12000;readTimeout=30000;doOutput=true;setRequestProperty("api-subscription-key",secret.trim());setRequestProperty("Content-Type","application/json");setRequestProperty("Accept","application/json")}
    try {
     connection.outputStream.use{it.write(body.toByteArray())}
     val code=connection.responseCode
     val raw=(if(code in 200..299)connection.inputStream else connection.errorStream)?.bufferedReader()?.use{it.readText()}.orEmpty()
     check(code in 200..299){"Sarvam TTS failed · HTTP $code · "+raw.take(180)}
     val audio=JSONObject(raw).optJSONArray("audios")?.optString(0).orEmpty()
     check(audio.isNotBlank()&&Base64.decode(audio,Base64.DEFAULT).isNotEmpty()){"Sarvam returned no decodable audio."}
    } finally {connection.disconnect()}
    return "Sarvam Bulbul audio generation verified"
   }
   else -> {
    val connection=(URL(base+p.testPath).openConnection() as HttpURLConnection).apply{requestMethod="GET";connectTimeout=12000;readTimeout=20000;setRequestProperty("Accept","application/json");setRequestProperty(p.authHeader,p.authPrefix+secret.trim())}
    try {
     val code=connection.responseCode
     val raw=(if(code in 200..299)connection.inputStream else connection.errorStream)?.bufferedReader()?.use{it.readText()}.orEmpty()
     check(code in 200..299){p.label+" API test failed · HTTP "+code+" · "+raw.take(180)}
     check(raw.isNotBlank()){"Provider returned an empty resource response."}
     return p.label+" authenticated resource endpoint verified"
    } finally {connection.disconnect()}
   }
  }
 }
 private fun testRawAudio(url:String,key:String,header:String,prefix:String,audio:ByteArray):String {
  val connection=(URL(url).openConnection() as HttpURLConnection).apply{requestMethod="POST";connectTimeout=12000;readTimeout=30000;doOutput=true;setRequestProperty(header,prefix+key.trim());setRequestProperty("Content-Type","audio/wav");setRequestProperty("Accept","application/json")}
  try {
   connection.outputStream.use{it.write(audio)}
   val code=connection.responseCode
   val raw=(if(code in 200..299)connection.inputStream else connection.errorStream)?.bufferedReader()?.use{it.readText()}.orEmpty()
   check(code in 200..299){"Deepgram STT failed · HTTP $code · "+raw.take(180)}
   return raw
  } finally {connection.disconnect()}
 }
 private fun testAudioPost(url:String,key:String,header:String,prefix:String,body:String):ByteArray {
  val connection=(URL(url).openConnection() as HttpURLConnection).apply{requestMethod="POST";connectTimeout=12000;readTimeout=35000;doOutput=true;setRequestProperty(header,prefix+key.trim());setRequestProperty("Content-Type","application/json");setRequestProperty("Accept","audio/*")}
  try {
   connection.outputStream.use{it.write(body.toByteArray())}
   val code=connection.responseCode
   val bytes=if(code in 200..299)connection.inputStream.use{it.readBytes()} else connection.errorStream?.bufferedReader()?.use{it.readText()}?.toByteArray() ?: ByteArray(0)
   check(code in 200..299){"TTS audio generation failed · HTTP $code · "+bytes.toString(Charsets.UTF_8).take(180)}
   val type=connection.contentType.orEmpty()
   check(type.startsWith("audio/")||bytes.take(4).toByteArray().toString(Charsets.US_ASCII)=="RIFF"||false){"Provider response was not audio data."}
   return bytes
  } finally {connection.disconnect()}
 }
 private fun testMultipart(url:String,key:String,header:String,prefix:String,fields:Map<String,String>,name:String,mime:String,audio:ByteArray):String {
  val boundary="ChatWorkTest"+System.nanoTime()
  val connection=(URL(url).openConnection() as HttpURLConnection).apply{requestMethod="POST";connectTimeout=12000;readTimeout=25000;doOutput=true;setRequestProperty(header,prefix+key.trim());setRequestProperty("Content-Type","multipart/form-data; boundary="+boundary);setRequestProperty("Accept","application/json")}
  try {
   connection.outputStream.use{out->
    fields.forEach{(field,value)->out.write(("--"+boundary+"\r\n").toByteArray());out.write(("Content-Disposition: form-data; name=\""+field+"\"\r\n\r\n").toByteArray());out.write(value.toByteArray());out.write("\r\n".toByteArray())}
    out.write(("--"+boundary+"\r\n").toByteArray());out.write(("Content-Disposition: form-data; name=\"file\"; filename=\""+name+"\"\r\n").toByteArray());out.write(("Content-Type: "+mime+"\r\n\r\n").toByteArray());out.write(audio);out.write(("\r\n--"+boundary+"--\r\n").toByteArray())
   }
   val code=connection.responseCode
   val raw=(if(code in 200..299)connection.inputStream else connection.errorStream)?.bufferedReader()?.use{it.readText()}.orEmpty()
   check(code in 200..299){"Speech transcription test failed · HTTP "+code+" · "+raw.take(180)}
   return raw
  } finally {connection.disconnect()}
 }
 private fun testWav():ByteArray {
  // Two seconds of valid 16 kHz mono PCM. The previous 50 ms silent clip
  // was too short and could be rejected as empty/invalid audio.
  val sampleRate=16000
  val sampleCount=sampleRate*2
  val dataSize=sampleCount*2
  val out=java.io.ByteArrayOutputStream(44+dataSize)
  fun ascii(value:String){out.write(value.toByteArray(Charsets.US_ASCII))}
  fun le(value:Int,count:Int){repeat(count){out.write((value ushr (it*8)) and 255)}}
  ascii("RIFF");le(36+dataSize,4);ascii("WAVE");ascii("fmt ");le(16,4);le(1,2);le(1,2);le(sampleRate,4);le(sampleRate*2,4);le(2,2);le(16,2);ascii("data");le(dataSize,4)
  repeat(sampleCount){index->
   val sample=(kotlin.math.sin(2.0*kotlin.math.PI*440.0*index/sampleRate)*2500.0).toInt()
   out.write(sample and 255);out.write((sample shr 8) and 255)
  }
  return out.toByteArray()
 }
}