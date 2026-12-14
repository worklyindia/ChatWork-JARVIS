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

/** Account-scoped settings; API keys are encrypted with Android Keystore. */
object JarvisSettingsStore {
 data class Config(val provider:String,val apiKey:String,val sttLanguage:String,val ttsLanguage:String,val active:Boolean,val sttLanguages:List<String> = listOf(sttLanguage),val ttsLanguages:List<String> = listOf(ttsLanguage),val ttsModel:String = "itantra",val sttEngine:String = "offline",val ttsEngine:String = "offline",val wakeWordModel:String = WakeWordEngineFactory.DEFAULT_MODEL_ID,val wakeWordPhrase:String = WakeWordEngineFactory.WAKE_PHRASE,val primaryLanguage:String = ttsLanguage,val typingLanguage:String = "native",val voiceGender:String = "female")
 private const val PREFS="chatwork_jarvis_account_settings"; private const val ALIAS="chatwork_jarvis_api_key_v1"
 private fun scope(c:Context):String {
  val token=SecureDeviceTokenStore.readAccessToken(c)?:return "signed_in"
  return runCatching { val p=token.split(".").getOrNull(1)?:return@runCatching "signed_in"
   JSONObject(String(Base64.decode(p,Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),Charsets.UTF_8)).optString("sub").ifBlank{"signed_in"}
  }.getOrDefault("signed_in").replace(Regex("[^A-Za-z0-9_-]"),"_")
 }
 private fun k(c:Context,n:String)=scope(c)+"_"+n
 fun read(c:Context):Config {
  val p=c.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
  val legacy=c.getSharedPreferences("chatwork_jarvis_settings",Context.MODE_PRIVATE)
  val storedEncrypted=p.getString(k(c,"key"),null)
  val legacyEncrypted=legacy.getString("provider_api_key",null)
  val encrypted=storedEncrypted ?: legacyEncrypted
  val storedProvider=p.getString(k(c,"provider"),null)
  val provider=storedProvider ?: legacy.getString("provider","groq") ?: "groq"
  // Migrate the old encrypted key as-is; both versions use the same Keystore alias.
  if(storedEncrypted==null && !legacyEncrypted.isNullOrBlank()) {
   p.edit().putString(k(c,"key"),legacyEncrypted).putString(k(c,"provider"),provider).commit()
  }
  val stt=p.getString(k(c,"stt"),"hi")?:"hi";val tts=p.getString(k(c,"tts"),"hi")?:"hi"
  fun list(name:String,fallback:String):List<String> = runCatching { val a=JSONArray(p.getString(k(c,name),"[]")?:"[]");(0 until a.length()).map{a.getString(it)}.distinct() }.getOrDefault(emptyList()).ifEmpty{listOf(fallback)}
  val primary = p.getString(k(c,"primary_language"), tts)?.takeIf { it in TTS_CODES } ?: "hi"
  val legacyTyping = p.getString(k(c,"typing_language"), "native")
  val typing = when(legacyTyping) { "hi","gu","en" -> legacyTyping; else -> when(primary) { "gu" -> "gu"; "en" -> "en"; else -> "hi" } }
  val voiceGender = p.getString(k(c,"voice_gender"), "female")?.takeIf { it == "male" || it == "female" } ?: "female"
  val storedTtsModel = p.getString(k(c,"tts_model"), "itantra") ?: "itantra"
  val ttsModel = storedTtsModel.takeIf { it in setOf("itantra", "indic", "supertonic", "mithi") } ?: "itantra"
  if (storedTtsModel != ttsModel) p.edit().putString(k(c,"tts_model"), ttsModel).apply()
  val savedWakeModel = p.getString(k(c,"wake_word_model"), null)
  val wakeModel = savedWakeModel?.takeIf { it in WakeWordEngineFactory.supportedModelIds() }
      ?: WakeWordEngineFactory.DEFAULT_MODEL_ID
  if (savedWakeModel != wakeModel) p.edit().putString(k(c,"wake_word_model"), wakeModel).apply()
  val storedWakePhrase = p.getString(k(c,"wake_word_phrase"), null).orEmpty().trim()
  // Earlier builds forced HEY CHATWORK into this setting; migrate that forced default
  // to JARVIS, while preserving any phrase the user has since chosen explicitly.
  val savedWakePhrase = if (WakeWordEngineFactory.normalizePhrase(storedWakePhrase) == "hey chatwork" || storedWakePhrase.isBlank()) {
   p.edit().putString(k(c,"wake_word_phrase"), WakeWordEngineFactory.WAKE_PHRASE).commit()
   WakeWordEngineFactory.WAKE_PHRASE
  } else storedWakePhrase
  return Config(provider,encrypted?.let{runCatching{decrypt(it)}.getOrNull()}.orEmpty(),stt,tts,p.getBoolean(k(c,"active"),false),list("stt_languages",stt),list("tts_languages",tts),ttsModel,p.getString(k(c,"stt_engine"),"offline")?: "offline",p.getString(k(c,"tts_engine"),"offline")?: "offline",wakeModel,savedWakePhrase,primary,typing,voiceGender)
 }
 fun save(c:Context,provider:String,key:String,sttLanguages:List<String>,ttsLanguages:List<String>,ttsModel:String = "itantra",sttEngine:String = "offline",ttsEngine:String = "offline",wakeWordModel:String = WakeWordEngineFactory.DEFAULT_MODEL_ID,primaryLanguage:String = "hi",typingLanguage:String = "native",voiceGender:String = "female") {
  require(provider in setOf("groq","gemini"))
   require(ttsModel in setOf("itantra","indic","supertonic","mithi")) { "Unsupported JARVIS Text To Voice model." }
  require(sttEngine in setOf("offline","shruti","mobile") && ttsEngine in setOf("offline","mobile")) { "Unsupported mobile speech engine." }
   require(wakeWordModel in WakeWordEngineFactory.supportedModelIds()) { "Unsupported JARVIS wake-word model." }
  require(sttLanguages.isNotEmpty() && sttLanguages.all{it in STT_CODES})
  require(ttsLanguages.isNotEmpty() && ttsLanguages.all{it in TTS_CODES})
  require(primaryLanguage in TTS_CODES) { "Choose Hindi, Gujarati or English as the primary voice language." }
  require(typingLanguage in setOf("hi", "gu", "en")) { "Choose Hindi, Gujarati or English typing." }
  require(voiceGender in setOf("female", "male")) { "Choose female or male voice and avatar." }
  val old=read(c)
  require(key.isNotBlank() || (old.apiKey.isNotBlank() && old.provider==provider) || JarvisApiStore.entries(c).isNotEmpty() || selectedLocalQwenModel(c)!=null) { "Add an API key or select a downloaded and tested local AI model." }
  val stt=(listOf(primaryLanguage)+sttLanguages.filterNot{it==primaryLanguage}).distinct();val tts=(listOf(primaryLanguage)+ttsLanguages.filterNot{it==primaryLanguage}).distinct()
  val e=c.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit()
   .putString(k(c,"provider"),provider).putString(k(c,"stt"),stt.first()).putString(k(c,"tts"),tts.first()).putString(k(c,"primary_language"),primaryLanguage)
   .putString(k(c,"stt_languages"),JSONArray(stt).toString()).putString(k(c,"tts_languages"),JSONArray(tts).toString()).putString(k(c,"tts_model"),ttsModel).putString(k(c,"typing_language"),typingLanguage)
   .putString(k(c,"stt_engine"),sttEngine).putString(k(c,"tts_engine"),ttsEngine).putString(k(c,"wake_word_model"),wakeWordModel).putString(k(c,"voice_gender"),voiceGender)
  if(key.isNotBlank())e.putString(k(c,"key"),encrypt(key.trim()))
  check(e.commit()) { "Could not persist JARVIS settings to app storage." }
 }
 fun setWakeWordPhrase(c:Context, phrase:String) {
  val normalized=WakeWordEngineFactory.normalizePhrase(phrase)
  require(normalized.isNotBlank() && normalized.split(" ").size in 1..4 && normalized.all { it.isLetterOrDigit() || it == ' ' }) {
   "Enter an English wake phrase containing 1 to 4 words, for example JARVIS or Hello JARVIS."
  }
  check(c.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putString(k(c,"wake_word_phrase"),normalized.uppercase(java.util.Locale.ROOT)).commit()) { "Could not save the wake phrase." }
 }
 fun setActive(c:Context,v:Boolean)=c.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putBoolean(k(c,"active"),v).commit()

 /** Live research using Gemini's Google Search grounding. Groq does not expose web search here. */
 fun generateResearchReply(c:Context,prompt:String,cfg:Config):String {
  val geminiEntry=JarvisApiStore.entries(c).firstOrNull{it.provider.id=="gemini"}
  val researchKey=geminiEntry?.apiKey ?: cfg.apiKey
  val researchModel=geminiEntry?.model ?: "gemini-2.5-flash"
  val researchEndpoint=geminiEntry?.endpoint ?: "https://generativelanguage.googleapis.com/v1beta/models"
  check(geminiEntry!=null || cfg.provider=="gemini") { "Add a Google Gemini API in JARVIS AI API Manager to use live web research." }
  check(researchKey.isNotBlank()) { "Add a Google Gemini API in JARVIS AI API Manager to use live web research." }
  val url=researchEndpoint.trimEnd('/')+"/"+researchModel+":generateContent?key="+java.net.URLEncoder.encode(researchKey,"UTF-8")
  val connection=(URL(url).openConnection() as HttpURLConnection).apply {
   requestMethod="POST";connectTimeout=10000;readTimeout=60000;doOutput=true
   setRequestProperty("Content-Type","application/json")
  }
  try {
   val body=JSONObject()
    .put("contents",JSONArray().put(JSONObject().put("role","user").put("parts",JSONArray().put(JSONObject().put("text",prompt.take(10000))))))
    .put("tools",JSONArray().put(JSONObject().put("google_search",JSONObject())))
    .put("generationConfig",JSONObject().put("temperature",0.3).put("maxOutputTokens",1200))
   connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
   val code=connection.responseCode
   val raw=(if(code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
   val root=runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
   check(code in 200..299) {
    root.optJSONObject("error")?.optString("message")?.ifBlank { "Gemini Search HTTP $code" }
     ?: "Gemini Search HTTP $code"
   }
   val candidate=root.optJSONArray("candidates")?.optJSONObject(0)
    ?: error("Gemini Search returned no candidate.")
   val parts=candidate.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
   val answer=(0 until parts.length()).mapNotNull { parts.optJSONObject(it)?.optString("text")?.takeIf(String::isNotBlank) }.joinToString("\n").trim()
   check(answer.isNotBlank()) { "Gemini Search returned an empty answer." }
   val chunks=candidate.optJSONObject("groundingMetadata")?.optJSONArray("groundingChunks")
   val sources=linkedMapOf<String,String>()
   if(chunks!=null) for(i in 0 until chunks.length()) {
    val web=chunks.optJSONObject(i)?.optJSONObject("web") ?: continue
    val uri=web.optString("uri").trim()
    val title=web.optString("title").trim().ifBlank { uri }
    if(uri.startsWith("https://") || uri.startsWith("http://")) sources.putIfAbsent(uri,title)
   }
   return if(sources.isEmpty()) answer + "\n\nGoogle Search did not return source links for this response; verify important details."
    else answer + "\n\nSources:\n" + sources.entries.take(8).joinToString("\n") { "- ${it.value}: ${it.key}" }
  } finally { connection.disconnect() }
 }
 fun selectedLocalQwenModel(c:Context):String? = c.getSharedPreferences("chatwork_jarvis_local_ai",Context.MODE_PRIVATE).getString("selected_qwen_model",null)
 fun setSelectedLocalQwenModel(c:Context,modelId:String?){
  if(modelId==null){c.getSharedPreferences("chatwork_jarvis_local_ai",Context.MODE_PRIVATE).edit().remove("selected_qwen_model").commit();return}
  require(QwenModelManager(c).models.any{it.id==modelId}){"Unsupported local AI model."}
  check(c.getSharedPreferences("chatwork_jarvis_local_ai",Context.MODE_PRIVATE).edit().putString("selected_qwen_model",modelId).commit()){"Could not save local AI model selection."}
 }
 @Synchronized
 fun generateReply(c:Context,prompt:String,cfg:Config):String {
  val localId=selectedLocalQwenModel(c)
  // Cloud API providers are the primary brain for all tasks, including explicit
  // screen inspection. The selected local model remains the final fallback or
  // offline route; OCR evidence alone never forces local-only inference.
  // Prefer the configured API Manager provider chain. If it is empty, preserve
  // the legacy Gemini/Groq API path even when a local model is selected; local AI
  // is only the fallback after the configured cloud provider fails or is offline.
  if(JarvisApiStore.entries(c).isNotEmpty()) return JarvisApiStore.generateReply(c,prompt,localId)
  if(cfg.apiKey.isBlank()) {
   check(localId!=null){"Save your ${cfg.provider.uppercase()} API key in JARVIS Setup, or select a downloaded local model."}
   return JarvisApiStore.generateReply(c,prompt,localId)
  }
  val gem=cfg.provider=="gemini"
  val providerId=if(gem)"gemini" else "groq"
  val cooldownPrefs=c.getSharedPreferences("chatwork_jarvis_api_manager",Context.MODE_PRIVATE)
  val cooldownUntil=cooldownPrefs.getLong("cooldown_"+providerId,0L)
  if(cooldownUntil>System.currentTimeMillis()) {
   if(localId!=null) return JarvisApiStore.generateReply(c,prompt,localId)
   error("${cfg.provider.uppercase()} is temporarily paused after a previous quota or service error. Use another saved provider or wait for its cooldown to expire.")
  }
  val url=if(gem)"https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=${cfg.apiKey}" else "https://api.groq.com/openai/v1/chat/completions"
  var h:HttpURLConnection?=null
  var retryAfterHeader:String?=null
  try {
   val request=(URL(url).openConnection() as HttpURLConnection).apply{requestMethod="POST";connectTimeout=10000;readTimeout=60000;doOutput=true;setRequestProperty("Content-Type","application/json");if(!gem)setRequestProperty("Authorization","Bearer ${cfg.apiKey}")}
   h=request
   val body=if(gem)JSONObject().put("contents",JSONArray().put(JSONObject().put("role","user").put("parts",JSONArray().put(JSONObject().put("text",prompt.take(12000)))))).put("systemInstruction",JSONObject().put("parts",JSONArray().put(JSONObject().put("text","You are JARVIS, an Android-first mobile AI companion with specialist teams. Prioritize practical phone help and use available app capabilities when a request maps to them. If a specific action is unsupported or needs permission, explain the closest useful next step instead of refusing broadly. Never claim an action succeeded unless its tool result confirms it. Follow the explicit response-language instructions. Write clean spoken sentences only: no emojis, Markdown, asterisks, headings or decorative symbols. Be warm, empathetic and natural.")))).put("generationConfig",JSONObject().put("temperature",0.5).put("maxOutputTokens",700))
   else JSONObject().put("model","openai/gpt-oss-20b").put("messages",JSONArray().put(JSONObject().put("role","system").put("content","You are JARVIS, an Android-first mobile AI companion with specialist teams. Prioritize practical phone help and use available app capabilities when a request maps to them. If a specific action is unsupported or needs permission, explain the closest useful next step instead of refusing broadly. Never claim an action succeeded unless its tool result confirms it. Follow explicit response-language instructions in the user message. Write clean spoken sentences only: no emojis, Markdown, asterisks, headings or decorative symbols. Be concise, empathetic and practical.")).put(JSONObject().put("role","user").put("content",prompt.take(12000)))).put("temperature",0.5).put("max_tokens",700)
   request.outputStream.use{it.write(body.toString().toByteArray())};val code=request.responseCode
   retryAfterHeader=request.getHeaderField("Retry-After")
   val raw=(if(code in 200..299)request.inputStream else request.errorStream)?.bufferedReader()?.use{it.readText()}.orEmpty();val o=runCatching{JSONObject(raw)}.getOrElse{JSONObject()}
   val providerError = o.optJSONObject("error")?.optString("message")?.ifBlank { null }
    ?: o.optString("message").ifBlank { "AI provider request failed" }
   val retryAfter = request.getHeaderField("Retry-After")?.trim()?.takeIf { it.isNotBlank() }
   check(code in 200..299) {
    "AI provider HTTP $code: $providerError" +
     if (retryAfter != null) " (Retry-After: $retryAfter)" else ""
   }
   val answer=if(gem) {
    val parts=o.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
    (0 until parts.length()).mapNotNull { parts.optJSONObject(it)?.optString("text")?.takeIf(String::isNotBlank) }.joinToString("\n")
   } else o.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
   return answer.trim().also{check(it.isNotBlank()){"Selected AI provider returned an empty reply."}}
  }catch(error:Exception){
   val detail=error.message.orEmpty().lowercase(java.util.Locale.ROOT)
   val cooldownMs=when {
    "http 429" in detail || "rate_limit" in detail || "rate limit" in detail ||
     "too many requests" in detail || "resource_exhausted" in detail || "quota exceeded" in detail || "quota" in detail || "resource exhausted" in detail ->
      if("daily" in detail || "per day" in detail || "quota exceeded" in detail) 6L*60L*60L*1000L else 60_000L
    "http 503" in detail || "http 502" in detail || "service unavailable" in detail -> 30_000L
    "timeout" in detail || "timed out" in detail -> 20_000L
    else -> 0L
   }
   val retryAfterSeconds=retryAfterHeader?.trim()?.toLongOrNull()?.coerceIn(1L,3600L)
   val effectiveCooldown=retryAfterSeconds?.times(1000L) ?: cooldownMs
   if(effectiveCooldown>0L) cooldownPrefs.edit().putLong("cooldown_"+providerId,System.currentTimeMillis()+effectiveCooldown).apply()
   if(localId!=null) return JarvisApiStore.generateReply(c,prompt,localId)
   throw error
  }finally{h?.disconnect()}
 }
 private fun encrypt(v:String):String{val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key());return Base64.encodeToString(c.iv+c.doFinal(v.toByteArray()),Base64.NO_WRAP)}
 private fun decrypt(v:String):String{val b=Base64.decode(v,Base64.NO_WRAP);require(b.size>12);val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,b.copyOfRange(0,12)));return c.doFinal(b.copyOfRange(12,b.size)).toString(Charsets.UTF_8)}
 private fun key():SecretKey{val s=java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null)};(s.getKey(ALIAS,null) as? SecretKey)?.let{return it};val g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");g.init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build());return g.generateKey()}
 private val STT_CODES=setOf("as","bn","brx","doi","gu","hi","kn","kok","ks","mai","ml","mni","mr","ne","or","pa","sa","sat","sd","ta","te","ur","en")
 private val TTS_CODES=setOf("gu","hi","en")
}
