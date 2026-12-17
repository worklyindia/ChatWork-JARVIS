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
 private lateinit var primaryLanguage:Spinner;private lateinit var typingLanguage:Spinner;private lateinit var avatarSpinner:Spinner;private lateinit var genderSpinner:Spinner;private lateinit var sttSummary:TextView;private lateinit var ttsSummary:TextView;private lateinit var voiceSummary:TextView;private lateinit var status:TextView;private lateinit var active:Button;private lateinit var sttModel:Spinner;private lateinit var ttsModel:Spinner
 private var selectedVoiceGender="female";private var selectedStt=linkedSetOf<String>();private var selectedTts=linkedSetOf<String>();private var selectedTtsModel="itantra";private var selectedSttEngine="offline";private var selectedTtsEngine="offline";private var selectedWakeWordModel=WakeWordEngineFactory.DEFAULT_MODEL_ID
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
  val cfg=JarvisSettingsStore.read(this)
  selectedStt=cfg.sttLanguages.toCollection(linkedSetOf())
  selectedTts=cfg.ttsLanguages.toCollection(linkedSetOf())
  selectedTtsModel=cfg.ttsModel
  selectedVoiceGender=cfg.voiceGender
  selectedSttEngine=cfg.sttEngine
  selectedTtsEngine=cfg.ttsEngine
  selectedWakeWordModel=cfg.wakeWordModel

  val root=LinearLayout(this).apply{orientation=1;setBackgroundColor(bg)}
  val head=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(14),dp(8),dp(14),dp(8))}
  head.addView(TextView(this).apply{
   text="‹";textSize=34f;setTextColor(ink);gravity=Gravity.CENTER
   setOnClickListener{finish()}
  },LinearLayout.LayoutParams(dp(44),dp(48)))
  head.addView(TextView(this).apply{
   text="JARVIS Manager";textSize=20f;setTextColor(ink)
   typeface=android.graphics.Typeface.DEFAULT_BOLD
  })
  root.addView(head)

  val scroll=ScrollView(this)
  val c=LinearLayout(this).apply{orientation=1;setPadding(dp(16),dp(12),dp(16),dp(20))}
  scroll.addView(c)
  root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))

  c.addView(section("Text To Voice"))
  ttsModel=Spinner(this);c.addView(ttsModel,match())
  ttsSummary=TextView(this).apply{setTextColor(muted);textSize=13f;setPadding(0,dp(5),0,0)}
  c.addView(selectionOption("Select Voice Languages",ttsSummary){chooseLanguages(false)},match())
  voiceSummary=TextView(this).apply{setTextColor(muted);textSize=13f;text=selectedVoiceLabel();setPadding(0,dp(2),0,0)}
  c.addView(selectionOption("Select Voice",voiceSummary){chooseTtsVoice()},match())
  c.addView(section("AI Speaking Style"))
  genderSpinner=Spinner(this).apply {
   adapter=ArrayAdapter(this@JarvisSetupActivity,android.R.layout.simple_spinner_dropdown_item,listOf("Feminine style" to "female","Masculine style" to "male").map{it.first})
   setSelection(if(selectedVoiceGender=="male")1 else 0,false)
   onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
    private var first=true
    override fun onNothingSelected(parent:android.widget.AdapterView<*>?){}
    override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:View?,position:Int,id:Long){
     if(first){first=false;return}
     selectedVoiceGender=if(position==1)"male" else "female"
     if(settingsReady)save(false)
    }
   }
  }
  c.addView(genderSpinner,match())

  c.addView(section("Voice To Text"))
  sttModel=Spinner(this);c.addView(sttModel,match())
  sttSummary=TextView(this).apply{setTextColor(muted);textSize=13f;setPadding(0,dp(2),0,0)}
  c.addView(selectionOption("Select Recognition Languages",sttSummary){chooseLanguages(true)},match())

  c.addView(section("Avatar · Video Call"))
  avatarSpinner=Spinner(this);c.addView(avatarSpinner,match())

  c.addView(section("Typing Letters (Mobile/PC)"))
  val typingChoice=cfg.typingLanguage.takeIf{it in setOf("hi","gu","en")}
   ?: if(cfg.primaryLanguage=="gu") "gu" else if(cfg.primaryLanguage=="en") "en" else "hi"
  typingLanguage=spinner(
   listOf("Hindi · हिन्दी" to "hi","Gujarati · ગુજરાતી" to "gu","English · ABC" to "en"),
   typingChoice
  )
  c.addView(typingLanguage,match())

  c.addView(section("AI Converter Language"))
  primaryLanguage=spinner(
   listOf("Hindi · हिन्दी" to "hi","Gujarati · ગુજરાતી" to "gu","English · India" to "en"),
   cfg.primaryLanguage
  )
  c.addView(primaryLanguage,match())

  c.addView(section("Wake Word Detector"))
  val wakeReady=WakeWordEngineFactory.isReady(this,WakeWordEngineFactory.DEFAULT_MODEL_ID)
  if(wakeReady){
   c.addView(TextView(this).apply{
    text="Wake Word Detector ✓";textSize=15f;setTextColor(ink)
    setPadding(dp(12),dp(12),dp(12),dp(12));setBackgroundColor(surface)
   },match())
  }else{
   c.addView(button("Download Model"){startActivity(Intent(this,SpeechDownloadsActivity::class.java))},match())
  }

  status=TextView(this).apply{visibility=View.GONE;textSize=13f;setTextColor(muted)}
  active=button(if(cfg.active||WakeWordAssistantService.isRunning)"Deactivate JARVIS" else "JARVIS Active"){
   if(isActive())deactivateConfirm() else activate()
  }
  root.addView(active,LinearLayout.LayoutParams(-1,dp(54)).apply{
   leftMargin=dp(16);rightMargin=dp(16);topMargin=dp(8);bottomMargin=dp(16)
  })

  setContentView(root)
  refreshAvatarSelector()
  refreshAvailability()
  settingsReady=true
  bindAutoSaveControls()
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

 private fun refreshAvatarSelector(){
  data class AvatarChoice(val key:String,val label:String,val localId:String?=null,val apiId:String?=null,val providerId:String?=null)
  val names=linkedMapOf("yiyao" to "Yi Yao","sophie" to "Sophie","murongxiao" to "Mu Rong Xiao","coldflame" to "Cold Flame","amelia" to "Amelia","zhaoya" to "Zhao Ya","xinyan" to "Xin Yan","xiaoxuan" to "Xiao Xuan","siyao" to "Si Yao","shiya" to "Shi Ya","dearsister" to "Dear Sister")
  val choices=mutableListOf<AvatarChoice>()
  choices.add(AvatarChoice("local:hologram","Hologram Face · Built-in"))
  names.forEach{(id,name)->val file=java.io.File(getExternalFilesDir("avatar_models"),id+".zip");if(file.isFile&&file.length()>10_000L)choices.add(AvatarChoice("local:"+id,"$name · Local",localId=id))}
  JarvisMediaApiStore.entries(this,JarvisMediaApiStore.Category.AVATAR).filter{JarvisMediaResourceCatalog.selected(this,it.provider.id,JarvisMediaApiStore.Category.AVATAR).isNotEmpty()}.forEach{entry->choices.add(AvatarChoice("api:"+entry.id,entry.provider.label+" · API",apiId=entry.id,providerId=entry.provider.id))}
  if(choices.isEmpty())choices.add(AvatarChoice("none","No avatar available · Download or Add API"))
  avatarSpinner.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,choices.map{it.label})
  val selectedApi=JarvisMediaApiStore.selected(this,JarvisMediaApiStore.Category.AVATAR)?.id
  val avatarPrefs=getSharedPreferences("chatwork_avatar_models",MODE_PRIVATE)
  if(selectedApi==null && avatarPrefs.getString("active_id","").isNullOrBlank()) avatarPrefs.edit().putString("active_id","hologram").apply()
  val selectedLocal=avatarPrefs.getString("active_id","").orEmpty()
  val selectedKey=selectedApi?.let{"api:"+it} ?: "local:"+selectedLocal.ifBlank{"hologram"}
  avatarSpinner.setSelection(choices.indexOfFirst{it.key==selectedKey}.coerceAtLeast(0),false)
  avatarSpinner.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
   private var first=true
   override fun onNothingSelected(parent:android.widget.AdapterView<*>?){}
   override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:View?,position:Int,id:Long){
    if(first){first=false;return}
    val choice=choices.getOrNull(position)?:return
    when{
     choice.apiId!=null->{JarvisMediaApiStore.select(this@JarvisSetupActivity,JarvisMediaApiStore.Category.AVATAR,choice.apiId);chooseSavedMediaResource(JarvisMediaApiStore.Category.AVATAR,choice.providerId.orEmpty())}
     choice.key=="local:hologram"->{JarvisMediaApiStore.select(this@JarvisSetupActivity,JarvisMediaApiStore.Category.AVATAR,null);getSharedPreferences("chatwork_avatar_models",MODE_PRIVATE).edit().putString("active_id","hologram").apply()}
     choice.localId!=null->{JarvisMediaApiStore.select(this@JarvisSetupActivity,JarvisMediaApiStore.Category.AVATAR,null);getSharedPreferences("chatwork_avatar_models",MODE_PRIVATE).edit().putString("active_id",choice.localId).apply()}
     else->startActivity(Intent(this@JarvisSetupActivity,SpeechDownloadsActivity::class.java))
    }
   }
  }
 }
 private fun bindAutoSaveControls(){
  val listener=object:android.widget.AdapterView.OnItemSelectedListener{
   override fun onNothingSelected(parent:android.widget.AdapterView<*>?){}
   override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:View?,position:Int,id:Long){if(settingsReady)save(false)}
  }
  primaryLanguage.onItemSelectedListener=listener
  typingLanguage.onItemSelectedListener=listener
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
 private fun ttsPack(code:String)=when(selectedTtsModel){"mithi"->SpeechModelCatalog.mithiV1Edge();"indic"->SpeechModelCatalog.indicTinyTts(code);"supertonic"->if(code=="gu")SpeechModelCatalog.itantraVits("gu") else SpeechModelCatalog.supertonic3();else->SpeechModelCatalog.itantraVits(code)}
 private fun ttsLanguagesForModel()=ttsCatalog
 private fun isTtsPackReady(model:String,code:String)=runCatching{val p=when(model){"mithi"->SpeechModelCatalog.mithiV1Edge();"indic"->SpeechModelCatalog.indicTinyTts(code);"supertonic"->if(code=="gu")SpeechModelCatalog.itantraVits("gu") else SpeechModelCatalog.supertonic3();else->SpeechModelCatalog.itantraVits(code)};val snapshot=packs.snapshot(p);snapshot.files.isNotEmpty()&&snapshot.files.all{it.state==SpeechPackDownloadManager.State.COMPLETE}&&snapshot.state==SpeechPackDownloadManager.State.COMPLETE}.getOrDefault(false)
  private fun availableTtsModels()=listOf("itantra","indic","supertonic").filter{model->(model!="itantra" || primaryLanguage.selectedItemPosition!=0) && listOf("gu","hi","en").any{code->isTtsPackReady(model,code)}} + listOf("mithi").filter { isTtsPackReady("mithi", "hi") }
  private fun availableTts()=ttsLanguagesForModel().filter{isTtsPackReady(selectedTtsModel,it.code)}
 private fun refreshAvailability(){
  if(!::status.isInitialized)return
  val availableSttModels=availableStt()
  val availableTtsModelIds=availableTtsModels()
  val ttsLabels=mapOf("itantra" to "iTantra VITS","indic" to "Indic Tiny TTS","supertonic" to "Supertonic V3 · 10 voices","mithi" to "Mithi v1 Edge · 10 voices · Offline CPU")
  val configuredTtsApis=JarvisMediaApiStore.entries(this,JarvisMediaApiStore.Category.TTS)
  configuredTtsApis.forEach{JarvisMediaResourceCatalog.ensureLegacyEntryResource(this,it)}
  val ttsApiEntries=configuredTtsApis.filter{JarvisMediaResourceCatalog.selected(this,it.provider.id,JarvisMediaApiStore.Category.TTS).isNotEmpty()}
  val ttsChoices=availableTtsModelIds.map{it to (ttsLabels[it]?:it)} +
   listOf("mobile" to "Mobile TTS · Phone voice") +
   ttsApiEntries.map{"api:"+it.id to (it.provider.label+" · API")}
  if(selectedTtsEngine=="offline" && selectedTtsModel !in availableTtsModelIds && availableTtsModelIds.isNotEmpty()) selectedTtsModel=availableTtsModelIds.first()
  ttsModel.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,ttsChoices.map{it.second})
  val selectedTtsApi=JarvisMediaApiStore.selected(this,JarvisMediaApiStore.Category.TTS)
  val selectedTtsKey=selectedTtsApi?.let{"api:"+it.id} ?: if(selectedTtsEngine=="mobile")"mobile" else selectedTtsModel
  val selectedTtsIndex=ttsChoices.indexOfFirst{it.first==selectedTtsKey}.coerceAtLeast(0)
  ttsModel.setSelection(selectedTtsIndex)
  ttsModel.isEnabled=true
  ttsModel.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
   override fun onNothingSelected(p:android.widget.AdapterView<*>?){}
   override fun onItemSelected(p:android.widget.AdapterView<*>?,v:View?,position:Int,id:Long){
    val choice=ttsChoices.getOrNull(position)?.first ?: "mobile"
    if(choice.startsWith("api:")){
     val entry=ttsApiEntries.firstOrNull{it.id==choice.removePrefix("api:")} ?: return
     val changed=selectedTtsApi?.id!=entry.id
     JarvisMediaApiStore.select(this@JarvisSetupActivity,JarvisMediaApiStore.Category.TTS,entry.id)
     if(::ttsSummary.isInitialized)ttsSummary.text=entry.provider.label+" · Cloud TTS API"
     if(changed)chooseSavedMediaResource(JarvisMediaApiStore.Category.TTS,entry.provider.id)
     return
    }
    JarvisMediaApiStore.select(this@JarvisSetupActivity,JarvisMediaApiStore.Category.TTS,null)
    selectedTtsEngine=if(choice=="mobile")"mobile" else "offline"
    if(choice!="mobile") selectedTtsModel=choice
    val ready=if(selectedTtsEngine=="mobile")ttsCatalog else availableTts()
    if(selectedTtsEngine=="offline")selectedTts.retainAll(ready.map{it.code}.toSet())
    if(selectedTts.isEmpty())selectedTts.add(if(selectedTtsEngine=="mobile")"hi" else ready.firstOrNull()?.code ?: "hi")
    if(::ttsSummary.isInitialized)ttsSummary.text=if(selectedTtsEngine=="mobile")"Phone TTS language: "+selectedTts.joinToString() else selectionText(ttsCatalog,selectedTts,availableTts(),"No downloaded language pack for this model.")
    if(settingsReady)save(false)
   }
  }
  val sttApiEntries=JarvisMediaApiStore.entries(this,JarvisMediaApiStore.Category.STT).filter{JarvisMediaResourceCatalog.selected(this,it.provider.id,JarvisMediaApiStore.Category.STT).isNotEmpty()}
  val sttChoices=buildList {
   if(availableSttModels.isNotEmpty()) add("offline" to "AI4Bharat IndicConformer INT8 · Downloaded")
   val shrutiReady=runCatching { listOf("hi","gu").any { code ->
    val pack=SpeechModelCatalog.shruti(code)
    packs.snapshot(pack).state==SpeechPackDownloadManager.State.COMPLETE &&
     pack.files.all { file -> java.io.File(packs.modelDirectory(pack),file.relativePath).let { it.isFile && it.length()>0L } }
   } }.getOrDefault(false)
   if(shrutiReady) add("shruti" to "Shruti · Downloaded")
   add("mobile" to "Mobile Google Mic · Android Speech Recognition")
   sttApiEntries.forEach { add("api:"+it.id to (it.provider.label+" · API")) }
  }
  val selectedSttApi=JarvisMediaApiStore.selected(this,JarvisMediaApiStore.Category.STT)
  if (selectedSttApi == null && selectedSttEngine !in sttChoices.map { it.first }) {
   selectedSttEngine = "mobile"
   selectedStt.retainAll(sttCatalog.map { it.code }.toSet())
   if (selectedStt.isEmpty()) selectedStt.add("hi")
   if (settingsReady) save(false)
  }
  val selectedSttKey=selectedSttApi?.let{"api:"+it.id} ?: selectedSttEngine
  sttModel.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,sttChoices.map{it.second})
  sttModel.setSelection(sttChoices.indexOfFirst{it.first==selectedSttKey}.takeIf{it>=0}?:0)
  sttModel.isEnabled=true
  sttModel.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
   override fun onNothingSelected(p:android.widget.AdapterView<*>?){}
   override fun onItemSelected(p:android.widget.AdapterView<*>?,v:View?,position:Int,id:Long){
    val choice=sttChoices.getOrNull(position)?.first ?: "mobile"
    if(choice.startsWith("api:")){
     val entry=sttApiEntries.firstOrNull{it.id==choice.removePrefix("api:")} ?: return
     val changed=selectedSttApi?.id!=entry.id
     JarvisMediaApiStore.select(this@JarvisSetupActivity,JarvisMediaApiStore.Category.STT,entry.id)
     if(::sttSummary.isInitialized)sttSummary.text=entry.provider.label+" · Cloud STT API"
     if(changed)chooseSavedMediaResource(JarvisMediaApiStore.Category.STT,entry.provider.id)
     return
    }
    JarvisMediaApiStore.select(this@JarvisSetupActivity,JarvisMediaApiStore.Category.STT,null)
    selectedSttEngine=choice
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
   if(selectedTtsModel=="mithi"&&selectedTtsEngine=="offline")ttsSummary.text = if(isTtsPackReady("mithi","hi")) "Mithi v1 Edge · Hindi, Gujarati, English · 10 voices · 24 kHz offline CPU." else "Mithi v1 Edge selected · Download the Mithi v1 Edge pack in Model Downloads to enable offline voice."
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
 private fun chooseTtsVoice(){
  val api=JarvisMediaApiStore.selected(this,JarvisMediaApiStore.Category.TTS)
  if(api!=null){
   chooseSavedMediaResource(JarvisMediaApiStore.Category.TTS,api.provider.id)
   return
  }
  val choices=when(selectedTtsEngine){
   "mobile"->listOf("Default phone voice")
   else->when(selectedTtsModel){
    "indic"->listOf("Female","Male")
    "supertonic"->listOf("M1 · Male","M2 · Male","M3 · Male","M4 · Male","M5 · Male","F1 · Female","F2 · Female","F3 · Female","F4 · Female","F5 · Female")
    "mithi"->listOf("Satvik","Anirban","Nakul","Vasant","Siddhant","Charvi","Ahana","Vaidehi","Malini","Jahnavi")
    else->listOf("Default voice")
   }
  }
  val prefs=getSharedPreferences("jarvis_voice_selection",MODE_PRIVATE)
  val current=prefs.getString("tts_voice",null)
  val checked=choices.indexOfFirst{it==current}.coerceAtLeast(0)
  AlertDialog.Builder(this).setTitle("Select TTS voice")
   .setSingleChoiceItems(choices.toTypedArray(),checked){dialog,which->
    val voice=choices[which]
    prefs.edit().putString("tts_voice",voice).apply()
    voiceSummary.text=voice
    dialog.dismiss()
    Toast.makeText(this,voice+" selected.",Toast.LENGTH_SHORT).show()
   }.setNegativeButton("Cancel",null).show()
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
  val oldConfig=JarvisSettingsStore.read(this)
  if(selectedWakeWordModel.isBlank()) selectedWakeWordModel=oldConfig.wakeWordModel
  if(isActive() && selectedWakeWordModel!=oldConfig.wakeWordModel){status.text="Deactivate JARVIS before switching wake-word engines. Only one engine can own the microphone at a time.";return false}
  val primaryCode=listOf("hi","gu","en").getOrElse(primaryLanguage.selectedItemPosition) { "hi" }
  selectedStt.add(primaryCode)
  selectedTts.add(primaryCode)
  return runCatching{
   JarvisSettingsStore.save(this,oldConfig.provider,oldConfig.apiKey,selectedStt.toList(),selectedTts.toList(),selectedTtsModel,sttEngineValue(),ttsEngineValue(),selectedWakeWordModel,primaryCode,listOf("hi","gu","en").getOrElse(typingLanguage.selectedItemPosition) { "hi" },selectedVoiceGender)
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
 private fun selectionOption(title:String,detail:TextView,action:()->Unit):View{
  val row=LinearLayout(this).apply{
   orientation=0
   gravity=Gravity.CENTER_VERTICAL
   setPadding(dp(2),dp(8),dp(2),dp(8))
   minimumHeight=dp(54)
   isClickable=true
   isFocusable=true
   setOnClickListener{action()}
  }
  val labels=LinearLayout(this).apply{orientation=1;gravity=Gravity.CENTER_VERTICAL}
  labels.addView(TextView(this).apply{
   text=title;textSize=14f;setTextColor(ink)
   typeface=android.graphics.Typeface.DEFAULT_BOLD
  })
  detail.setPadding(0,dp(3),0,0)
  labels.addView(detail)
  row.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
  row.addView(TextView(this).apply{
   text="›";textSize=25f;setTextColor(muted);gravity=Gravity.CENTER
  },LinearLayout.LayoutParams(dp(32),dp(40)))
  return row
 }
 private fun selectedVoiceLabel():String{
  val api=JarvisMediaApiStore.selected(this,JarvisMediaApiStore.Category.TTS)
  if(api!=null)return api.resourceName.ifBlank{api.provider.label+" voice"}
  return getSharedPreferences("jarvis_voice_selection",MODE_PRIVATE).getString("tts_voice",null)
   ?: if(selectedTtsModel=="supertonic")"F1 · Female (default)" else "Default voice"
 }
 private fun section(v:String)=TextView(this).apply{text=v;textSize=17f;setTextColor(ink);typeface=android.graphics.Typeface.DEFAULT_BOLD;setPadding(0,dp(18),0,dp(8))}
 private fun hint(v:String)=TextView(this).apply{text=v;textSize=14f;setTextColor(muted);setPadding(0,dp(4),0,dp(8))}
 private fun button(v:String,click:()->Unit)=JarvisUiStyle.styleButton(this, Button(this).apply{text=v;setOnClickListener{click()}}).also { it.layoutParams = JarvisUiStyle.buttonParams(this) }
 private fun match()=LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)}
 private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
}
