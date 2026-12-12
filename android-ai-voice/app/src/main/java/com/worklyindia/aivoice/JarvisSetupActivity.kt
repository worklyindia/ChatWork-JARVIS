package com.worklyindia.aivoice

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

/** JARVIS provider and downloaded speech-model setup. */
class JarvisSetupActivity:Activity(){
 private data class Language(val code:String,val label:String)
 private val sttCatalog=listOf(Language("gu","Gujarati"),Language("hi","Hindi"),Language("en","English"))
 private val ttsCatalog=listOf(Language("gu","Gujarati · ગુજરાતી"),Language("hi","Hindi · हिन्दी"),Language("en","English · India"))
 private lateinit var primaryLanguage:Spinner;private lateinit var typingLanguage:Spinner;private lateinit var voiceGender:Spinner;private lateinit var sttSummary:TextView;private lateinit var ttsSummary:TextView;private lateinit var status:TextView;private lateinit var active:Button;private lateinit var sttModel:Spinner;private lateinit var ttsModel:Spinner
 private var selectedStt=linkedSetOf<String>();private var selectedTts=linkedSetOf<String>();private var selectedTtsModel="itantra";private var selectedSttEngine="offline";private var selectedTtsEngine="offline";private var selectedWakeWordModel=WakeWordEngineFactory.DEFAULT_MODEL_ID
 private val packs by lazy{SpeechPackDownloadManager(this)}
 private val mainHandler=Handler(Looper.getMainLooper())
 private var servicePollAttempts=0
 private var settingsReady=false
 private val servicePoll=object:Runnable{override fun run(){pollJarvisServiceStatus()}}
 private val ink get()=ChatWorkTheme.color(this,0xFF171816.toInt());private val muted get()=ChatWorkTheme.color(this,0xFF5F605A.toInt());private val bg get()=ChatWorkTheme.color(this,0xFFF2F2EF.toInt());private val surface get()=ChatWorkTheme.color(this,0xFFFFFFFF.toInt())
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);ChatWorkTheme.applyWindow(this);render()}
 override fun onResume(){super.onResume();if(::status.isInitialized){render();refreshAvailability();renderJarvisServiceStatus()}}
 override fun onPause(){mainHandler.removeCallbacks(servicePoll);super.onPause()}
 private fun renderJarvisServiceStatus(){
  val prefs=getSharedPreferences(WakeWordAssistantService.PREFS,MODE_PRIVATE)
  val state=prefs.getString(WakeWordAssistantService.KEY_STATUS,WakeWordAssistantService.STATUS_STOPPED)
  val message=prefs.getString(WakeWordAssistantService.KEY_STATUS_MESSAGE,null).orEmpty()
  if(WakeWordAssistantService.isRunning||state==WakeWordAssistantService.STATUS_STARTING||state==WakeWordAssistantService.STATUS_LOADING||state==WakeWordAssistantService.STATUS_LISTENING){
   active.text=if(state==WakeWordAssistantService.STATUS_LISTENING)"Deactivate JARVIS" else "Starting JARVIS…"
   if(message.isNotBlank())status.text=message
   if(state!=WakeWordAssistantService.STATUS_LISTENING){servicePollAttempts=0;mainHandler.removeCallbacks(servicePoll);mainHandler.postDelayed(servicePoll,400L)}
  }else if(state==WakeWordAssistantService.STATUS_ERROR){
   val error=prefs.getString(WakeWordAssistantService.KEY_ERROR,null).orEmpty()
   status.text=message.ifBlank{"JARVIS could not start."}+if(error.isNotBlank())"\nDetails: $error" else ""
   if(WakeWordAssistantService.isRunning&&JarvisSettingsStore.read(this).active){active.text="JARVIS reconnecting…";active.isEnabled=false;servicePollAttempts=0;mainHandler.removeCallbacks(servicePoll);mainHandler.postDelayed(servicePoll,500L)}else{active.text="Retry Active JARVIS";active.isEnabled=true}
  }else{
   active.text="Active JARVIS"
  }
 }
 private fun pollJarvisServiceStatus(){
  if(isFinishing||!::status.isInitialized)return
  val prefs=getSharedPreferences(WakeWordAssistantService.PREFS,MODE_PRIVATE)
  val state=prefs.getString(WakeWordAssistantService.KEY_STATUS,WakeWordAssistantService.STATUS_STOPPED)
  val message=prefs.getString(WakeWordAssistantService.KEY_STATUS_MESSAGE,null).orEmpty()
  val error=prefs.getString(WakeWordAssistantService.KEY_ERROR,null).orEmpty()
  when(state){
   WakeWordAssistantService.STATUS_LISTENING->{status.text=message.ifBlank{"JARVIS is listening."};active.text="Deactivate JARVIS";active.isEnabled=true;mainHandler.removeCallbacks(servicePoll)}
   WakeWordAssistantService.STATUS_ERROR->{
    status.text=message.ifBlank{"JARVIS could not start."}+if(error.isNotBlank())"\nDetails: $error" else ""
    if(WakeWordAssistantService.isRunning&&JarvisSettingsStore.read(this).active&&servicePollAttempts<75){active.text="JARVIS reconnecting…";active.isEnabled=false;servicePollAttempts++;mainHandler.postDelayed(servicePoll,500L)}else{active.text="Retry Active JARVIS";active.isEnabled=true;mainHandler.removeCallbacks(servicePoll)}
   }
   WakeWordAssistantService.STATUS_STARTING,WakeWordAssistantService.STATUS_LOADING->{status.text=message.ifBlank{"JARVIS is starting…"};active.text="Starting JARVIS…";active.isEnabled=false;servicePollAttempts++;if(servicePollAttempts<75)mainHandler.postDelayed(servicePoll,400L)else{status.text="JARVIS start timed out. Last status: $message";active.text="Retry Active JARVIS";active.isEnabled=true}}
   else->{status.text=message.ifBlank{"JARVIS is not active."};active.text="Active JARVIS";active.isEnabled=true;mainHandler.removeCallbacks(servicePoll)}
  }
 }
 private fun render(){
  val cfg=JarvisSettingsStore.read(this);selectedStt=cfg.sttLanguages.toCollection(linkedSetOf());selectedTts=cfg.ttsLanguages.toCollection(linkedSetOf());selectedTtsModel=cfg.ttsModel;selectedSttEngine=cfg.sttEngine;selectedTtsEngine=cfg.ttsEngine;selectedWakeWordModel=WakeWordEngineFactory.DEFAULT_MODEL_ID
  val root=LinearLayout(this).apply{orientation=1;setBackgroundColor(bg)}
  val head=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(14),dp(8),dp(14),dp(8))}
  head.addView(TextView(this).apply{text="‹";textSize=34f;setTextColor(ink);gravity=Gravity.CENTER;setOnClickListener{finish()}},LinearLayout.LayoutParams(dp(44),dp(48)))
  head.addView(TextView(this).apply{text="JARVIS Active · Setup";textSize=19f;setTextColor(ink);typeface=android.graphics.Typeface.DEFAULT_BOLD});root.addView(head)
  val scroll=ScrollView(this);val c=LinearLayout(this).apply{orientation=1;setPadding(dp(16),dp(12),dp(16),dp(28))};scroll.addView(c);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
  c.addView(section("1. AI APIs"))
  c.addView(hint("Add multiple cloud AI platforms and arrange their fallback priority. Or choose an on-device local AI model (Qwen or Gemma 4 E2B) in AI API Manager after downloading it on this phone. No API key or Cloudflare is needed; run Test Model before relying on experimental models."))
  c.addView(button("Manage AI APIs & Local Model"){startActivity(Intent(this,JarvisApiManagerActivity::class.java))},match())
  c.addView(hint("API keys are encrypted on this device. Existing Groq or Gemini credentials are migrated into the new API list automatically."))
  c.addView(section("2. AI Converter Language"))
  c.addView(hint("Choose the language JARVIS AI uses to understand, compose its own replies, and speak voice responses. This does not control the letters used when typing into apps."))
  primaryLanguage=spinner(listOf("Hindi · हिन्दी" to "hi","Gujarati · ગુજરાતી" to "gu","English · India" to "en"),cfg.primaryLanguage);c.addView(primaryLanguage,match())
  c.addView(section("3. Typing Letters (Mobile/PC)"))
  c.addView(hint("Choose the writing system JARVIS uses only when typing into apps on your mobile or PC—for example WhatsApp/Messenger messages and YouTube/Chrome searches. Hindi letters = हिन्दी, Gujarati letters = ગુજરાતી, English letters = A–Z. This setting never changes JARVIS's own replies or voice; those follow AI Converter Language."))
  val typingChoice=cfg.typingLanguage.takeIf{it in setOf("hi","gu","en")} ?: if(cfg.primaryLanguage=="gu") "gu" else if(cfg.primaryLanguage=="en") "en" else "hi"
  typingLanguage=spinner(listOf("Hindi letters · हिन्दी" to "hi","Gujarati letters · ગુજરાતી" to "gu","English letters · ABC" to "en"),typingChoice);c.addView(typingLanguage,match())
  c.addView(section("4. Text To Voice"))
  c.addView(button("Select Cloud TTS API · "+(JarvisMediaApiStore.selected(this,JarvisMediaApiStore.Category.TTS)?.provider?.label ?: "Offline / not selected")){chooseMediaApi(JarvisMediaApiStore.Category.TTS)},match())
  c.addView(hint(JarvisMediaApiStore.selected(this,JarvisMediaApiStore.Category.TTS)?.let{if(it.resourceName.isNotBlank())"Selected voice: "+it.resourceName+(if(it.resourceId.isNotBlank())" · ID: "+it.resourceId else "") else if(it.resourceId.isNotBlank())"Selected voice ID: "+it.resourceId else "No provider voice ID saved; configure one in AI API Manager."} ?: "Choose a tested Text-to-Voice API and voice in AI API Manager."))
  c.addView(hint("Select a downloaded AI model or Mobile TTS · Phone voice from the model list below."))
  ttsModel=Spinner(this);c.addView(ttsModel,match())
  c.addView(hint("Downloaded languages for the selected model:"))
  ttsSummary=TextView(this).apply{setTextColor(ink);textSize=15f;setPadding(dp(10),dp(12),dp(10),dp(12));setBackgroundColor(surface)};c.addView(ttsSummary,match())
  c.addView(button("Select Text To Voice languages"){chooseLanguages(false)},match())
  c.addView(button("Open Text To Voice Studio"){startActivity(Intent(this,TextToVoiceActivity::class.java))},match())
  c.addView(button("Download / Manage TTS Models"){startActivity(Intent(this,SpeechDownloadsActivity::class.java))},match())
  c.addView(hint("JARVIS uses the female voice and a female portrait. Male voice and male portrait selection is disabled for JARVIS."))
  voiceGender=spinner(listOf("Female voice + Female portrait" to "female"),"female")
  c.addView(voiceGender,match())
  c.addView(section("5. Voice To Text"))
  c.addView(button("Select Cloud STT API · "+(JarvisMediaApiStore.selected(this,JarvisMediaApiStore.Category.STT)?.provider?.label ?: "Offline / not selected")){chooseMediaApi(JarvisMediaApiStore.Category.STT)},match())
  c.addView(hint("Select AI4Bharat IndicConformer INT8, Shruti Hindi/Gujarati + English, or Mobile Google Mic · Android Speech Recognition from the model list below."))
  sttModel=Spinner(this);c.addView(sttModel,match())
  c.addView(hint("Downloaded languages for the selected model:"))
  sttSummary=TextView(this).apply{setTextColor(ink);textSize=15f;setPadding(dp(10),dp(12),dp(10),dp(12));setBackgroundColor(surface)};c.addView(sttSummary,match())
  c.addView(button("Select Voice To Text languages"){chooseLanguages(true)},match())
  c.addView(button("Download / Manage STT Models"){startActivity(Intent(this,SpeechDownloadsActivity::class.java))},match())
  c.addView(section("6. AI Video Call Avatar"))
  c.addView(button("Select AI Avatar API · "+(JarvisMediaApiStore.selected(this,JarvisMediaApiStore.Category.AVATAR)?.provider?.label ?: "Not selected")){chooseMediaApi(JarvisMediaApiStore.Category.AVATAR)},match())
  c.addView(hint(JarvisMediaApiStore.selected(this,JarvisMediaApiStore.Category.AVATAR)?.let{if(it.resourceName.isNotBlank())"Selected avatar: "+it.resourceName+(if(it.resourceId.isNotBlank())" · ID: "+it.resourceId else "") else if(it.resourceId.isNotBlank())"Selected avatar ID: "+it.resourceId else "No avatar ID saved; configure one in AI API Manager."} ?: "Choose a tested Avatar API and avatar in AI API Manager."))
  c.addView(button("Choose Downloaded Female Avatar"){chooseLocalAvatar()},match())
  c.addView(section("7. Wake Word Detector"));c.addView(hint(if(WakeWordEngineFactory.isReady(this,WakeWordEngineFactory.DEFAULT_MODEL_ID)) "Vosk English · Default wake-word engine · model downloaded. Test Model is optional." else "Vosk English · Default wake-word engine · download it before activating JARVIS. Test Model is optional."));c.addView(button("Download / Test Wake Word Model"){startActivity(Intent(this,SpeechDownloadsActivity::class.java))},match());c.addView(section("8. System Permissions"));c.addView(hint("Review the Enable / Optional / Disable / Avoid permission checklist. Android opens its own Settings screen; ChatWork never grants special access silently."));c.addView(button("Open JARVIS System Permissions Setup"){startActivity(Intent(this,JarvisPermissionSetupActivity::class.java))},match())
  c.addView(section("9. JARVIS status"));status=TextView(this).apply{textSize=14f;setTextColor(muted);setPadding(dp(12),dp(12),dp(12),dp(12));setBackgroundColor(surface)};c.addView(status,match())
  c.addView(section("10. All JARVIS & Chat options"))
  c.addView(hint("All switches save immediately on this phone. API keys remain encrypted locally; API settings are not uploaded to cloud."))
  getSharedPreferences("jarvis_chat_preferences",MODE_PRIVATE).edit().putBoolean("think_mode",true).apply()
  getSharedPreferences("jarvis_voice_continuity",MODE_PRIVATE).edit().putBoolean("enabled",true).apply()
  c.addView(hint("Think harder · Always ON     Voice replies · Always ON"))

  c.addView(button("JARVIS personality · "+JarvisCompanionProfile.selected(this).label){val profiles=JarvisCompanionProfile.profiles;val current=profiles.indexOfFirst{it.id==JarvisCompanionProfile.selected(this).id}.coerceAtLeast(0);AlertDialog.Builder(this).setTitle("Choose JARVIS personality").setSingleChoiceItems(profiles.map{it.label}.toTypedArray(),current){dialog,which->JarvisCompanionProfile.select(this,profiles[which].id);dialog.dismiss();render()}.setNegativeButton("Cancel",null).show()},match())
  c.addView(button(if(JarvisDailyAwareness.hasCalendarPermission(this))"Calendar access · Connected (read-only)" else "Connect calendar · Read-only"){if(JarvisDailyAwareness.hasCalendarPermission(this)){Toast.makeText(this,"Calendar is connected read-only.",Toast.LENGTH_SHORT).show()}else if(Build.VERSION.SDK_INT>=23){requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR),8103)}},match())
  c.addView(button("Test JARVIS notifications"){if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),8104)else Toast.makeText(this,if(JarvisDailyAwareness.sendTestNotification(this))"Test notification submitted." else "Notification could not be posted.",Toast.LENGTH_LONG).show()},match())
  active=button(if(cfg.active||WakeWordAssistantService.isRunning)"Deactivate JARVIS" else "Active JARVIS"){if(isActive())deactivateConfirm() else activate()};c.addView(active,match())
  c.addView(button("Background / Battery Settings"){AlertDialog.Builder(this).setTitle("Allow JARVIS to keep listening").setMessage("On Realme / Android, open App info → Battery usage and choose Unrestricted / Allow background activity. Also allow Auto-launch if your phone provides it. Keep the JARVIS foreground notification enabled. Android and phone power controls can still stop microphone access; 24-hour uptime must be verified on your device.").setNegativeButton("Cancel",null).setPositiveButton("Open App Info"){_,_->runCatching{startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:$packageName")))}}.show()},match())
  c.addView(hint("Settings are stored on this device for the signed-in account. The API key is encrypted with Android Keystore. Selected languages are saved and restored when this page is reopened."))
  setContentView(root);refreshAvailability();settingsReady=true;bindAutoSaveControls()
 }
 private fun chooseMediaApi(category:JarvisMediaApiStore.Category){
  val entries=JarvisMediaApiStore.entries(this,category)
  if(entries.isEmpty()){
   Toast.makeText(this,"Add and test a "+category.title+" API first.",Toast.LENGTH_LONG).show()
   startActivity(Intent(this,JarvisApiManagerActivity::class.java));return
  }
  val current=JarvisMediaApiStore.selected(this,category)?.id
  val labels=entries.map{it.provider.label}+"Offline / None"
  val selected=entries.indexOfFirst{it.id==current}.let{if(it<0)entries.size else it}
  AlertDialog.Builder(this).setTitle("Select "+category.title).setSingleChoiceItems(labels.toTypedArray(),selected){dialog,which->
   val chosen=entries.getOrNull(which)
   JarvisMediaApiStore.select(this,category,chosen?.id)
   dialog.dismiss()
   if(chosen==null){render();return@setSingleChoiceItems}
   chooseSavedMediaResource(category,chosen.provider.id)
  }.setNegativeButton("Cancel",null).setNeutralButton("Manage APIs"){_,_->startActivity(Intent(this,JarvisApiManagerActivity::class.java))}.show()
 }
 private fun chooseSavedMediaResource(category:JarvisMediaApiStore.Category,providerId:String){
  val resources=JarvisMediaResourceCatalog.selected(this,providerId,category)
  if(resources.isEmpty()){
   Toast.makeText(this,"No saved resources. Open AI API Manager → Manage List → Fetch or Manual Add.",Toast.LENGTH_LONG).show()
   render();return
  }
  val current=JarvisMediaResourceCatalog.default(this,providerId,category)?.id
  val labels=resources.map{it.name+" · "+it.id}+"No resource selected"
  val checked=resources.indexOfFirst{it.id==current}.let{if(it<0)resources.size else it}
  AlertDialog.Builder(this).setTitle("Select "+category.title+" resource")
   .setSingleChoiceItems(labels.toTypedArray(),checked){dialog,which->
    JarvisMediaResourceCatalog.selectDefault(this,providerId,category,resources.getOrNull(which)?.id)
    dialog.dismiss();render()
    Toast.makeText(this,resources.getOrNull(which)?.name?.plus(" selected.")?:"Resource selection cleared.",Toast.LENGTH_SHORT).show()
   }.setNegativeButton("Cancel",null)
   .setNeutralButton("Manage List"){_,_->startActivity(Intent(this,JarvisApiManagerActivity::class.java))}
   .show()
 }

 private fun chooseLocalAvatar(){
  data class LocalAvatar(val id:String,val name:String)
  val catalog=listOf(
   LocalAvatar("yiyao","Yi Yao"),LocalAvatar("sophie","Sophie"),LocalAvatar("murongxiao","Mu Rong Xiao"),
   LocalAvatar("coldflame","Cold Flame"),LocalAvatar("amelia","Amelia"),LocalAvatar("zhaoya","Zhao Ya"),
   LocalAvatar("xinyan","Xin Yan"),LocalAvatar("xiaoxuan","Xiao Xuan"),LocalAvatar("siyao","Si Yao"),
   LocalAvatar("shiya","Shi Ya"),LocalAvatar("dearsister","Dear Sister")
  )
  val prefs=getSharedPreferences("chatwork_avatar_models",MODE_PRIVATE)
  val ready=catalog.filter{a->val f=java.io.File(getExternalFilesDir("avatar_models"),a.id+".zip");f.isFile&&f.length()>10_000L}
  if(ready.isEmpty()){
   android.app.AlertDialog.Builder(this).setTitle("No downloaded avatars")
    .setMessage("Download a female offline avatar first. It will appear here automatically.")
    .setNegativeButton("Cancel",null)
    .setPositiveButton("Download Models"){_,_->startActivity(Intent(this,SpeechDownloadsActivity::class.java))}
    .show()
   return
  }
  val selected=prefs.getString("active_id","").orEmpty()
  val checked=ready.indexOfFirst{it.id==selected}
  android.app.AlertDialog.Builder(this).setTitle("Choose JARVIS female avatar")
   .setSingleChoiceItems(ready.map{it.name}.toTypedArray(),checked){dialog,which->
    val avatar=ready[which]
    prefs.edit().putString("active_id",avatar.id).apply()
    dialog.dismiss()
    Toast.makeText(this,avatar.name+" selected for JARVIS.",Toast.LENGTH_SHORT).show()
   }
   .setNegativeButton("Cancel",null).show()
 }
 private fun bindAutoSaveControls(){
  val listener=object:android.widget.AdapterView.OnItemSelectedListener{
   override fun onNothingSelected(parent:android.widget.AdapterView<*>?){}
   override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:View?,position:Int,id:Long){if(settingsReady)save(false)}
  }
  primaryLanguage.onItemSelectedListener=listener
  typingLanguage.onItemSelectedListener=listener
  voiceGender.onItemSelectedListener=listener
 }
 private fun addToggle(parent:LinearLayout,title:String,description:String,initial:Boolean,onChange:(Boolean,android.widget.Switch)->Unit){
  val dark=ChatWorkTheme.isDark(this)
  val row=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(16),dp(14),dp(14),dp(14));background=android.graphics.drawable.GradientDrawable().apply{setColor(if(dark)0xFF191C21.toInt() else 0xFFFFFFFF.toInt());setStroke(dp(1),if(dark)0xFF303640.toInt() else 0xFFE1E4E8.toInt());cornerRadius=dp(18).toFloat()}}
  val labels=LinearLayout(this).apply{orientation=1}
  labels.addView(TextView(this).apply{text=title;textSize=16f;setTextColor(ink);typeface=android.graphics.Typeface.DEFAULT_BOLD})
  labels.addView(TextView(this).apply{text=description;textSize=13f;setTextColor(muted);setLineSpacing(dp(2).toFloat(),1f);setPadding(0,dp(5),dp(8),0)})
  row.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
  val toggle=android.widget.Switch(this).apply{
   isChecked=initial
   val states=arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf())
   thumbTintList=android.content.res.ColorStateList(states,intArrayOf(0xFFFFFFFF.toInt(),0xFFB7BEC8.toInt()))
   trackTintList=android.content.res.ColorStateList(states,intArrayOf(0xFFE4572E.toInt(),0xFF68717D.toInt()))
   showText=false
   minWidth=dp(52)
   minimumHeight=dp(48)
   contentDescription=title
  }
  toggle.setOnCheckedChangeListener{_,enabled->onChange(enabled,toggle)}
  row.addView(toggle)
  val lp=LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(10);parent.addView(row,lp)
 }
 private fun sttEngineValue()=selectedSttEngine
 private fun ttsEngineValue()=selectedTtsEngine
 private fun availableStt()=sttCatalog.filter{it.code in if(selectedSttEngine=="shruti") setOf("hi","gu") else sttCatalog.map{entry->entry.code}.toSet()}.filter{runCatching{if(selectedSttEngine=="shruti"){val p=SpeechModelCatalog.shruti(it.code);packs.snapshot(p).state==SpeechPackDownloadManager.State.COMPLETE&&p.files.all{file->java.io.File(packs.modelDirectory(p),file.relativePath).let{it.isFile&&it.length()>0L}}}else{val p=SpeechModelCatalog.indicConformer(it.code);packs.snapshot(p).files.all{f->f.state==SpeechPackDownloadManager.State.COMPLETE}&&OfflineSpeechEngineFactory.isReady(this,p)}}.getOrDefault(false)}
 private fun ttsPack(code:String)=when(selectedTtsModel){"indic"->SpeechModelCatalog.indicTinyTts(code);"supertonic"->if(code=="gu")SpeechModelCatalog.itantraVits("gu") else SpeechModelCatalog.supertonic3();else->SpeechModelCatalog.itantraVits(code)}
 private fun ttsLanguagesForModel()=ttsCatalog
 private fun isTtsPackReady(model:String,code:String)=runCatching{val p=when(model){"indic"->SpeechModelCatalog.indicTinyTts(code);"supertonic"->if(code=="gu")SpeechModelCatalog.itantraVits("gu") else SpeechModelCatalog.supertonic3();else->SpeechModelCatalog.itantraVits(code)};val snapshot=packs.snapshot(p);snapshot.files.isNotEmpty()&&snapshot.files.all{it.state==SpeechPackDownloadManager.State.COMPLETE}&&snapshot.state==SpeechPackDownloadManager.State.COMPLETE}.getOrDefault(false)
  private fun availableTtsModels()=listOf("itantra","indic","supertonic").filter{model->(model!="itantra" || primaryLanguage.selectedItemPosition!=0) && listOf("gu","hi","en").any{code->isTtsPackReady(model,code)}}
  private fun availableTts()=ttsLanguagesForModel().filter{isTtsPackReady(selectedTtsModel,it.code)}
 private fun refreshAvailability(){
  if(!::status.isInitialized)return
  val availableSttModels=availableStt()
  val availableTtsModelIds=availableTtsModels()
  val ttsLabels=mapOf("itantra" to "iTantra VITS","indic" to "Indic Tiny TTS","supertonic" to "Supertonic V3 · 10 voices")
  val ttsChoices=availableTtsModelIds.map{it to (ttsLabels[it]?:it)} + listOf("mobile" to "Mobile TTS · Phone voice")
  if(selectedTtsEngine=="offline" && selectedTtsModel !in availableTtsModelIds && availableTtsModelIds.isNotEmpty()) selectedTtsModel=availableTtsModelIds.first()
  ttsModel.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,ttsChoices.map{it.second})
  val selectedTtsIndex=ttsChoices.indexOfFirst{it.first==(if(selectedTtsEngine=="mobile")"mobile" else selectedTtsModel)}.coerceAtLeast(0)
  ttsModel.setSelection(selectedTtsIndex)
  ttsModel.isEnabled=true
  ttsModel.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
   override fun onNothingSelected(p:android.widget.AdapterView<*>?){}
   override fun onItemSelected(p:android.widget.AdapterView<*>?,v:View?,position:Int,id:Long){
    val choice=ttsChoices.getOrNull(position)?.first ?: "mobile"
    selectedTtsEngine=if(choice=="mobile")"mobile" else "offline"
    if(choice!="mobile") selectedTtsModel=choice
    val ready=if(selectedTtsEngine=="mobile")ttsCatalog else availableTts()
    if(selectedTtsEngine=="offline")selectedTts.retainAll(ready.map{it.code}.toSet())
    if(selectedTts.isEmpty())selectedTts.add(if(selectedTtsEngine=="mobile")"hi" else ready.firstOrNull()?.code ?: "hi")
    if(::ttsSummary.isInitialized)ttsSummary.text=if(selectedTtsEngine=="mobile")"Phone TTS language: "+selectedTts.joinToString() else selectionText(ttsCatalog,selectedTts,availableTts(),"No downloaded language pack for this model.")
    if(settingsReady)save(false)
   }
  }
  val sttChoices=listOf("offline" to "AI4Bharat IndicConformer INT8","shruti" to "Shruti · Hindi / Gujarati + English","mobile" to "Mobile Google Mic · Android Speech Recognition")
  sttModel.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,sttChoices.map{it.second})
  sttModel.setSelection(sttChoices.indexOfFirst{it.first==selectedSttEngine}.takeIf{it>=0}?:0)
  sttModel.isEnabled=true
  sttModel.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
   override fun onNothingSelected(p:android.widget.AdapterView<*>?){}
   override fun onItemSelected(p:android.widget.AdapterView<*>?,v:View?,position:Int,id:Long){
    selectedSttEngine=sttChoices.getOrNull(position)?.first ?: "offline"
    val ready=if(selectedSttEngine=="mobile")sttCatalog else availableStt()
    if(selectedSttEngine!="mobile")selectedStt.retainAll(ready.map{it.code}.toSet())
    if(selectedStt.isEmpty())selectedStt.add(if(selectedSttEngine=="mobile")"hi" else ready.firstOrNull()?.code ?: "hi")
    if(::sttSummary.isInitialized)sttSummary.text=if(selectedSttEngine=="mobile")"Mobile recognition language: "+selectedStt.joinToString() else selectionText(sttCatalog,selectedStt,ready,if(selectedSttEngine=="shruti")"Download Shruti Hindi or Gujarati in Download Models." else "No complete downloaded IndicConformer language packs found.")
    if(settingsReady)save(false)
   }
  }
  val sttReady=if(selectedSttEngine=="mobile")sttCatalog else availableStt()
  if(selectedSttEngine!="mobile" && sttReady.isNotEmpty())selectedStt.retainAll(sttReady.map{it.code}.toSet())
  if(selectedStt.isEmpty())selectedStt.add(if(selectedSttEngine=="mobile")"hi" else sttReady.firstOrNull()?.code ?: "hi")
  val ttsReady=if(selectedTtsEngine=="mobile")ttsCatalog else availableTts()
  if(selectedTtsEngine=="offline")selectedTts.retainAll(ttsReady.map{it.code}.toSet())
  if(selectedTts.isEmpty())selectedTts.add(if(selectedTtsEngine=="mobile")"hi" else ttsReady.firstOrNull()?.code ?: "hi")
  sttSummary.text=if(selectedSttEngine=="mobile")"Mobile recognition language: "+selectedStt.joinToString() else selectionText(sttCatalog,selectedStt,sttReady,if(selectedSttEngine=="shruti")"Download Shruti Hindi or Gujarati in Download Models." else "No complete downloaded IndicConformer language packs found.")
  ttsSummary.text=if(selectedTtsEngine=="mobile")"Phone TTS language: "+selectedTts.joinToString() else selectionText(ttsCatalog,selectedTts,ttsReady,"No downloaded language pack found for the selected TTS model.")
  val cfg=JarvisSettingsStore.read(this)
  status.text=when{
   JarvisApiStore.entries(this).isEmpty()&&JarvisSettingsStore.selectedLocalQwenModel(this)==null&&cfg.apiKey.isBlank()->"No AI API or local model selected. Open AI API Manager to add an API or select a downloaded local AI model."
   (selectedSttEngine=="offline"&&availableSttModels.isEmpty())||(selectedTtsEngine=="offline"&&ttsReady.isEmpty())->"Download the selected offline speech model pack(s), or choose Mobile Google Mic / Mobile TTS from the model list."
   !WakeWordEngineFactory.isReady(this,cfg.wakeWordModel)->"Selected JARVIS wake-word model is not downloaded or is incomplete. Download it first."
   else->"Ready to save and activate. Selected STT: ${selectedStt.joinToString()} · TTS: ${selectedTts.joinToString()}."
  }
 }
 private fun selectionText(all:List<Language>,selected:Set<String>,available:List<Language>,empty:String):String{
  if(available.isEmpty())return empty
  val names=all.filter{it.code in selected&&available.any{a->a.code==it.code}}.map{it.label}
  return if(names.isEmpty())"Tap Select to choose a downloaded language." else names.joinToString("  ·  ")
 }
 private fun chooseLanguages(isStt:Boolean){
  val catalog=if(isStt)sttCatalog else ttsCatalog
  val ready=if(isStt){if(sttEngineValue()=="mobile")sttCatalog else availableStt()}else{if(ttsEngineValue()=="mobile")ttsCatalog else availableTts()}
  if(ready.isEmpty()){Toast.makeText(this,"No matching language model is downloaded yet. Download it from the Download Models page on ChatWork home.",Toast.LENGTH_LONG).show();return}
  val selected=if(isStt)selectedStt else selectedTts
  val labels=ready.map{it.label}.toTypedArray();val checked=BooleanArray(ready.size){ready[it].code in selected}
  AlertDialog.Builder(this).setTitle(if(isStt)"Downloaded Voice To Text languages" else "Downloaded Text To Voice languages")
   .setMultiChoiceItems(labels,checked){_,which,on->if(on)selected.add(ready[which].code)else selected.remove(ready[which].code)}
   .setNegativeButton("Cancel",null).setPositiveButton("Apply"){_,_->if(selected.isEmpty()){Toast.makeText(this,"Select at least one downloaded language.",Toast.LENGTH_SHORT).show()}else{if(isStt)sttSummary.text=selectionText(catalog,selected,ready,"")else ttsSummary.text=selectionText(catalog,selected,ready,"");save(false)}}
   .show()
 }
 private fun save(show:Boolean):Boolean{
  selectedWakeWordModel=WakeWordEngineFactory.DEFAULT_MODEL_ID
  val oldConfig=JarvisSettingsStore.read(this)
  if(isActive() && selectedWakeWordModel!=oldConfig.wakeWordModel){status.text="Deactivate JARVIS before switching wake-word engines. Only one engine can own the microphone at a time.";return false}
  val primaryCode=listOf("hi","gu","en").getOrElse(primaryLanguage.selectedItemPosition) { "hi" }
  selectedStt.add(primaryCode)
  selectedTts.add(primaryCode)
  return runCatching{
   JarvisSettingsStore.save(this,oldConfig.provider,oldConfig.apiKey,selectedStt.toList(),selectedTts.toList(),selectedTtsModel,sttEngineValue(),ttsEngineValue(),selectedWakeWordModel,primaryCode,listOf("hi","gu","en").getOrElse(typingLanguage.selectedItemPosition) { "hi" },"female")
   if(show)Toast.makeText(this,"JARVIS settings saved.",Toast.LENGTH_SHORT).show()
   true
  }.getOrElse{status.text=it.message?: "Save failed";false}
 }
 private fun activate(){
  if(selectedStt.isEmpty()||selectedTts.isEmpty()){status.text="Select a language for both speech directions.";return}
  if(!save(false))return
  val cfg=JarvisSettingsStore.read(this);val stt=cfg.sttLanguage;val tts=cfg.ttsLanguage
  val sttPack=SpeechModelCatalog.indicConformer(stt);val ttsPack=ttsPack(tts)
  val missing=mutableListOf<String>()
  val localQwenId=JarvisSettingsStore.selectedLocalQwenModel(this)
  if(JarvisApiStore.entries(this).isEmpty()&&localQwenId==null&&cfg.apiKey.isBlank())missing.add("AI API or downloaded local AI model · Select one in AI API Manager")
  if(localQwenId!=null){
   val localManager=QwenModelManager(this)
   val localModel=localManager.models.firstOrNull{it.id==localQwenId}
   if(localModel==null||!localManager.valid(localManager.file(localModel),localModel))missing.add("Selected local AI model is missing or incomplete · Download it again")
  }
  if(cfg.sttEngine=="offline"&&!OfflineSpeechEngineFactory.isReady(this,sttPack))missing.add("IndicConformer $stt")
  if(cfg.sttEngine=="shruti"){val shrutiPack=SpeechModelCatalog.shruti(stt);if(packs.snapshot(shrutiPack).state!=SpeechPackDownloadManager.State.COMPLETE||!shrutiPack.files.all{file->java.io.File(packs.modelDirectory(shrutiPack),file.relativePath).let{it.isFile&&it.length()>0L}})missing.add("Shruti $stt")}
  if(cfg.ttsEngine=="offline"&&packs.snapshot(ttsPack).state!=SpeechPackDownloadManager.State.COMPLETE)missing.add("${selectedTtsModel.uppercase()} TTS $tts")
  if(!WakeWordEngineFactory.isReady(this,cfg.wakeWordModel))missing.add("JARVIS wake-word model: ${cfg.wakeWordModel}")
  if(missing.isNotEmpty()){status.text="Required downloaded models are missing or incomplete: ${missing.joinToString()}. Your saved settings are kept.";return}
  if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),8101);return}
  if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),8102);return}
  startJarvis()
 }
 private fun startJarvis(){
  mainHandler.removeCallbacks(servicePoll);servicePollAttempts=0
  JarvisSettingsStore.setActive(this,true)
  getSharedPreferences(WakeWordAssistantService.PREFS,MODE_PRIVATE).edit().putBoolean(WakeWordAssistantService.KEY_ACTIVE,true).putString(WakeWordAssistantService.KEY_STATUS,WakeWordAssistantService.STATUS_STARTING).putString(WakeWordAssistantService.KEY_STATUS_MESSAGE,"Starting JARVIS foreground microphone service…").remove(WakeWordAssistantService.KEY_ERROR).apply()
  try{
   val i=Intent(this,WakeWordAssistantService::class.java)
   if(Build.VERSION.SDK_INT>=26)startForegroundService(i)else startService(i)
   status.text="Starting JARVIS… waiting for microphone and wake-word confirmation."
   active.text="Starting JARVIS…";active.isEnabled=false
   mainHandler.postDelayed(servicePoll,400L)
  }catch(e:Exception){
   JarvisSettingsStore.setActive(this,false)
   getSharedPreferences(WakeWordAssistantService.PREFS,MODE_PRIVATE).edit().putBoolean(WakeWordAssistantService.KEY_ACTIVE,false).putString(WakeWordAssistantService.KEY_STATUS,WakeWordAssistantService.STATUS_ERROR).putString(WakeWordAssistantService.KEY_STATUS_MESSAGE,"Could not start JARVIS: ${e.message}").putString(WakeWordAssistantService.KEY_ERROR,e.message?:e.javaClass.simpleName).apply()
   status.text="Could not start JARVIS: ${e.message}";active.text="Retry Active JARVIS";active.isEnabled=true
  }
 }
 private fun deactivateConfirm(){AlertDialog.Builder(this).setTitle("Deactivate JARVIS?").setMessage("JARVIS stops listening and releases the microphone. Saved API key and language choices remain.").setNegativeButton("Cancel",null).setPositiveButton("Deactivate"){_,_->JarvisSettingsStore.setActive(this,false);getSharedPreferences(WakeWordAssistantService.PREFS,MODE_PRIVATE).edit().putBoolean(WakeWordAssistantService.KEY_ACTIVE,false).apply();startService(Intent(this,WakeWordAssistantService::class.java).setAction(WakeWordAssistantService.ACTION_STOP));status.text="JARVIS deactivated. The microphone is released.";active.text="Activate JARVIS"}.show()}
 private fun isActive()=JarvisSettingsStore.read(this).active||WakeWordAssistantService.isRunning
 override fun onRequestPermissionsResult(code:Int,p:Array<out String>,r:IntArray){super.onRequestPermissionsResult(code,p,r);if(code==8101||code==8102){if(r.isNotEmpty()&&r.all{it==PackageManager.PERMISSION_GRANTED})activate()else status.text="Microphone and notification permissions are required."}}
 private fun spinner(items:List<Pair<String,String>>,selected:String)=Spinner(this).apply{adapter=ArrayAdapter(this@JarvisSetupActivity,android.R.layout.simple_spinner_dropdown_item,items.map{it.first});setSelection(items.indexOfFirst{it.second==selected}.coerceAtLeast(0))}
 private fun section(v:String)=TextView(this).apply{text=v;textSize=17f;setTextColor(ink);typeface=android.graphics.Typeface.DEFAULT_BOLD;setPadding(0,dp(18),0,dp(8))}
 private fun hint(v:String)=TextView(this).apply{text=v;textSize=14f;setTextColor(muted);setPadding(0,dp(4),0,dp(8))}
 private fun button(v:String,click:()->Unit)=JarvisUiStyle.styleButton(this, Button(this).apply{text=v;setOnClickListener{click()}}).also { it.layoutParams = JarvisUiStyle.buttonParams(this) }
 private fun match()=LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)}
 private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
}
