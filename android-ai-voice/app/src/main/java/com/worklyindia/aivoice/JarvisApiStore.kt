package com.worklyindia.aivoice

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL

import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Safe JSON scalar reader: JSONObject.NULL must never become the misleading text "null". */
internal fun jsonScalarString(json: JSONObject?, key: String): String {
 val value=json?.opt(key) ?: return ""
 return if(value==JSONObject.NULL) "" else value.toString().trim()
}

/** Gemini's catalogue includes non-chat models; JARVIS only lists models supporting generateContent. */
internal fun supportsGeminiGenerateContent(item: JSONObject): Boolean {
 val methods=item.optJSONArray("supportedGenerationMethods") ?: return false
 return (0 until methods.length()).any { methods.optString(it)=="generateContent" }
}

/** Pure, bounded insertion point for the selected local model in the provider fallback chain. */
internal fun resolveLocalFallbackPosition(providerCount: Int, localSelected: Boolean, requestedPosition: Int): Int? {
 require(providerCount >= 0) { "Provider count cannot be negative." }
 return if (localSelected) requestedPosition.coerceIn(0, providerCount) else null
}

/** Caps coding-agent JSON replies to the smallest useful bounded output. */
internal fun resolveCodingPlannerOutputBudget(requestedTokens:Int):Int =
 requestedTokens.coerceIn(1,700)

class JarvisProviderCooldownException(val waitMs: Long, val dailyQuota: Boolean, message: String) : IllegalStateException(message)

/** Ordered, encrypted JARVIS AI provider credentials. */
object JarvisApiStore {
 data class Provider(val id:String,val label:String,val endpoint:String,val model:String,val format:String="openai")
 data class Entry(val id:String,val provider:Provider,val apiKey:String,val model:String,val endpoint:String)
 val catalog=listOf(
  Provider("openai","OpenAI","https://api.openai.com/v1/chat/completions","gpt-4o-mini"),
  Provider("gemini","Google Gemini","https://generativelanguage.googleapis.com/v1beta/models","gemini-2.5-flash","gemini"),
  Provider("anthropic","Anthropic Claude","https://api.anthropic.com/v1/messages","claude-sonnet-4-5","anthropic"),
  Provider("groq","Groq","https://api.groq.com/openai/v1/chat/completions","openai/gpt-oss-20b"),
  Provider("cloudflare","Cloudflare Workers AI","https://api.cloudflare.com/client/v4/accounts/YOUR_ACCOUNT_ID/ai/v1/chat/completions","@cf/zai-org/glm-4.7-flash"),
  Provider("openrouter","OpenRouter","https://openrouter.ai/api/v1/chat/completions","openai/gpt-4o-mini"),
  Provider("vercel","Vercel AI Gateway","https://ai-gateway.vercel.sh/v1/chat/completions","openai/gpt-4o-mini"),
  Provider("deepseek","DeepSeek","https://api.deepseek.com/chat/completions","deepseek-chat"),
  Provider("mistral","Mistral AI","https://api.mistral.ai/v1/chat/completions","mistral-small-latest"),
  Provider("xai","xAI Grok","https://api.x.ai/v1/chat/completions","grok-3-mini"),
  Provider("together","Together AI","https://api.together.xyz/v1/chat/completions","meta-llama/Llama-3.3-70B-Instruct-Turbo"),
  Provider("fireworks","Fireworks AI","https://api.fireworks.ai/inference/v1/chat/completions","accounts/fireworks/models/llama-v3p3-70b-instruct"),
  Provider("cerebras","Cerebras","https://api.cerebras.ai/v1/chat/completions","llama-3.3-70b"),
  Provider("sambanova","SambaNova","https://api.sambanova.ai/v1/chat/completions","Meta-Llama-3.3-70B-Instruct"),
  Provider("perplexity","Perplexity","https://api.perplexity.ai/chat/completions","sonar"),
  Provider("cohere","Cohere","https://api.cohere.com/compatibility/v1/chat/completions","command-r7b-12-2024"),
  Provider("huggingface","Hugging Face Inference","https://router.huggingface.co/v1/chat/completions","deepseek-ai/DeepSeek-V4.1-Flash"),
  Provider("qwen","Alibaba Cloud Model Studio (Qwen)","https://YOUR_WORKSPACE_ID.ap-southeast-1.maas.aliyuncs.com/compatible-mode/v1/chat/completions","qwen3.8-flash"),
  Provider("custom","Custom OpenAI-compatible","https://example.com/v1/chat/completions","model-name")
 )
 private val inferenceEngine: JarvisInferenceEngine = JarvisProviderInferenceEngine
 private const val PREF="chatwork_jarvis_api_manager"
 private const val ALIAS="chatwork_jarvis_api_manager_v1"
 private fun prefs(c:Context)=c.getSharedPreferences(PREF,Context.MODE_PRIVATE)
 // Learn real response latency per provider on this device. Unknown providers keep
 // their configured order until they have completed one successful request.
 private fun latencyMs(c:Context,providerId:String):Long =
  prefs(c).getLong("latency_"+providerId,-1L)
 private fun rememberLatency(c:Context,providerId:String,elapsedMs:Long) {
  prefs(c).edit().putLong("latency_"+providerId,elapsedMs.coerceAtLeast(1L)).apply()
 }
 fun lastUsedProvider(c:Context):String? = prefs(c).getString("last_used_provider",null)
 fun lastUsedModel(c:Context):String? = prefs(c).getString("last_used_model",null)
 fun clearLastUsed(c:Context) {
  prefs(c).edit().remove("last_used_provider").remove("last_used_model").apply()
 }
 private fun rememberLastUsed(c:Context,providerId:String,model:String) {
  prefs(c).edit().putString("last_used_provider",providerId).putString("last_used_model",model).apply()
 }
 fun entries(c:Context):List<Entry> = runCatching {
  val a=JSONArray(prefs(c).getString("entries","[]") ?: "[]")
  val loaded=(0 until a.length()).mapNotNull { i ->
   val o=a.optJSONObject(i) ?: return@mapNotNull null
   val p=catalog.firstOrNull{it.id==o.optString("provider")} ?: return@mapNotNull null
   val secret=o.optString("key")
   val key=runCatching{decrypt(secret)}.getOrNull().orEmpty()
   if(key.isBlank()) null else Entry(o.optString("id"),p,key,o.optString("model",p.model),o.optString("endpoint",p.endpoint))
  }
  if(loaded.isNotEmpty()) loaded else if(prefs(c).getBoolean("legacy_migrated",false)) emptyList() else {
   val legacy=JarvisSettingsStore.read(c)
   val provider=catalog.firstOrNull{it.id==legacy.provider}
   val migrated=if(provider!=null && legacy.apiKey.isNotBlank()) listOf(Entry("legacy_"+provider.id,provider,legacy.apiKey,provider.model,provider.endpoint)) else emptyList()
   write(c,migrated);migrated
  }
 }.getOrDefault(emptyList())
 private fun hasValidatedInternet(c:Context):Boolean {
  val manager=c.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
  val network=manager.activeNetwork ?: return false
  val caps=manager.getNetworkCapabilities(network) ?: return false
  return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
   caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
 }
 fun localPriority(c:Context, apiCount:Int):Int {
  return prefs(c).getInt("local_fallback_priority",apiCount).coerceIn(0,apiCount)
 }
 fun setLocalPriority(c:Context, priority:Int) {
  check(prefs(c).edit().putInt("local_fallback_priority",priority.coerceAtLeast(0)).commit()) { "Could not save local fallback priority." }
 }
 /** Run a specialised request through every saved AI API in API Manager order. */
 @Synchronized
 fun generateWithFallback(
  c:Context,
  prompt:String,
  systemDirective:String,
  temperature:Double,
  maxOutputTokens:Int,
  readTimeoutMs:Int
 ):Pair<Entry,JarvisInferenceResult> {
  val providers=entries(c)
  check(providers.isNotEmpty()) { "Add AI APIs in API Manager first." }
  val failures=mutableListOf<String>()
  for(entry in providers) {
   val now=System.currentTimeMillis()
   val until=prefs(c).getLong("cooldown_"+entry.provider.id,0L)
   if(until>now) {
    failures.add(entry.provider.label+": temporarily paused after a previous provider limit/error")
    continue
   }
   val started=android.os.SystemClock.elapsedRealtime()
   try {
    val result=inferenceEngine.generate(entry,JarvisInferenceRequest(
     prompt=prompt,systemDirective=systemDirective,temperature=temperature,
     maxOutputTokens=maxOutputTokens,readTimeoutMs=readTimeoutMs
    ))
    JarvisApiLogStore.record(c,entry,200,android.os.SystemClock.elapsedRealtime()-started,
     responseSizeBytes=result.text.toByteArray(Charsets.UTF_8).size.toLong())
    rememberLatency(c,entry.provider.id,result.elapsedMs)
    rememberLastUsed(c,entry.provider.id,entry.model)
    return entry to result
   } catch(error:Exception) {
    val detail=error.message.orEmpty()
    val lower=detail.lowercase(java.util.Locale.ROOT)
    val status=(error as? JarvisProviderHttpException)?.statusCode
     ?: if(lower.contains("no usable") || lower.contains("returned") || lower.contains("refused")) 200 else -1
    JarvisApiLogStore.record(c,entry,status,android.os.SystemClock.elapsedRealtime()-started,errorMessage=detail)
    val cooldown=when {
     "http 429" in lower || "quota" in lower || "rate_limit" in lower || "rate limit" in lower || "resource_exhausted" in lower -> 60_000L
     "http 503" in lower || "http 502" in lower || "http 504" in lower || "service unavailable" in lower -> 2_000L
     "timeout" in lower || "timed out" in lower -> 20_000L
     else -> 0L
    }
    if(cooldown>0L) {
     val retry=(error as? JarvisProviderHttpException)?.retryAfterSeconds?.times(1000L) ?: cooldown
     val daily=("daily" in lower || "per day" in lower || "quota exceeded" in lower)
     prefs(c).edit().putLong("cooldown_"+entry.provider.id,System.currentTimeMillis()+retry)
      .putBoolean("cooldown_daily_"+entry.provider.id,daily).apply()
    }
    failures.add(entry.provider.label+": "+detail.take(180))
   }
  }
  throw IllegalStateException("All saved AI APIs failed in API Manager order. Attempts:\\n"+failures.joinToString("\\n"))
 }
 @Synchronized
 fun generateReply(c:Context,prompt:String,localModelId:String?=null,forceLocalOnly:Boolean=false,compactCodingPrompt:Boolean=false):String {
  val savedProviders=entries(c)
  // Strict fallback: the API Manager's saved order is authoritative.
  // Never reorder providers by model tier or historical latency.
  val brain=JarvisAdvancedCorePolicy.brainDecision(prompt)
  val containsScreenEvidence = JarvisLocalScreenPrompt.containsScreenEvidence(prompt)
  val localOnlyVisualRequest = requiresLocalOnlyInference(brain.taskClass, containsScreenEvidence)
  val providers=savedProviders
  // Coding planner turns are machine-readable single-action JSON, not user-facing prose.
  // Keep the system prompt and output budget small to reduce TPM consumption across long tasks.
  val maxTokens=if(compactCodingPrompt) resolveCodingPlannerOutputBudget(brain.maxOutputTokens) else brain.maxOutputTokens
  val readTimeoutMs=brain.readTimeoutMs
  val system=if(compactCodingPrompt) {
   "You are ChatWork JARVIS coding planner. Return exactly one valid JSON object for one next action. Use only the allowed registered skills and the supplied workspace evidence. Never repeat an action already attempted. Inspect uncertain state before changing it. Do not claim completion until required file review, build and tests are verified."
  } else brain.systemDirective
  val failures=mutableListOf<String>()
  var earliestTemporaryWaitMs=Long.MAX_VALUE
  var dailyQuotaDetected=false
  fun tryLocal():String {
   val manager=QwenModelManager(c)
   val model=manager.models.firstOrNull { it.id==localModelId }
    ?: error("Select a downloaded and tested local model in JARVIS AI Model Downloads.")
   val file=manager.file(model)
   check(manager.valid(file,model)) {
    "${model.title} is not downloaded or is incomplete. Download the selected model before using JARVIS offline."
   }
   val memoryInfo=android.app.ActivityManager.MemoryInfo()
   (c.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(memoryInfo)
   check(manager.isSupported(model,memoryInfo.availMem)) {
    val requiredGb=manager.requiredAvailableRam(model).toDouble()/(1024.0*1024.0*1024.0)
    "${model.title} needs about ${String.format(java.util.Locale.US,"%.1f",requiredGb)} GB of currently available RAM. Close other apps and retry, or use a saved cloud AI provider. No smaller local model will be substituted."
   }
   val engine=OfflineAiEngine()
   try {
    check(engine.loadModel(file,c)) {
     "${model.title} could not load. Android may be under memory pressure; close other apps and retry."
    }
    val localSystem = if (brain.taskClass == JarvisAdvancedCorePolicy.TaskClass.VISUAL_ANALYSIS || JarvisLocalScreenPrompt.containsScreenEvidence(prompt)) {
     JarvisLocalScreenPrompt.systemDirective(prompt)
    } else system
    val localUserPrompt = if (brain.taskClass == JarvisAdvancedCorePolicy.TaskClass.VISUAL_ANALYSIS || JarvisLocalScreenPrompt.containsScreenEvidence(prompt)) {
     JarvisLocalScreenPrompt.build(prompt)
    } else prompt.take((1_700-system.length).coerceAtLeast(200))
    val localPrompt="System: $localSystem\nUser: $localUserPrompt\nAssistant:"
    val answer=engine.generate(localPrompt)
    rememberLastUsed(c,"local_qwen",model.id)
    return answer
   } finally { engine.unload() }
  }
  // Screen-derived evidence is private device data. Never send it to a remote
  // provider, even when cloud APIs are configured or local inference fails.
  if (localOnlyVisualRequest) {
   check(localModelId != null) {
    "Screen content is private and cannot be sent to cloud AI. Select a downloaded, tested local model to analyze it."
   }
   return tryLocal()
  }
  check(savedProviders.isNotEmpty() || localModelId != null) {
   "Add an AI API or select a downloaded and tested local model in JARVIS AI Model Downloads."
  }
  if (forceLocalOnly) {
   check(localModelId != null) { "A tested local AI model must be selected for an explicitly local-only request." }
   return tryLocal()
  }
  val online=hasValidatedInternet(c)
  if(!online) {
   check(localModelId!=null) { "No internet connection and no downloaded local AI model is selected. Download and test a local model to use JARVIS offline." }
   return tryLocal()
  }
  // API-first invariant: saved cloud providers are always tried in their saved
  // order. The selected local model is the final fallback, regardless of task
  // class or available RAM; offline requests can still use it immediately.
  val deviceProfile = runCatching { JarvisRuntimeArbiter.profile(c) }.getOrNull()
  val runtimeBudget = JarvisAdvancedCorePolicy.RuntimeBudget(
   availableRamMb = ((deviceProfile?.availableRamMb ?: 0L).coerceAtMost(Int.MAX_VALUE.toLong())).toInt(),
   networkAvailable = online,
   localModelReady = localModelId != null,
   offlineOnly = !online,
   severeThermalPressure = false // Thermal telemetry is intentionally not part of the current runtime profile.
  )
  val route = JarvisAdvancedCorePolicy.selectModel(brain.taskClass, runtimeBudget)
  if (!route.fallbackAllowed) {
   check(localModelId != null) { route.reason }
   return tryLocal()
  }
  // Cloud requests retain the user's saved provider order; the selected local
  // model remains the final fallback for non-screen prompts only.
  val selectedPriority = providers.size
  val localAt=resolveLocalFallbackPosition(providers.size,localModelId!=null,selectedPriority) ?: -1
  val total=providers.size+(if(localModelId!=null)1 else 0)
  for(slot in 0 until total) {
   if(slot==localAt) {
    try {
     return tryLocal()
    }
    catch(error:Exception) {
     val detail="Local model: "+(error.message ?: "model inference failed").take(220)
     failures.add(detail)
     if(!online) throw IllegalStateException("JARVIS is offline and the selected local model could not generate a reply. "+detail,error)
    }
    continue
   }
   val cloudIndex=if(localModelId!=null && slot>localAt)slot-1 else slot
   val entry=providers.getOrNull(cloudIndex) ?: continue
   val now=System.currentTimeMillis()
   val cooldownUntil=prefs(c).getLong("cooldown_"+entry.provider.id,0L)
   if(cooldownUntil>now) {
    val remaining=cooldownUntil-now
    val daily=prefs(c).getBoolean("cooldown_daily_"+entry.provider.id,false)
    if(daily) dailyQuotaDetected=true else earliestTemporaryWaitMs=minOf(earliestTemporaryWaitMs,remaining)
    failures.add(entry.provider.label+": temporarily paused after a provider limit/error")
    continue
   } else {
    prefs(c).edit().remove("cooldown_daily_"+entry.provider.id).apply()
   }
   val attemptStartedAt = android.os.SystemClock.elapsedRealtime()
   try {
    val result = inferenceEngine.generate(
     entry,
     JarvisInferenceRequest(
      prompt = prompt,
      systemDirective = system,
      temperature = brain.temperature,
      maxOutputTokens = maxTokens,
      readTimeoutMs = readTimeoutMs
     )
    )
    JarvisApiLogStore.record(
     c, entry, 200,
     android.os.SystemClock.elapsedRealtime() - attemptStartedAt,
     responseSizeBytes = result.text.toByteArray(Charsets.UTF_8).size.toLong()
    )
    rememberLatency(c,entry.provider.id,result.elapsedMs)
    rememberLastUsed(c, entry.provider.id, entry.model)
    return result.text
   }catch(error:Exception){
    val failureText = error.message.orEmpty()
    val httpStatus = (error as? JarvisProviderHttpException)?.statusCode
     ?: if (failureText.contains("returned", true) || failureText.contains("no usable", true) || failureText.contains("refused", true)) 200 else -1
    JarvisApiLogStore.record(
     c, entry, httpStatus,
     android.os.SystemClock.elapsedRealtime() - attemptStartedAt,
     errorMessage = failureText
    )
    val detail=error.message.orEmpty()
    val lower=detail.lowercase(java.util.Locale.ROOT)
    val cooldownMs=when {
     "http 429" in lower || "resource_exhausted" in lower || "rate_limit" in lower ||
      "quota exceeded" in lower || "too many requests" in lower || "quota" in lower || "resource exhausted" in lower ->
      when {
       "per day" in lower || "daily" in lower || "requests per day" in lower ||
        "quota exceeded" in lower -> 6L*60L*60L*1000L
       "resource_exhausted" in lower -> 2L*60L*1000L
       else -> 60_000L
      }
     "http 503" in lower || "service unavailable" in lower || "http 502" in lower || "http 504" in lower -> 2_000L
     "timeout" in lower || "timed out" in lower -> 20_000L
     else -> 0L
    }
    val retryAfterSeconds=(error as? JarvisProviderHttpException)?.retryAfterSeconds
    val effectiveCooldown=retryAfterSeconds?.times(1000L) ?: cooldownMs
    if(effectiveCooldown>0L) {
     val dailyQuota = "per day" in lower || "daily" in lower || "requests per day" in lower ||
      "daily quota" in lower || "quota exceeded" in lower
     prefs(c).edit().putLong("cooldown_"+entry.provider.id,System.currentTimeMillis()+effectiveCooldown)
      .putBoolean("cooldown_daily_"+entry.provider.id,dailyQuota).apply()
     if(dailyQuota) dailyQuotaDetected=true else earliestTemporaryWaitMs=minOf(earliestTemporaryWaitMs,effectiveCooldown)
    }
    failures.add(entry.provider.label+": "+detail.take(180))
   }
  }
  val quotaHit=failures.any {
   val value=it.lowercase(java.util.Locale.ROOT)
   "http 429" in value || "resource_exhausted" in value || "quota exceeded" in value ||
    "too many requests" in value || "rate limit" in value
  }
  val quotaHelp=if(quotaHit) {
   "\nQuota guidance: provider quota/rate limit reached. JARVIS has paused the limited provider; do not keep pressing Retry. Check the provider project's model-specific RPM, TPM and daily usage, then wait for its reset or use another configured provider."
  } else ""
  val failureSummary="All fallback options failed. Attempts:\n"+failures.joinToString("\n")+quotaHelp
  if(dailyQuotaDetected) throw JarvisProviderCooldownException(0L,true,
   "Daily provider quota exceeded. JARVIS stopped this request instead of waiting for a long reset. Use another provider or retry after the provider's daily quota resets.")
  if(earliestTemporaryWaitMs!=Long.MAX_VALUE && earliestTemporaryWaitMs>0L) {
   throw JarvisProviderCooldownException(earliestTemporaryWaitMs,false,failureSummary)
  }
  throw IllegalStateException(failureSummary)
 }
 /** Fetch the provider's live model catalogue using the same credentials entered in API Manager. */
 /** Fetch the live text/chat model catalogue. Provider-specific paths and pagination are used where documented. */
 fun fetchModels(providerId:String,apiKey:String,endpoint:String):List<String> {
  val p=catalog.firstOrNull{it.id==providerId} ?: error("Select a supported AI platform.")
  require(apiKey.isNotBlank()) { "Enter the API key first." }
  val configured=(endpoint.ifBlank{p.endpoint}).trim()
  require(configured.startsWith("https://")) { "Use a valid HTTPS API endpoint." }
  if(providerId=="qwen") require(!configured.contains("YOUR_WORKSPACE_ID",true)) { "Replace YOUR_WORKSPACE_ID with your Alibaba Cloud Model Studio workspace ID in the endpoint." }
  fun enc(value:String)=java.net.URLEncoder.encode(value,"UTF-8")
  val base=configured.substringBeforeLast("/chat/completions").trimEnd('/')
  val target=when(providerId) {
   "gemini" -> configured.substringBefore("?")
   "anthropic" -> configured.substringBeforeLast("/messages").trimEnd('/')+"/models"
   // Cohere's model catalogue is GET /v1/models (not the chat compatibility route).
   "cohere" -> configured.substringBefore("/compatibility/").trimEnd('/')+"/v1/models"
   "qwen" -> configured.substringBefore("/compatible-mode/").trimEnd('/')+"/api/v1/models"
   "cloudflare" -> configured.substringBefore("/ai/v1/").trimEnd('/')+"/ai/models/search"
   "xai" -> base.substringBeforeLast("/v1").trimEnd('/')+"/v1/language-models"
   "custom" -> {
    require(base!=configured.trimEnd('/')) { "Custom provider needs an endpoint ending in /chat/completions for automatic model discovery." }
    "$base/models"
   }
   else -> if(base!=configured.trimEnd('/')) "$base/models" else configured.trimEnd('/')+"/models"
  }
  val found=linkedSetOf<String>()
  var cursor=""
  var page=1
  var hasMore=true
  var pageCount=0
  while(hasMore && pageCount<10 && found.size<1000) {
   val query=when(providerId) {
    "gemini" -> "?key="+enc(apiKey.trim())+"&pageSize=100"+(if(cursor.isNotBlank())"&pageToken="+enc(cursor) else "")
    "anthropic" -> "?limit=100"+(if(cursor.isNotBlank())"&after_id="+enc(cursor) else "")
    "cohere" -> "?page_size=100&endpoint=chat"+(if(cursor.isNotBlank())"&page_token="+enc(cursor) else "")
    "qwen" -> "?page_no="+page+"&page_size=100&capabilities=TG"
    "cloudflare" -> "?task=Text%20Generation&per_page=100&page="+page
    else -> ""
   }
   val connection=(URL(target+query).openConnection() as java.net.HttpURLConnection).apply {
    requestMethod="GET";connectTimeout=12000;readTimeout=25000;useCaches=false;instanceFollowRedirects=false
    setRequestProperty("Accept","application/json")
   }
   val json:JSONObject
   try {
    if(providerId=="anthropic") {
     connection.setRequestProperty("x-api-key",apiKey.trim())
     connection.setRequestProperty("anthropic-version","2023-06-01")
    } else if(providerId!="gemini") {
     connection.setRequestProperty("Authorization","Bearer "+apiKey.trim())
    }
    val code=connection.responseCode
    val raw=(if(code in 200..299)connection.inputStream else connection.errorStream)?.bufferedReader()?.use{it.readText()}.orEmpty()
    json=runCatching{JSONObject(raw)}.getOrElse{JSONObject()}
    check(code in 200..299) {
     val message=jsonScalarString(json.optJSONObject("error"),"message")
      .ifBlank{json.optJSONArray("errors")?.optJSONObject(0)?.let{jsonScalarString(it,"message")}.orEmpty()}
      .ifBlank{jsonScalarString(json,"message")}
      .ifBlank{"Provider does not expose this model-list endpoint or the key lacks model-list permission."}
     "Could not load models · HTTP $code: "+message.take(220)
    }
   } finally { connection.disconnect() }
   val arrays=mutableListOf<JSONArray>()
   when(providerId) {
    "gemini" -> json.optJSONArray("models")?.let{arrays.add(it)}
    "cohere" -> json.optJSONArray("models")?.let{arrays.add(it)}
    "qwen" -> json.optJSONObject("output")?.optJSONArray("models")?.let{arrays.add(it)}
    "cloudflare" -> json.optJSONArray("result")?.let{arrays.add(it)}
    else -> {
     json.optJSONArray("data")?.let{arrays.add(it)}
     json.optJSONArray("models")?.let{arrays.add(it)}
     json.optJSONObject("result")?.optJSONArray("data")?.let{arrays.add(it)}
     json.optJSONObject("result")?.optJSONArray("models")?.let{arrays.add(it)}
    }
   }
   var currentPageCount=0
   arrays.forEach { array ->
    currentPageCount=maxOf(currentPageCount,array.length())
    for(i in 0 until array.length()) {
     val item=array.optJSONObject(i) ?: continue
     val taskName=item.optJSONObject("task")?.optString("name").orEmpty()
      .ifBlank{item.optString("task").orEmpty()}
     if(providerId=="cloudflare" && taskName.isNotBlank() &&
       !taskName.contains("text generation",true) && !taskName.contains("text-generation",true)) continue
     if(providerId=="gemini" && !supportsGeminiGenerateContent(item)) continue
     var id=item.optString("id").orEmpty()
      .ifBlank{item.optString("name").orEmpty()}
      .ifBlank{item.optString("model").orEmpty()}
      .ifBlank{item.optString("model_name").orEmpty()}
     if(providerId=="gemini") id=id.removePrefix("models/")
     if(id.isNotBlank() && id!="null") found.add(id)
    }
   }
   pageCount++
   when(providerId) {
    "gemini" -> {
     cursor=json.optString("nextPageToken").orEmpty()
     hasMore=cursor.isNotBlank()
    }
    "anthropic" -> {
     hasMore=json.optBoolean("has_more",false)
     cursor=if(hasMore) arrays.firstOrNull()?.let{a->a.optJSONObject(a.length()-1)?.optString("id").orEmpty()}.orEmpty() else ""
     if(hasMore && cursor.isBlank()) hasMore=false
    }
    "cohere" -> {
     cursor=json.optString("next_page_token").orEmpty()
     hasMore=cursor.isNotBlank()
    }
    "qwen" -> {
     val total=json.optJSONObject("output")?.optInt("total",0) ?: 0
     page++
     hasMore=(page-1)*100<total
    }
    "cloudflare" -> {
     page++
     hasMore=currentPageCount>=100
    }
    else -> hasMore=false
   }
  }
  check(found.isNotEmpty()) { "Provider connected, but no chat models were returned. Check model-list permissions or enter a Custom Model ID." }
  return found.sorted()
 }
 /** Test this exact provider configuration before it is persisted. */
 @Synchronized
 fun testConnection(context:Context,providerId:String,apiKey:String,model:String,endpoint:String):String {
  val p=catalog.firstOrNull{it.id==providerId} ?: error("Select a supported AI platform.")
  require(apiKey.isNotBlank()){"Enter the API key."}
  require(model.isNotBlank()){"Enter the model ID."}
  val url=(endpoint.ifBlank{p.endpoint}).trim()
  require(url.startsWith("https://")){"Use a valid HTTPS API endpoint."}
  if(providerId=="cloudflare") require(!url.contains("YOUR_ACCOUNT_ID",ignoreCase=true)) { "Replace YOUR_ACCOUNT_ID in the endpoint with your Cloudflare Account ID before testing." }
  if(providerId=="qwen") require(!url.contains("YOUR_WORKSPACE_ID",ignoreCase=true)) { "Replace YOUR_WORKSPACE_ID with your Alibaba Cloud Model Studio workspace ID before testing." }
  val target=if(p.format=="gemini") url.trimEnd()+"/"+model.trim()+":generateContent?key="+java.net.URLEncoder.encode(apiKey.trim(),"UTF-8") else url
  val h=(URL(target).openConnection() as java.net.HttpURLConnection)
  val startedAt=android.os.SystemClock.elapsedRealtime()
  var responseStatus=-1
  try {
   h.requestMethod="POST";h.connectTimeout=10000;h.readTimeout=20000;h.doOutput=true;h.setRequestProperty("Content-Type","application/json")
   val body=when(p.format){
    "gemini"->JSONObject().put("contents",JSONArray().put(JSONObject().put("role","user").put("parts",JSONArray().put(JSONObject().put("text","Reply with exactly WORKLY_API_OK"))))).put("generationConfig",JSONObject().put("maxOutputTokens",24))
    "anthropic"->JSONObject().put("model",model.trim()).put("max_tokens",24).put("messages",JSONArray().put(JSONObject().put("role","user").put("content","Reply with exactly WORKLY_API_OK")))
    else-> {
     val isGroq=providerId=="groq"
     val messages=JSONArray().put(JSONObject().put("role","user").put("content","Reply with exactly WORKLY_API_OK"))
     JSONObject().put("model",model.trim()).put("messages",messages)
      .put(if(usesMaxCompletionTokens(providerId))"max_completion_tokens" else "max_tokens",if(isGroq)256 else 24)
      .apply {
       if(isGroq) put("include_reasoning",false)
       if(isGroq && model.startsWith("openai/gpt-oss-",true)) put("reasoning_effort","low")
      }
    }
   }
   if(p.format=="anthropic"){h.setRequestProperty("x-api-key",apiKey.trim());h.setRequestProperty("anthropic-version","2023-06-01")} else if(p.format!="gemini") h.setRequestProperty("Authorization","Bearer "+apiKey.trim())
   h.outputStream.use{it.write(body.toString().toByteArray(Charsets.UTF_8))}
   val code=h.responseCode
   responseStatus=code
   val raw=(if(code in 200..299)h.inputStream else h.errorStream)?.bufferedReader()?.use{it.readText()}.orEmpty()
   val json=runCatching{JSONObject(raw)}.getOrElse{JSONObject()}
   val cloudflareObject=json.optJSONArray("errors")?.optJSONObject(0)
   val cloudflareError=jsonScalarString(cloudflareObject,"message")
   val cloudflareCode=jsonScalarString(cloudflareObject,"code")
   val providerError=jsonScalarString(json.optJSONObject("error"),"message")
    .ifBlank { jsonScalarString(json,"message") }
val detail = if(providerId=="cloudflare") {
    cloudflareError.ifBlank { providerError }.ifBlank { "Cloudflare rejected the request." } +
     (if(cloudflareCode.isNotBlank()) " (Cloudflare code $cloudflareCode)" else "")
   } else {
    providerError.ifBlank { "Provider rejected the request." }
   }
check(code in 200..299){"API test failed · HTTP "+code+": "+detail.take(300)}
   val protocol=resolveJarvisProviderProtocol(p.format)
   val reply=extractJarvisProviderText(protocol,json)
   check(reply.isNotBlank()){describeEmptyProviderResponse(protocol,json)}
   JarvisApiLogStore.record(context,Entry("test_"+providerId,p,apiKey,model.trim(),url),code,android.os.SystemClock.elapsedRealtime()-startedAt,responseSizeBytes=raw.toByteArray(Charsets.UTF_8).size.toLong())
   return "Connection successful · "+p.label+" · "+model.trim()
  } catch(error:Exception) {
   JarvisApiLogStore.record(context,Entry("test_"+providerId,p,apiKey,model.trim(),url),responseStatus,android.os.SystemClock.elapsedRealtime()-startedAt,errorMessage=error.message)
   throw error
  } finally {h.disconnect()}
 }
 fun save(c:Context,providerId:String,key:String,model:String,endpoint:String) {
  val p=catalog.firstOrNull{it.id==providerId} ?: error("Select a supported AI platform.")
  
  require(model.isNotBlank()){"Enter the model ID."}
  val url=(endpoint.ifBlank{p.endpoint}).trim()
  require(url.startsWith("https://")){"Use a valid HTTPS API endpoint."}
  if(providerId=="qwen") require(!url.contains("YOUR_WORKSPACE_ID",ignoreCase=true)) { "Replace YOUR_WORKSPACE_ID with your Alibaba Cloud Model Studio workspace ID before saving." }
  if(providerId=="cloudflare") require(!url.contains("YOUR_ACCOUNT_ID",ignoreCase=true)) {
   "Replace YOUR_ACCOUNT_ID in the endpoint with your Cloudflare Account ID before saving."
  }
  val old=entries(c).toMutableList()
  val existing=old.indexOfFirst{it.provider.id==providerId}
  val id=if(existing>=0)old[existing].id else providerId+"_"+System.currentTimeMillis()
  val finalKey=key.trim().ifBlank{if(existing>=0)old[existing].apiKey else error("Enter the API key.")}
  val entry=Entry(id,p,finalKey,model.trim(),url)
  if(existing>=0)old[existing]=entry else old.add(entry)
  write(c,old)
 }
 fun remove(c:Context,id:String){write(c,entries(c).filterNot{it.id==id})}
 fun move(c:Context,id:String,delta:Int){
  val list=entries(c).toMutableList();val from=list.indexOfFirst{it.id==id};val to=from+delta
  if(from<0||to !in list.indices)return
  val item=list.removeAt(from);list.add(to,item);write(c,list)
 }
 fun replaceAll(c:Context,list:List<Entry>){ write(c,list) }
 private fun write(c:Context,list:List<Entry>){
  val a=JSONArray()
  list.forEach{a.put(JSONObject().put("id",it.id).put("provider",it.provider.id).put("key",encrypt(it.apiKey)).put("model",it.model).put("endpoint",it.endpoint))}
  check(prefs(c).edit().putBoolean("legacy_migrated",true).putString("entries",a.toString()).commit()){"Could not save API list."}
 }
 private fun encrypt(v:String):String{
  val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key())
  return Base64.encodeToString(cipher.iv+cipher.doFinal(v.toByteArray(Charsets.UTF_8)),Base64.NO_WRAP)
 }
 private fun decrypt(v:String):String{
  val bytes=Base64.decode(v,Base64.NO_WRAP);require(bytes.size>12)
  val cipher=Cipher.getInstance("AES/GCM/NoPadding")
  cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes.copyOfRange(0,12)))
  return cipher.doFinal(bytes.copyOfRange(12,bytes.size)).toString(Charsets.UTF_8)
 }
 private fun key():SecretKey{
  val ks=java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  (ks.getKey(ALIAS,null) as? SecretKey)?.let{return it}
  val generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore")
  generator.init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build())
  return generator.generateKey()
 }
}
