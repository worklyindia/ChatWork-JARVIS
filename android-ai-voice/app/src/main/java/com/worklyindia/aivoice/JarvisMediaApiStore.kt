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
 data class Entry(val id:String,val provider:Provider,val apiKey:String,val endpoint:String)
 val providers=listOf(
  Provider("groq-whisper","Groq Whisper",Category.STT,"https://api.groq.com/openai/v1","/models"),
  Provider("deepgram-stt","Deepgram",Category.STT,"https://api.deepgram.com","/v1/projects","Authorization","Token "),
  Provider("assemblyai","AssemblyAI",Category.STT,"https://api.assemblyai.com","/v2/transcript","authorization",""),
  Provider("speechmatics","Speechmatics",Category.STT,"https://asr.api.speechmatics.com","/v2/","Authorization","Bearer "),
  Provider("cartesia-stt","Cartesia Ink",Category.STT,"https://api.cartesia.ai","/voices","Authorization","Bearer "),
  Provider("elevenlabs","ElevenLabs",Category.TTS,"https://api.elevenlabs.io","/v1/user","xi-api-key",""),
  Provider("cartesia-tts","Cartesia Sonic",Category.TTS,"https://api.cartesia.ai","/voices","Authorization","Bearer "),
  Provider("deepgram-tts","Deepgram Aura",Category.TTS,"https://api.deepgram.com","/v1/projects","Authorization","Token "),
  Provider("sarvam","Sarvam AI Bulbul",Category.TTS,"https://api.sarvam.ai","/text-to-speech","api-subscription-key",""),
  Provider("tavus","Tavus Conversational Video",Category.AVATAR,"https://tavusapi.com","/v2/replicas","x-api-key",""),
  Provider("heygen","HeyGen LiveAvatar",Category.AVATAR,"https://api.heygen.com","/v2/avatars","X-Api-Key",""),
  Provider("simli","Simli Avatar",Category.AVATAR,"https://api.simli.ai","/v1/face","x-simli-api-key","")
 )
 private const val PREF="chatwork_jarvis_media_apis"
 private const val ALIAS="chatwork_jarvis_media_api_key_v1"
 private fun prefs(c:Context)=c.getSharedPreferences(PREF,Context.MODE_PRIVATE)
 private fun encrypt(value:String):String { val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key());return Base64.encodeToString(cipher.iv+cipher.doFinal(value.toByteArray()),Base64.NO_WRAP) }
 private fun decrypt(value:String):String { val bytes=Base64.decode(value,Base64.NO_WRAP);require(bytes.size>12);val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes.copyOfRange(0,12)));return cipher.doFinal(bytes.copyOfRange(12,bytes.size)).toString(Charsets.UTF_8) }
 private fun key():SecretKey { val ks=java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null)};(ks.getKey(ALIAS,null) as? SecretKey)?.let{return it};val gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");gen.init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build());return gen.generateKey() }
 fun entries(c:Context,category:Category?=null):List<Entry> = runCatching { val a=JSONArray(prefs(c).getString("entries","[]")?:"[]");(0 until a.length()).mapNotNull { i->val o=a.optJSONObject(i)?:return@mapNotNull null;val p=providers.firstOrNull{it.id==o.optString("provider")}?:return@mapNotNull null;val secret=runCatching{decrypt(o.optString("key"))}.getOrNull().orEmpty();if(secret.isBlank())null else Entry(o.optString("id"),p,secret,o.optString("endpoint",p.endpoint)) }.filter{category==null||it.provider.category==category} }.getOrDefault(emptyList())
 fun selected(c:Context,category:Category):Entry? { val id=prefs(c).getString("selected_"+category.id,null)?:return null;return entries(c,category).firstOrNull{it.id==id} }
 fun select(c:Context,category:Category,id:String?) { require(id==null||entries(c,category).any{it.id==id}){"Select a tested, saved "+category.title+" API."};prefs(c).edit().apply{if(id==null)remove("selected_"+category.id) else putString("selected_"+category.id,id)}.commit() }
 @Synchronized fun save(c:Context,providerId:String,secret:String,endpoint:String) {
  val p=providers.firstOrNull{it.id==providerId}?:error("Choose a supported speech or avatar platform.")
  require(secret.isNotBlank()){"Enter the API key."};require(endpoint.startsWith("https://")){"Use a secure HTTPS endpoint."}
  val old=entries(c).filterNot{it.provider.id==providerId}
  val a=JSONArray()
  (old+Entry(providerId,p,secret,endpoint.trimEnd('/'))).forEach{e->a.put(JSONObject().put("id",e.id).put("provider",e.provider.id).put("key",encrypt(e.apiKey)).put("endpoint",e.endpoint))}
  check(prefs(c).edit().putString("entries",a.toString()).commit()){"Could not save API credentials."}
 }
 fun remove(c:Context,id:String) { val old=entries(c);val removed=old.firstOrNull{it.id==id}?:return;val a=JSONArray();old.filterNot{it.id==id}.forEach{e->a.put(JSONObject().put("id",e.id).put("provider",e.provider.id).put("key",encrypt(e.apiKey)).put("endpoint",e.endpoint))};val edit=prefs(c).edit().putString("entries",a.toString());if(prefs(c).getString("selected_"+removed.provider.category.id,null)==id)edit.remove("selected_"+removed.provider.category.id);check(edit.commit()){"Could not remove API."} }
 /** Validate credentials with the provider's authenticated account/model endpoint. */
 fun test(providerId:String,secret:String,baseEndpoint:String):String {
  val p=providers.firstOrNull{it.id==providerId}?:error("Unsupported provider.")
  require(secret.isNotBlank()){"Enter the API key."}
  val base=baseEndpoint.trim().trimEnd('/');require(base.startsWith("https://")){"Endpoint must use HTTPS."}
  val connection=(URL(base+p.testPath).openConnection() as HttpURLConnection).apply{requestMethod="GET";connectTimeout=10000;readTimeout=18000;setRequestProperty("Accept","application/json");setRequestProperty(p.authHeader,p.authPrefix+secret.trim())}
  try { val code=connection.responseCode;val raw=(if(code in 200..299)connection.inputStream else connection.errorStream)?.bufferedReader()?.use{it.readText()}.orEmpty();check(code in 200..299){p.label+" API test failed · HTTP "+code+" · "+raw.take(180)};return p.label+" API connected" } finally { connection.disconnect() }
 }
}
