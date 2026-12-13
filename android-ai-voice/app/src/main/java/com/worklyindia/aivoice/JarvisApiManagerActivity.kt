package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlertDialog
import android.media.MediaPlayer
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.VideoView
import android.widget.MediaController
import android.graphics.BitmapFactory
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

/** Manage locally encrypted API credentials and optional on-device local AI model selection. */
class JarvisApiManagerActivity:Activity(){
 private val ink get()=if(ChatWorkTheme.isDark(this))0xFFECEEF2.toInt() else 0xFF171816.toInt()
 private val muted get()=if(ChatWorkTheme.isDark(this))0xFF9BA3AF.toInt() else 0xFF5F605A.toInt()
 private val bg get()=if(ChatWorkTheme.isDark(this))0xFF0E1013.toInt() else 0xFFF2F2EF.toInt()
 private val surface get()=if(ChatWorkTheme.isDark(this))0xFF171A1F.toInt() else 0xFFFFFFFF.toInt()
 private lateinit var list:LinearLayout
 private var selectedCategory="AI"
 private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
 private fun apiHelpUrl(providerId:String):String?=when(providerId){
  "openai"->"https://platform.openai.com/api-keys"
  "gemini"->"https://aistudio.google.com/app/apikey"
  "anthropic"->"https://console.anthropic.com/settings/keys"
  "groq","groq-whisper","groq-tts"->"https://console.groq.com/keys"
  "cloudflare"->"https://dash.cloudflare.com/profile/api-tokens"
  "openrouter"->"https://openrouter.ai/keys"
  "vercel"->"https://vercel.com/ai-gateway"
  "deepseek"->"https://platform.deepseek.com/api_keys"
  "mistral"->"https://console.mistral.ai/api-keys/"
  "xai"->"https://console.x.ai/"
  "together"->"https://api.together.ai/settings/api-keys"
  "fireworks"->"https://fireworks.ai/account/api-keys"
  "cerebras"->"https://cloud.cerebras.ai/"
  "sambanova"->"https://cloud.sambanova.ai/"
  "perplexity"->"https://www.perplexity.ai/settings/api"
  "cohere"->"https://dashboard.cohere.com/api-keys"
  "huggingface"->"https://huggingface.co/settings/tokens"
  "qwen"->"https://modelstudio.console.alibabacloud.com/"
  "elevenlabs","elevenlabs-stt"->"https://elevenlabs.io/app/settings/api-keys"
  "deepgram-stt","deepgram-tts"->"https://console.deepgram.com/"
  "sarvam","sarvam-stt"->"https://dashboard.sarvam.ai/"
  "tavus"->"https://platform.tavus.io/"
  "heygen"->"https://app.liveavatar.com/"
  "simli"->"https://platform.simli.com/"
  else->null
 }
 private fun addApiHelpLink(parent:LinearLayout,providerId:()->String,visible:()->Boolean={true}):TextView{
  val link=TextView(this).apply{
   text="Get API ↗";textSize=12f;setTextColor(0xFF2589FF.toInt())
   gravity=Gravity.END;setPadding(0,dp(2),0,dp(6));isClickable=true
   setOnClickListener{apiHelpUrl(providerId())?.let{url->runCatching{startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url))) }.onFailure{Toast.makeText(this@JarvisApiManagerActivity,"Could not open provider page.",Toast.LENGTH_SHORT).show()}}
    }
  }
  parent.addView(link,LinearLayout.LayoutParams(-1,-2))
  link.visibility=if(visible())View.VISIBLE else View.GONE
  return link
 }
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);ChatWorkTheme.applyWindow(this);render()}
 private fun render(){
  val root=LinearLayout(this).apply{orientation=1;setBackgroundColor(bg)}
  val header=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),0,dp(16),0);minimumHeight=dp(52)}
  header.addView(TextView(this).apply{text="‹";textSize=30f;gravity=Gravity.CENTER;setTextColor(ink);contentDescription="Back";setOnClickListener{finish()}},LinearLayout.LayoutParams(dp(40),dp(44)))
  header.addView(TextView(this).apply{text="API Manager";textSize=20f;gravity=Gravity.CENTER_VERTICAL;setTextColor(ink);typeface=android.graphics.Typeface.DEFAULT_BOLD},LinearLayout.LayoutParams(0,dp(44),1f))
  header.addView(TextView(this).apply{
   text="＋";textSize=22f;gravity=Gravity.CENTER;setTextColor(ink);contentDescription="Add API"
   background=GradientDrawable().apply{setColor(surface);setStroke(dp(1),if(ChatWorkTheme.isDark(this@JarvisApiManagerActivity))0xFF343A43.toInt() else 0xFFE3E3DE.toInt());cornerRadius=dp(12).toFloat()}
   setOnClickListener{when(selectedCategory){"AI"->showAddDialog();"STT"->showSpeechApiDialog(JarvisMediaApiStore.Category.STT);"TTS"->showSpeechApiDialog(JarvisMediaApiStore.Category.TTS);else->showSpeechApiDialog(JarvisMediaApiStore.Category.AVATAR)}}
  },LinearLayout.LayoutParams(dp(44),dp(40)))
  root.addView(header,LinearLayout.LayoutParams(-1,dp(52)))
  root.addView(View(this).apply{setBackgroundColor(if(ChatWorkTheme.isDark(this@JarvisApiManagerActivity))0xFF2A2F37.toInt() else 0xFFE3E3DE.toInt())},LinearLayout.LayoutParams(-1,dp(1)))
  val scroll=ScrollView(this);val content=LinearLayout(this).apply{orientation=1;setPadding(dp(16),dp(8),dp(16),dp(24))}
  scroll.addView(content);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
  val tabs=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER;weightSum=4f}
  listOf("AI","STT","TTS","Avatar").forEach{item->
   val active=item==selectedCategory
   val tile=LinearLayout(this).apply{orientation=1;gravity=Gravity.CENTER;setPadding(dp(3),dp(7),dp(3),dp(7));background=GradientDrawable().apply{
    setColor(if(active)0xFF394655.toInt() else surface)
    setStroke(dp(1),if(active)0xFF64758A.toInt() else if(ChatWorkTheme.isDark(this@JarvisApiManagerActivity))0xFF303640.toInt() else 0xFFE1E4E8.toInt())
    cornerRadius=dp(13).toFloat()
   };setOnClickListener{if(selectedCategory!=item){selectedCategory=item;render()}}}
   val glyph=when(item){"AI"->"✦";"STT"->"≋";"TTS"->"♫";else->"☺︎"}
   tile.addView(TextView(this).apply{text=glyph;textSize=19f;typeface=android.graphics.Typeface.DEFAULT;gravity=Gravity.CENTER;setTextColor(if(active)0xFFFFFFFF.toInt() else ink);background=GradientDrawable().apply{setColor(if(active)0xFF526174.toInt() else surface);setStroke(dp(1),if(ChatWorkTheme.isDark(this@JarvisApiManagerActivity))0xFF343A43.toInt() else 0xFFE3E3DE.toInt());shape=GradientDrawable.OVAL}},LinearLayout.LayoutParams(dp(32),dp(32)))
   tile.addView(TextView(this).apply{text=item;textSize=11f;gravity=Gravity.CENTER;setTextColor(if(active)0xFFFFFFFF.toInt() else ink);setPadding(0,dp(4),0,0)})
   tabs.addView(tile,LinearLayout.LayoutParams(0,dp(70),1f).apply{marginStart=dp(5);marginEnd=dp(5)})
  }
  content.addView(tabs,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(12)})
  list=LinearLayout(this).apply{orientation=1};content.addView(list,LinearLayout.LayoutParams(-1,-2))
  refreshList();setContentView(root);applyReferenceStyle(root)
 }
 private fun refreshList(){
  list.removeAllViews()
  if(selectedCategory!="AI"){
   val category=when(selectedCategory){
    "STT"->JarvisMediaApiStore.Category.STT
    "TTS"->JarvisMediaApiStore.Category.TTS
    else->JarvisMediaApiStore.Category.AVATAR
   }
   val entries=JarvisMediaApiStore.entries(this,category)
   val selected=JarvisMediaApiStore.selected(this,category)
   if(entries.isEmpty()){
    list.addView(TextView(this).apply{text="No "+selectedCategory+" API added yet.";textSize=14f;setTextColor(muted);setPadding(0,dp(18),0,dp(18))})
    return
   }
   entries.forEachIndexed{index,entry->
    val card=LinearLayout(this).apply{
     orientation=1;setPadding(dp(14),dp(14),dp(14),dp(14))
     background=GradientDrawable().apply{
      setColor(surface)
      setStroke(dp(1),if(ChatWorkTheme.isDark(this@JarvisApiManagerActivity))0xFF2A2F37.toInt() else 0xFFE3E3DE.toInt())
      cornerRadius=dp(17).toFloat()
     }
    }
    card.addView(TextView(this).apply{
     text=(index+1).toString()+". "+entry.provider.label
     textSize=16f;setTextColor(ink);typeface=android.graphics.Typeface.DEFAULT_BOLD
    })
    card.addView(TextView(this).apply{
     text=(if(selected?.id==entry.id)"Selected API" else "Tap card to select")+
       "\\nAPI key: ••••••••••••\\n"+entry.endpoint
     textSize=12f;setTextColor(muted);setPadding(0,dp(5),0,dp(8))
    })
    card.isClickable=true
    card.isFocusable=true
    card.setOnClickListener{
     JarvisMediaApiStore.select(this@JarvisApiManagerActivity,category,entry.id)
     refreshList()
    }
    val actions=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER}
    fun iconAction(glyph:String,description:String,enabled:Boolean=true,run:()->Unit){
     val v=TextView(this@JarvisApiManagerActivity).apply{
      text=glyph;textSize=19f;gravity=Gravity.CENTER;setTextColor(ink)
      contentDescription=description;isEnabled=enabled;alpha=if(enabled)1f else 0.35f
      minHeight=dp(44);minWidth=dp(44)
      background=GradientDrawable().apply{
       setColor(surface)
       setStroke(dp(1),if(ChatWorkTheme.isDark(this@JarvisApiManagerActivity))0xFF343A43.toInt() else 0xFFE3E3DE.toInt())
       shape=GradientDrawable.OVAL
      }
      setOnClickListener{run()}
     }
     actions.addView(v,LinearLayout.LayoutParams(0,dp(44),1f).apply{marginStart=dp(5);marginEnd=dp(5)})
    }
    iconAction("↑","Move up",index>0){JarvisMediaApiStore.move(this@JarvisApiManagerActivity,category,entry.id,-1);refreshList()}
    iconAction("↓","Move down",index<entries.lastIndex){JarvisMediaApiStore.move(this@JarvisApiManagerActivity,category,entry.id,1);refreshList()}
    iconAction("✎","Edit API"){showSpeechApiDialog(category,entry)}
    iconAction("×","Remove API"){
     AlertDialog.Builder(this@JarvisApiManagerActivity).setTitle("Remove "+entry.provider.label+"?")
      .setMessage("This removes the saved API key from this phone.")
      .setNegativeButton("Cancel",null)
      .setPositiveButton("Remove"){_,_->JarvisMediaApiStore.remove(this@JarvisApiManagerActivity,entry.id);refreshList()}
      .show()
    }
    card.addView(actions)
    list.addView(card,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(10)})
   }
   return
  }
  val items=JarvisApiStore.entries(this)
  val localId=JarvisSettingsStore.selectedLocalQwenModel(this)
  val manager=QwenModelManager(this)
  val localModel=manager.models.firstOrNull{it.id==localId}
  val localUsable=localModel!=null && manager.valid(manager.file(localModel),localModel)
  val rows=items.map{"api:"+it.id}.toMutableList()
  if(localId!=null) rows.add(items.size,"local")
  if(rows.isEmpty()) list.addView(TextView(this).apply{text="No API or local model selected. Add an API or download a local AI model.";textSize=14f;setTextColor(muted);setPadding(0,dp(18),0,dp(18))})
  rows.forEachIndexed{position,row->
   val card=LinearLayout(this).apply{orientation=1;setPadding(dp(14),dp(14),dp(14),dp(14));background=GradientDrawable().apply{setColor(surface);setStroke(dp(1),if((resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES)0xFF2A2F37.toInt() else 0xFFE3E3DE.toInt());cornerRadius=dp(17).toFloat()}}
   if(row=="local"){
    card.addView(TextView(this).apply{text="${position+1}. LOCAL · "+(localModel?.title ?: localId.orEmpty());textSize=16f;setTextColor(ink);typeface=android.graphics.Typeface.DEFAULT_BOLD})
    card.addView(TextView(this).apply{text=if(localUsable)"Downloaded · Offline inference · No API key" else "Model file missing or incomplete · Re-download required";textSize=12f;setTextColor(muted);setPadding(0,dp(5),0,dp(8))})
    val actions=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER}
    fun icon(label:String,description:String,enabled:Boolean=true,run:()->Unit){
     val v=TextView(this@JarvisApiManagerActivity).apply{text=label;textSize=19f;gravity=Gravity.CENTER;setTextColor(ink);contentDescription=description;isEnabled=enabled;alpha=if(enabled)1f else 0.35f;minHeight=dp(44);minWidth=dp(44);setOnClickListener{run()};background=GradientDrawable().apply{setColor(surface);setStroke(dp(1),if(ChatWorkTheme.isDark(this@JarvisApiManagerActivity))0xFF343A43.toInt() else 0xFFE3E3DE.toInt());shape=GradientDrawable.OVAL}}
     actions.addView(v,LinearLayout.LayoutParams(0,dp(44),1f))
    }
    // The selected local model is intentionally fixed as the final fallback.
    icon("×","Remove local model"){JarvisSettingsStore.setSelectedLocalQwenModel(this@JarvisApiManagerActivity,null);refreshList()}
    card.addView(actions)
   }else{
    val item=items.firstOrNull{"api:"+it.id==row} ?: return@forEachIndexed
    card.addView(TextView(this).apply{text="${position+1}. "+item.provider.label;textSize=16f;setTextColor(ink);typeface=android.graphics.Typeface.DEFAULT_BOLD})
    card.addView(TextView(this).apply{text="Model: "+item.model+"\nAPI key: ••••••••••••";textSize=12f;setTextColor(muted);setPadding(0,dp(5),0,dp(8))})
    val actions=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER}
    fun icon(label:String,description:String,enabled:Boolean=true,run:()->Unit){
     val v=TextView(this@JarvisApiManagerActivity).apply{text=label;textSize=18f;gravity=Gravity.CENTER;setTextColor(ink);contentDescription=description;isEnabled=enabled;alpha=if(enabled)1f else 0.35f;minHeight=dp(44);minWidth=dp(44);setOnClickListener{run()};background=GradientDrawable().apply{setColor(surface);setStroke(dp(1),if(ChatWorkTheme.isDark(this@JarvisApiManagerActivity))0xFF343A43.toInt() else 0xFFE3E3DE.toInt());shape=GradientDrawable.OVAL}}
     actions.addView(v,LinearLayout.LayoutParams(0,dp(44),1f).apply{marginStart=dp(5);marginEnd=dp(5)})
    }
    icon("↑","Move up",position>0){moveFallbackRow(rows,position,-1)}
    icon("↓","Move down",position<rows.lastIndex){moveFallbackRow(rows,position,1)}
    icon("✎","Edit API"){showAddDialog(item.provider.id,item.model,item.endpoint)}
    icon("×","Remove API from this phone"){AlertDialog.Builder(this).setTitle("Remove "+item.provider.label+"?").setMessage("This removes the locally encrypted API key and its fallback entry from this phone.").setNegativeButton("Cancel",null).setPositiveButton("Remove"){_,_->JarvisApiStore.remove(this,item.id);refreshList();Toast.makeText(this,"API removed from this phone.",Toast.LENGTH_SHORT).show()}.show()}
    card.addView(actions)
   }
   val lp=LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(16);list.addView(card,lp)
  }
 }

 private fun addSpeechAvatarSection(parent:LinearLayout){
  val heading=TextView(this).apply{text="Speech & Avatar APIs";textSize=18f;setTextColor(ink);typeface=android.graphics.Typeface.DEFAULT_BOLD;setPadding(0,dp(18),0,dp(8))}
  parent.addView(heading)
  JarvisMediaApiStore.Category.values().forEach{category->
   val selected=JarvisMediaApiStore.selected(this,category)
   val title=when(category){JarvisMediaApiStore.Category.STT->"Voice To Text · STT";JarvisMediaApiStore.Category.TTS->"Text To Voice · TTS";else->"AI Avatar"}
   val row=LinearLayout(this).apply{orientation=1;setPadding(dp(12),dp(10),dp(12),dp(10));background=GradientDrawable().apply{setColor(surface);setStroke(dp(1),if(ChatWorkTheme.isDark(this@JarvisApiManagerActivity))0xFF2A2F37.toInt() else 0xFFE3E3DE.toInt());cornerRadius=dp(14).toFloat()}}
   row.addView(TextView(this).apply{text=title;textSize=15f;setTextColor(ink);typeface=android.graphics.Typeface.DEFAULT_BOLD})
   row.addView(TextView(this).apply{text=selected?.let{it.provider.label+(if(it.resourceName.isNotBlank())" · "+it.resourceName else if(it.resourceId.isNotBlank())" · ID "+it.resourceId else "")}?: "Not selected";textSize=12f;setTextColor(muted);setPadding(0,dp(4),0,dp(8))})
   val actions=LinearLayout(this).apply{orientation=0}
   actions.addView(Button(this@JarvisApiManagerActivity).apply{text="＋ Add API";isAllCaps=false;setOnClickListener{showSpeechApiDialog(category)}},LinearLayout.LayoutParams(0,dp(44),1f))
   actions.addView(Button(this@JarvisApiManagerActivity).apply{text="Manage List";isAllCaps=false;setOnClickListener{manageResources(category)}},LinearLayout.LayoutParams(0,dp(44),1f))
   actions.addView(Button(this@JarvisApiManagerActivity).apply{text="Select API";isAllCaps=false;setOnClickListener{
    val entries=JarvisMediaApiStore.entries(this@JarvisApiManagerActivity,category)
    val labels=entries.map{it.provider.label}+"Offline / None"
    AlertDialog.Builder(this@JarvisApiManagerActivity).setTitle("Select "+title).setItems(labels.toTypedArray()){_,which->JarvisMediaApiStore.select(this@JarvisApiManagerActivity,category,entries.getOrNull(which)?.id);render()}
     .show()
   }},LinearLayout.LayoutParams(0,dp(44),1f))
   row.addView(actions);parent.addView(row,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(8)})
  }
 }
 private fun showSpeechApiDialog(category:JarvisMediaApiStore.Category,existing:JarvisMediaApiStore.Entry?=null){
  val providers=JarvisMediaApiStore.providers.filter{it.category==category}
  if(providers.isEmpty()){Toast.makeText(this,"No provider is available for this category.",Toast.LENGTH_LONG).show();return}
  val box=LinearLayout(this).apply{orientation=1;setPadding(dp(20),dp(8),dp(20),0)}
  val platform=Spinner(this).apply{adapter=ArrayAdapter(this@JarvisApiManagerActivity,android.R.layout.simple_spinner_dropdown_item,providers.map{it.label});isEnabled=existing==null;if(existing!=null)setSelection(providers.indexOfFirst{it.id==existing.provider.id}.coerceAtLeast(0))}
  val endpoint=EditText(this).apply{hint="API base URL (HTTPS)";setSingleLine(true);setTextColor(ink);setHintTextColor(muted);setText(existing?.endpoint?:providers.first().endpoint);inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI}
  val key=EditText(this).apply{hint=if(existing==null)"API key / token" else "New API key (blank keeps saved key)";setSingleLine(true);setTextColor(ink);setHintTextColor(muted);inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD}
  val mode=Spinner(this)
  val manualLabel=TextView(this).apply{text=if(category==JarvisMediaApiStore.Category.TTS)"Manual Voice" else if(category==JarvisMediaApiStore.Category.AVATAR)"Manual Avatar" else "Manual STT Model";setTextColor(ink)}
  val manualRows=LinearLayout(this).apply{orientation=1}
  val resourceInputs=mutableListOf<Pair<EditText,EditText>>()
  val addResource=TextView(this).apply{text="＋ Add";textSize=14f;setTextColor(0xFF2589FF.toInt());setPadding(0,dp(8),0,dp(8));isClickable=true}
  fun addResourceRow(nameValue:String="",idValue:String=""){
   val row=LinearLayout(this).apply{orientation=1;setPadding(0,dp(4),0,dp(8))}
   val name=EditText(this).apply{hint=if(category==JarvisMediaApiStore.Category.TTS)"Voice name" else if(category==JarvisMediaApiStore.Category.AVATAR)"Avatar name" else "Model name";setSingleLine(true);setTextColor(ink);setHintTextColor(muted);setText(nameValue)}
   val id=EditText(this).apply{hint=if(category==JarvisMediaApiStore.Category.TTS)"Voice ID" else if(category==JarvisMediaApiStore.Category.AVATAR)"Avatar / Replica ID" else "Model ID";setSingleLine(true);setTextColor(ink);setHintTextColor(muted);setText(idValue)}
   val remove=TextView(this).apply{text="✕ Remove this ID";textSize=12f;setTextColor(0xFFE05A5A.toInt());setPadding(0,dp(4),0,dp(4))}
   val fields=LinearLayout(this).apply{orientation=1}
   fields.addView(name);fields.addView(id);fields.addView(remove)
   row.addView(fields)
   manualRows.addView(row,manualRows.indexOfChild(addResource).let{if(it<0)manualRows.childCount else it})
   val pair=name to id
   resourceInputs.add(pair)
   remove.setOnClickListener{
    if(resourceInputs.size<=1){name.text.clear();id.text.clear()}
    else{resourceInputs.remove(pair);manualRows.removeView(row)}
   }
  }
  addResource.setOnClickListener{addResourceRow()}
  if(existing!=null)addResourceRow(existing.resourceName,existing.resourceId) else addResourceRow()
  manualRows.addView(addResource)
  val manualScroll=ScrollView(this).apply{isFillViewport=false;addView(manualRows)}
  fun updateManualVisibility(){
   val provider=providers.getOrNull(platform.selectedItemPosition)?:return
   val show=!JarvisMediaResourceCatalog.supportsAutomatic(provider.id)||mode.selectedItemPosition==1
   manualLabel.visibility=if(show)View.VISIBLE else View.GONE
   manualScroll.visibility=if(show)View.VISIBLE else View.GONE
  }
  fun setModeOptions(){
   val provider=providers.getOrNull(platform.selectedItemPosition)?:return
   val auto=JarvisMediaResourceCatalog.supportsAutomatic(provider.id)
   mode.adapter=ArrayAdapter(this@JarvisApiManagerActivity,android.R.layout.simple_spinner_dropdown_item,if(auto)listOf("Automatic Fetch","Manual Add") else listOf("Manual Add · Automatic Fetch unavailable"))
   mode.isEnabled=auto
   mode.setSelection(0)
   updateManualVisibility()
  }
  box.addView(TextView(this).apply{text="Platform";setTextColor(ink)});box.addView(platform)
  box.addView(TextView(this).apply{text="API base URL · provider default";setTextColor(ink)});box.addView(endpoint)
  box.addView(TextView(this).apply{text="API key";setTextColor(ink)});box.addView(key)
  val apiHelp=addApiHelpLink(box,{providers.getOrNull(platform.selectedItemPosition)?.id.orEmpty()})
  box.addView(TextView(this).apply{text="Resource selection";setTextColor(ink);setPadding(0,dp(8),0,0)});box.addView(mode)
  box.addView(manualLabel);box.addView(manualScroll)
  mode.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
   override fun onNothingSelected(p:android.widget.AdapterView<*>?){}
   override fun onItemSelected(p:android.widget.AdapterView<*>?,v:View?,position:Int,id:Long){updateManualVisibility()}
  }
  platform.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
   override fun onNothingSelected(p:android.widget.AdapterView<*>?){}
   override fun onItemSelected(p:android.widget.AdapterView<*>?,v:View?,position:Int,id:Long){if(existing==null)endpoint.setText(providers.getOrNull(position)?.endpoint.orEmpty());apiHelp.visibility=if(apiHelpUrl(providers.getOrNull(position)?.id.orEmpty())!=null)View.VISIBLE else View.GONE;setModeOptions()}
  }
  setModeOptions()
  val fullPage=ScrollView(this).apply{isFillViewport=true;addView(box)}
  val dialog=AlertDialog.Builder(this).setTitle(if(existing==null)"Add "+category.title else "Edit "+category.title).setView(fullPage).setNegativeButton("Cancel",null).setPositiveButton("Test & Save",null).create()
  dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
   val provider=providers.getOrNull(platform.selectedItemPosition)?:return@setOnClickListener
   val secret=key.text.toString().trim().ifBlank{existing?.apiKey.orEmpty()}
   if(secret.isBlank()){Toast.makeText(this,"Enter API key first.",Toast.LENGTH_LONG).show();return@setOnClickListener}
   val auto=JarvisMediaResourceCatalog.supportsAutomatic(provider.id)&&mode.selectedItemPosition==0
   val resources=if(auto) emptyList() else resourceInputs.mapNotNull{(name,id)->id.text.toString().trim().takeIf{it.isNotBlank()}?.let{it to name.text.toString().trim()}}
   if(!auto&&resources.isEmpty()){Toast.makeText(this,"Add at least one model / voice / avatar ID.",Toast.LENGTH_LONG).show();return@setOnClickListener}
   val button=dialog.getButton(AlertDialog.BUTTON_POSITIVE);button.isEnabled=false;button.text="Testing…"
   Thread{runCatching{
    JarvisMediaApiStore.test(this@JarvisApiManagerActivity,provider.id,secret,endpoint.text.toString())
    JarvisMediaApiStore.save(this,provider.id,secret,endpoint.text.toString())
    resources.forEach{(resourceId,resourceName)->JarvisMediaResourceCatalog.addManual(this,provider.id,category,resourceId,resourceName)}
    provider.id
   }.onSuccess{providerId->runOnUiThread{
    if(!isFinishing){
     dialog.dismiss();render()
     if(auto)fetchAndChooseResources(category,providerId)
     else Toast.makeText(this, "API tested and saved · ${resources.size} resource(s) added.",Toast.LENGTH_LONG).show()
    }
   }}.onFailure{error->runOnUiThread{button.isEnabled=true;button.text="Test & Save";Toast.makeText(this,error.message?:"API test failed; nothing saved.",Toast.LENGTH_LONG).show()}}}.start()
  }}
  dialog.show()
  dialog.window?.apply{setLayout(-1,-1);setBackgroundDrawable(android.graphics.drawable.ColorDrawable(bg));setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)}
 }
 private fun manageResources(category:JarvisMediaApiStore.Category){
  val api=JarvisMediaApiStore.selected(this,category)
  if(api==null){Toast.makeText(this,"Select and test an API first.",Toast.LENGTH_LONG).show();return}
  val saved=JarvisMediaResourceCatalog.selected(this,api.provider.id,category)
  val auto=JarvisMediaResourceCatalog.supportsAutomatic(api.provider.id)
  val actions=if(auto) listOf("✎ Edit API settings","↻ Refresh Available Resources","＋ Add Manual ID")+saved.map{"✓ "+it.name+" · "+it.id} else listOf("✎ Edit API settings","＋ Add Manual ID")+saved.map{"✓ "+it.name+" · "+it.id}
  AlertDialog.Builder(this).setTitle("Manage "+category.title).setItems(actions.toTypedArray()){_,which->
   when(which){
    0->showSpeechApiDialog(category,api)
    1->{if(auto)fetchAndChooseResources(category,api.provider.id) else showManualResourceDialog(category,api.provider.id)}
    2->{showManualResourceDialog(category,api.provider.id)}
    else->{val item=saved.getOrNull(which-(if(auto)3 else 2))?:return@setItems
     AlertDialog.Builder(this).setTitle(item.name).setItems(arrayOf("Set as default","Edit name / ID","Remove")){_,action->
      when(action){
       0->{JarvisMediaResourceCatalog.selectDefault(this,api.provider.id,category,item.id);Toast.makeText(this,"Default saved.",Toast.LENGTH_SHORT).show();render()}
       1->showEditResourceDialog(category,api.provider.id,item)
       2->{JarvisMediaResourceCatalog.remove(this,api.provider.id,category,item.id);render()}
      }
     }.show()
    }
   }
  }.setNegativeButton("Close",null).show()
 }
 private fun fetchAndChooseResources(category:JarvisMediaApiStore.Category,providerId:String,forceRefresh:Boolean=false){
  val entry=JarvisMediaApiStore.entries(this,category).firstOrNull{it.provider.id==providerId}?:return
  if(!JarvisMediaResourceCatalog.supportsAutomatic(providerId)){showManualResourceDialog(category,providerId);return}
  Toast.makeText(this,if(forceRefresh) "Refreshing available resources…" else "Loading saved resources…",Toast.LENGTH_SHORT).show()
  Thread{runCatching{JarvisMediaResourceCatalog.fetch(this,entry,forceRefresh)}.onSuccess{resources->runOnUiThread{
   if(isFinishing)return@runOnUiThread
   val saved=JarvisMediaResourceCatalog.selected(this,providerId,category).associateBy{it.id}
   val checked=resources.associate{it.id to saved.containsKey(it.id)}.toMutableMap()
   val search=EditText(this).apply{hint="Search name or ID";setSingleLine(true);setTextColor(ink);setHintTextColor(muted);setPadding(dp(14),dp(10),dp(14),dp(10))}
   val count=TextView(this).apply{setTextColor(muted);textSize=12f}
   val rows=LinearLayout(this).apply{orientation=1}
   val scroll=ScrollView(this).apply{isFillViewport=true;addView(rows)}
   var player:MediaPlayer?=null
   fun renderRows(query:String=""){
    rows.removeAllViews()
    val filtered=resources.filter{query.isBlank()||it.name.contains(query,true)||it.id.contains(query,true)||it.detail.contains(query,true)}
    count.text="${filtered.size} resources · ${checked.values.count{it}} selected"
    var visible=0
    fun appendBatch(){
     val next=(visible+30).coerceAtMost(filtered.size)
     filtered.subList(visible,next).forEach{resource->
     val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(4),dp(8),dp(4),dp(8))}
     val check=android.widget.CheckBox(this).apply{text=resource.name+"\n"+resource.id+(resource.detail.takeIf{it.isNotBlank()}?.let{" · "+it}.orEmpty());textSize=13f;setTextColor(ink);isChecked=checked[resource.id]==true;setOnCheckedChangeListener{_,value->checked[resource.id]=value;count.text="${filtered.size} resources · ${checked.values.count{it}} selected"}}
     row.addView(check,LinearLayout.LayoutParams(0,-2,1f))
     if(resource.imageUrl.startsWith("https://")){
      val thumbnail=ImageView(this).apply{adjustViewBounds=true;scaleType=ImageView.ScaleType.CENTER_CROP;contentDescription=resource.name+" preview";layoutParams=LinearLayout.LayoutParams(dp(76),dp(76)).apply{marginStart=dp(8)}}
      row.addView(thumbnail)
      Thread{runCatching{
       val connection=(java.net.URL(resource.imageUrl).openConnection() as java.net.HttpURLConnection).apply{connectTimeout=8000;readTimeout=10000}
       try{connection.inputStream.use{BitmapFactory.decodeStream(it)}}finally{connection.disconnect()}
      }.onSuccess{bitmap->runOnUiThread{if(!isFinishing)thumbnail.setImageBitmap(bitmap)}}}.start()
     }
     if(resource.videoUrl.startsWith("https://")){
      val video=TextView(this).apply{text="▶ Video";textSize=12f;setTextColor(0xFF2589FF.toInt());setPadding(dp(8),dp(8),dp(8),dp(8));isClickable=true}
      video.setOnClickListener{
       val playerView=VideoView(this)
       playerView.setVideoURI(android.net.Uri.parse(resource.videoUrl))
       playerView.setMediaController(MediaController(this).apply{setAnchorView(playerView)})
       AlertDialog.Builder(this).setTitle(resource.name+" preview").setView(playerView).setNegativeButton("Close"){_,_->playerView.stopPlayback()}.show().also{playerView.start()}
      }
      row.addView(video)
     }
     if(resource.previewUrl.startsWith("https://")){
      val preview=TextView(this).apply{text="▶ Preview";textSize=12f;setTextColor(0xFF2589FF.toInt());setPadding(dp(8),dp(8),dp(8),dp(8));isClickable=true}
      preview.setOnClickListener{
       runCatching{
        player?.release()
        player=MediaPlayer().apply{setDataSource(resource.previewUrl);setOnPreparedListener{it.start()};setOnErrorListener{mp,_,_->mp.release();if(player===mp)player=null;Toast.makeText(this@JarvisApiManagerActivity,"Preview audio unavailable.",Toast.LENGTH_SHORT).show();true};prepareAsync()}
       }.onFailure{Toast.makeText(this,"Could not play preview: ${it.message}",Toast.LENGTH_LONG).show()}
      }
      row.addView(preview)
     }
     rows.addView(row)
     if(resource.metadata.isNotBlank()){
      val details=TextView(this).apply{text="ⓘ Details";textSize=11f;setTextColor(0xFF2589FF.toInt());setPadding(dp(6),dp(8),dp(6),dp(8));isClickable=true}
      details.setOnClickListener{
       val detailText=TextView(this).apply{text=runCatching{org.json.JSONObject(resource.metadata).toString(2)}.getOrDefault(resource.metadata);setTextColor(ink);textSize=12f;setPadding(dp(12),dp(8),dp(12),dp(8))}
       val detailScroll=ScrollView(this).apply{addView(detailText)}
       AlertDialog.Builder(this).setTitle(resource.name+" · Details").setView(detailScroll).setPositiveButton("Close",null).show()
      }
      row.addView(details)
     }
     rows.addView(View(this).apply{setBackgroundColor(if(ChatWorkTheme.isDark(this@JarvisApiManagerActivity))0xFF30343B.toInt() else 0xFFE1E4E8.toInt())},LinearLayout.LayoutParams(-1,dp(1)))
    }
    visible=next
    }
    appendBatch()
    scroll.setOnScrollChangeListener{view:View,_,scrollY,_,_->
     val child=scroll.getChildAt(0)
     if(child!=null&&scrollY+scroll.height>=child.height-dp(160)&&visible<filtered.size)appendBatch()
    }
    if(filtered.isEmpty())rows.addView(TextView(this).apply{text="No matching resources";setTextColor(muted);setPadding(dp(16),dp(20),dp(16),dp(20))})
   }
   val content=LinearLayout(this).apply{orientation=1;setPadding(dp(16),dp(8),dp(16),dp(8));addView(search);addView(count);addView(scroll,LinearLayout.LayoutParams(-1,0,1f))}
   search.addTextChangedListener(object:android.text.TextWatcher{
    override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
    override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){renderRows(s?.toString().orEmpty())}
    override fun afterTextChanged(s:android.text.Editable?){}
   })
   renderRows()
   val dialog=AlertDialog.Builder(this).setTitle("Select resources to save").setView(content)
    .setPositiveButton("Save selected",null).setNegativeButton("Cancel",null).create()
   dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
    val chosen=resources.filter{checked[it.id]==true}
    JarvisMediaResourceCatalog.mergeFetched(this,providerId,category,chosen)
    if(chosen.isNotEmpty()&&JarvisMediaResourceCatalog.default(this,providerId,category)==null)JarvisMediaResourceCatalog.selectDefault(this,providerId,category,chosen.first().id)
    player?.release();player=null;dialog.dismiss()
    Toast.makeText(this,chosen.size.toString()+" resources saved.",Toast.LENGTH_LONG).show();render()
   }}
   dialog.setOnDismissListener{player?.release();player=null}
   dialog.show();dialog.window?.apply{setLayout(-1,-1);setBackgroundDrawable(android.graphics.drawable.ColorDrawable(bg));setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)}
  }}.onFailure{e->runOnUiThread{if(!isFinishing)AlertDialog.Builder(this).setTitle("Automatic Fetch failed").setMessage((e.message?: "Could not fetch resources.")+"\n\nFor ElevenLabs TTS, enable the voices_read permission for this API key. Other providers may require their resource-list/read permission. Check the key and network, then retry or add IDs manually.").setPositiveButton("Retry"){_,_->fetchAndChooseResources(category,providerId,true)}.setNeutralButton("Manual Add"){_,_->showManualResourceDialog(category,providerId)}.setNegativeButton("Close",null).show()}}}.start()
 }
 private fun showEditResourceDialog(category:JarvisMediaApiStore.Category,providerId:String,item:JarvisMediaResourceCatalog.Resource){
  val box=LinearLayout(this).apply{orientation=1;setPadding(dp(20),dp(8),dp(20),0)}
  val name=EditText(this).apply{hint="Resource name";setSingleLine(true);setText(item.name)}
  val id=EditText(this).apply{hint="Resource ID";setSingleLine(true);setText(item.id)}
  box.addView(name);box.addView(id)
  AlertDialog.Builder(this).setTitle("Edit Saved Resource").setView(box).setNegativeButton("Cancel",null).setPositiveButton("Save"){_,_->
   runCatching{
    val wasDefault=JarvisMediaResourceCatalog.default(this,providerId,category)?.id==item.id
    JarvisMediaResourceCatalog.remove(this,providerId,category,item.id)
    JarvisMediaResourceCatalog.addManual(this,providerId,category,id.text.toString(),name.text.toString())
    if(wasDefault)JarvisMediaResourceCatalog.selectDefault(this,providerId,category,id.text.toString().trim())
   }.onSuccess{render()}.onFailure{Toast.makeText(this,it.message?: "Could not edit resource.",Toast.LENGTH_LONG).show()}
  }.show()
 }
 private fun showManualResourceDialog(category:JarvisMediaApiStore.Category,providerId:String){
  val box=LinearLayout(this).apply{orientation=1;setPadding(dp(20),dp(8),dp(20),0)}
  val name=EditText(this).apply{hint=if(category==JarvisMediaApiStore.Category.TTS)"Voice name (optional, for one ID)" else if(category==JarvisMediaApiStore.Category.AVATAR)"Avatar name (optional, for one ID)" else "Model name (optional, for one ID)";setSingleLine(true)}
  val id=EditText(this).apply{hint="Paste multiple IDs · one per line or comma-separated";inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE;minLines=3;gravity=android.view.Gravity.TOP}
  box.addView(name);box.addView(id)
  AlertDialog.Builder(this).setTitle("Manual Add · Multiple IDs").setView(box).setNegativeButton("Cancel",null).setPositiveButton("Save"){_,_->
   runCatching{
    val ids=id.text.toString().split(Regex("[\\r\\n,;]+")).map{it.trim()}.filter{it.isNotBlank()}.distinct()
    require(ids.isNotEmpty()){"Enter at least one resource ID."}
    ids.forEach{resourceId->JarvisMediaResourceCatalog.addManual(this,providerId,category,resourceId,if(ids.size==1)name.text.toString() else "")}
    ids.size
   }.onSuccess{count->Toast.makeText(this,"Saved $count resource ID(s).",Toast.LENGTH_SHORT).show();render()}
    .onFailure{Toast.makeText(this,it.message?: "Could not save resource.",Toast.LENGTH_LONG).show()}
  }.show()
 }
 private fun moveFallbackRow(rows:List<String>,from:Int,delta:Int){
  val to=from+delta
  if(to !in rows.indices)return
  val reordered=rows.toMutableList()
  val moved=reordered.removeAt(from);reordered.add(to,moved)
  // The local model remains pinned last; provider order is persisted locally.
  if ("local" in reordered) {
   reordered.remove("local")
   reordered.add("local")
  }
  val localIndex=reordered.indexOf("local")
  if(localIndex>=0)JarvisApiStore.setLocalPriority(this,localIndex)
  val apiIds=reordered.filter{it.startsWith("api:")}.map{it.removePrefix("api:")}
  val byId=JarvisApiStore.entries(this).associateBy{it.id}
  JarvisApiStore.replaceAll(this,apiIds.mapNotNull{byId[it]})
  refreshList()
 }
 private fun applyReferenceStyle(parent:ViewGroup){
  val dark=(resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES
  val fill=if(dark)0xFFFF7043.toInt() else 0xFFE4572E.toInt()
  val disabledFill=if(dark)0xFF493027.toInt() else 0xFFF2D8D0.toInt()
  val onFill=if(dark)0xFFFFFFFF.toInt() else 0xFFFFFFFF.toInt()
  for(i in 0 until parent.childCount){
   val child=parent.getChildAt(i)
   if(child is Button){
    child.isAllCaps=false
    child.minHeight=dp(48)
    child.minWidth=0
    child.setPadding(dp(16),dp(10),dp(16),dp(10))
    val buttonFill=if(child.isEnabled)fill else disabledFill
    child.background=GradientDrawable().apply{setColor(buttonFill);cornerRadius=dp(14).toFloat()}
    child.backgroundTintList=null
    child.setTextColor(if(child.isEnabled)onFill else if(dark)0xFFB9A39C.toInt() else 0xFF80645C.toInt())
   }else if(child is ViewGroup)applyReferenceStyle(child)
  }
 }
 private fun showAddDialog(existingId:String?=null,modelValue:String?=null,endpointValue:String?=null){
  val providers=JarvisApiStore.catalog
  val qwenManager=QwenModelManager(this)
  // Every supported local model appears in the same Platform picker, even before download.
  // Selection is enabled only after the local inference smoke test passes.
  val localModels=qwenManager.models
  fun modelStateLabel(m:QwenModelManager.Model):String = when(qwenManager.snapshot(m).state){
   QwenModelManager.State.READY -> " · Ready"
   QwenModelManager.State.NEEDS_TEST -> " · Downloaded · Test required"
   QwenModelManager.State.RUNNING -> " · Downloading"
   QwenModelManager.State.PENDING -> " · Queued · Mobile data"
   QwenModelManager.State.PAUSED -> " · Paused · Mobile data"
   QwenModelManager.State.FAILED -> " · Download failed"
   else -> " · Not downloaded"
  }
  val labels=providers.map{it.label}+localModels.map{it.title+modelStateLabel(it)}
  val box=LinearLayout(this).apply{orientation=1;setPadding(dp(20),dp(8),dp(20),0)}
  val provider=Spinner(this).apply{
   adapter=ArrayAdapter(this@JarvisApiManagerActivity,android.R.layout.simple_spinner_dropdown_item,labels)
   val savedLocal=JarvisSettingsStore.selectedLocalQwenModel(this@JarvisApiManagerActivity)
   val localIndex=localModels.indexOfFirst{it.id==savedLocal}
   setSelection(if(existingId==null && localIndex>=0)providers.size+localIndex else providers.indexOfFirst{it.id==existingId}.coerceAtLeast(0))
   isEnabled=existingId==null
  }
  val model=EditText(this).apply{hint="Enter custom model ID";setSingleLine(true);setTextColor(ink);setHintTextColor(muted)}
  val modelPicker=Spinner(this)
  fun modelChoices(providerId:String):List<String> = when(providerId){
   "xai" -> listOf("grok-3-mini","grok-3","grok-4")
   "groq" -> listOf("openai/gpt-oss-20b","openai/gpt-oss-120b","llama-3.3-70b-versatile","llama-3.1-8b-instant","qwen/qwen3-32b")
   "gemini" -> listOf("gemini-2.5-flash","gemini-2.5-pro","gemini-2.0-flash")
   "openai" -> listOf("gpt-4o-mini","gpt-4.1-mini","gpt-4.1","o4-mini")
   "anthropic" -> listOf("claude-sonnet-4-5","claude-haiku-4-5","claude-opus-4-1")
   "cloudflare" -> listOf("@cf/zai-org/glm-4.7-flash","@cf/meta/llama-3.3-70b-instruct-fp8-fast","@cf/meta/llama-3.1-8b-instruct")
   "openrouter" -> listOf("openai/gpt-4o-mini","anthropic/claude-sonnet-4","google/gemini-2.5-flash")
   "deepseek" -> listOf("deepseek-chat","deepseek-reasoner")
   "mistral" -> listOf("mistral-small-latest","mistral-large-latest","codestral-latest")
   "together" -> listOf("meta-llama/Llama-3.3-70B-Instruct-Turbo","Qwen/Qwen3-235B-A22B-Instruct-2507")
   "fireworks" -> listOf("accounts/fireworks/models/llama-v3p3-70b-instruct")
   "cerebras" -> listOf("llama-3.3-70b","gpt-oss-120b")
   "sambanova" -> listOf("Meta-Llama-3.3-70B-Instruct")
   "perplexity" -> listOf("sonar","sonar-pro")
   "cohere" -> listOf("command-r7b-12-2024","command-r-plus")
   "vercel" -> listOf("openai/gpt-4o-mini","anthropic/claude-sonnet-4","google/gemini-2.5-flash")
   // The custom-compatible endpoint has no provider-owned catalogue. Keep its
   // configured default visible and let users enter any compatible model ID.
   "huggingface" -> listOf("deepseek-ai/DeepSeek-V4.1-Flash","meta-llama/Llama-3.3-70B-Instruct")
   "qwen" -> listOf("qwen3.8-flash","qwen3.8-max","qwen3.7-plus")
   "custom" -> listOf("model-name")
   // Keep every catalog provider selectable even if a future provider is added
   // before curated suggestions are available.
   else -> JarvisApiStore.catalog.firstOrNull { it.id == providerId }
    ?.let { listOf(it.model) }.orEmpty()
  }
  var activeModelChoices:List<String> = emptyList()
  fun applyModelChoices(choices:List<String>,selectedModel:String){
   activeModelChoices=choices
   val labels=choices+"Custom model ID…"
   modelPicker.adapter=ArrayAdapter(this@JarvisApiManagerActivity,android.R.layout.simple_spinner_dropdown_item,labels)
   val index=choices.indexOf(selectedModel)
   modelPicker.setSelection(if(index>=0)index else choices.size)
   model.setText(selectedModel)
  }
  fun updateModelChoices(providerId:String,selectedModel:String){
   applyModelChoices(modelChoices(providerId),selectedModel)
  }
  modelPicker.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
   override fun onNothingSelected(parent:android.widget.AdapterView<*>?){}
   override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:View?,position:Int,id:Long){
    val choices=activeModelChoices
    if(position in choices.indices) model.setText(choices[position])
    else if(position==choices.size && model.text.isNullOrBlank()) model.setText("")
   }
  }
  val endpoint=EditText(this).apply{hint="API endpoint (HTTPS)";setSingleLine(true);setTextColor(ink);setHintTextColor(muted)}
  val accountIdLabel=TextView(this).apply{text="Cloudflare Account ID";setTextColor(ink);textSize=14f}
  val accountId=EditText(this).apply{hint="Enter Cloudflare Account ID";setSingleLine(true);setTextColor(ink);setHintTextColor(muted);inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD}
  val key=EditText(this).apply{hint=if(existingId==null)"API token / key" else "New API token (leave blank to keep saved token)";setSingleLine(true);inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD;setTextColor(ink);setHintTextColor(muted)}
  val eye=Button(this).apply{text="Show API key";isAllCaps=false;setOnClickListener{val visible=key.inputType==(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD);key.inputType=if(visible)InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD;text=if(visible)"Hide API key" else "Show API key";key.setSelection(key.text.length)}}
  val refreshModels=Button(this).apply{text="↻  Refresh Models";isAllCaps=false}
  refreshModels.setOnClickListener{
   val p=providers.getOrNull(provider.selectedItemPosition) ?: return@setOnClickListener
   val savedKey=key.text?.toString().orEmpty().trim().ifBlank {
    JarvisApiStore.entries(this).firstOrNull{it.provider.id==p.id}?.apiKey.orEmpty()
   }
   val modelEndpoint=if(p.id=="cloudflare"){
    val id=accountId.text?.toString().orEmpty().trim()
    if(id.isBlank()){Toast.makeText(this,"Enter your Cloudflare Account ID first.",Toast.LENGTH_LONG).show();return@setOnClickListener}
    "https://api.cloudflare.com/client/v4/accounts/"+id+"/ai/v1/chat/completions"
   } else endpoint.text.toString().trim().ifBlank{p.endpoint}
   if(savedKey.isBlank()){Toast.makeText(this,"Enter the API key first.",Toast.LENGTH_LONG).show();return@setOnClickListener}
   val typed=model.text?.toString().orEmpty()
   refreshModels.isEnabled=false;refreshModels.text="Loading Models…"
   val requestedProviderId=p.id
   Thread{
    runCatching{JarvisApiStore.fetchModels(requestedProviderId,savedKey,modelEndpoint)}.onSuccess{models->
     runOnUiThread{
      if(!isFinishing){
       refreshModels.text="↻  Refresh Models"
       refreshModels.isEnabled=true
       // A slow response from the previous platform must never overwrite the
       // model list after the user has switched to another provider.
       val selectedProvider=providers.getOrNull(provider.selectedItemPosition)
       if(selectedProvider?.id==requestedProviderId){
        applyModelChoices(models,typed)
        Toast.makeText(this,models.size.toString()+" models loaded for "+p.label+".",Toast.LENGTH_SHORT).show()
       }
      }
     }
    }.onFailure{error->
     runOnUiThread{
      if(!isFinishing){
       refreshModels.text="↻  Refresh Models";refreshModels.isEnabled=true
       val selectedProvider=providers.getOrNull(provider.selectedItemPosition)
       if(selectedProvider?.id==requestedProviderId){
        Toast.makeText(this,error.message?: "Could not load models. Use Custom Model ID.",Toast.LENGTH_LONG).show()
       }
      }
     }
    }
   }.start()
  }
  val localHint=TextView(this).apply{textSize=12f;setTextColor(muted);setPadding(0,dp(6),0,dp(6))}
  val localDownload=Button(this).apply{text="＋ Download Models";isAllCaps=false;visibility=View.GONE}
  box.addView(TextView(this).apply{text="Platform";setTextColor(ink)});box.addView(provider)
  box.addView(TextView(this).apply{text="Select Model";setTextColor(ink);setPadding(0,dp(8),0,dp(2))})
  box.addView(modelPicker);box.addView(refreshModels);box.addView(model);box.addView(accountIdLabel);box.addView(accountId);box.addView(endpoint);box.addView(key)
  val apiHelp=addApiHelpLink(box,{providers.getOrNull(provider.selectedItemPosition)?.id.orEmpty()},{provider.selectedItemPosition<providers.size})
  box.addView(eye)
  box.addView(localHint);box.addView(localDownload)
  fun showMode(){
   val isLocal=provider.selectedItemPosition>=providers.size
   val isCloudflare=provider.selectedItemPosition<providers.size && providers[provider.selectedItemPosition].id=="cloudflare"
   listOf(model,modelPicker,key,eye).forEach{it.visibility=if(isLocal)View.GONE else View.VISIBLE}
   endpoint.visibility=if(isLocal||isCloudflare)View.GONE else View.VISIBLE
   apiHelp.visibility=if(!isLocal&&apiHelpUrl(providers.getOrNull(provider.selectedItemPosition)?.id.orEmpty())!=null)View.VISIBLE else View.GONE
   accountIdLabel.visibility=if(isCloudflare)View.VISIBLE else View.GONE
   accountId.visibility=if(isCloudflare)View.VISIBLE else View.GONE
   localHint.visibility=if(isLocal)View.VISIBLE else View.GONE
   val chosen=localModels.getOrNull(provider.selectedItemPosition-providers.size)
   val state=chosen?.let{qwenManager.snapshot(it).state}
   localDownload.visibility=if(chosen!=null && state!=QwenModelManager.State.READY)View.VISIBLE else View.GONE
   localDownload.text=when(state){
    QwenModelManager.State.NOT_DOWNLOADED,QwenModelManager.State.FAILED -> "Download using Mobile Data"
    QwenModelManager.State.NEEDS_TEST -> "Open Downloads · Test Model"
    QwenModelManager.State.RUNNING,QwenModelManager.State.PENDING,QwenModelManager.State.PAUSED -> "View Download Progress"
    else -> "Download using Mobile Data"
   }
   localHint.text=when(state){
    QwenModelManager.State.READY -> chosen!!.title+" · Tested and ready · Runs locally/offline · No API key needed."
    QwenModelManager.State.NEEDS_TEST -> chosen!!.title+" downloaded. Run Test Model in Downloads before selecting it."
    QwenModelManager.State.RUNNING,QwenModelManager.State.PENDING,QwenModelManager.State.PAUSED -> chosen!!.title+" is downloading/queued. Downloads use mobile data only."
    else -> (chosen?.title?: "Choose a local model")+" · Download on mobile data, then run Test Model. Experimental Gemma needs sufficient free RAM and storage."
   }
  }
  fun updateDefaults(){val p=providers[provider.selectedItemPosition.coerceIn(0,providers.lastIndex)];updateModelChoices(p.id,p.model);if(endpoint.text.isNullOrBlank()||endpointValue==null)endpoint.setText(p.endpoint)}
  localDownload.setOnClickListener{
   val chosen=localModels.getOrNull(provider.selectedItemPosition-providers.size) ?: return@setOnClickListener
   when(qwenManager.snapshot(chosen).state){
    QwenModelManager.State.NOT_DOWNLOADED,QwenModelManager.State.FAILED -> runCatching{qwenManager.startDownload(chosen)}.onSuccess{
     Toast.makeText(this,chosen.title+" download queued using mobile data only.",Toast.LENGTH_LONG).show()
     startActivity(Intent(this,SpeechDownloadsActivity::class.java))
    }.onFailure{Toast.makeText(this,it.message?: "Could not start mobile-data download.",Toast.LENGTH_LONG).show()}
    else -> startActivity(Intent(this,SpeechDownloadsActivity::class.java))
   }
  }
  provider.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
   override fun onNothingSelected(parent:android.widget.AdapterView<*>?){}
   override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:View?,position:Int,id:Long){if(position<providers.size&&existingId==null)updateDefaults();apiHelp.visibility=if(position<providers.size&&apiHelpUrl(providers.getOrNull(position)?.id.orEmpty())!=null)View.VISIBLE else View.GONE;showMode()}
  }
  val initial=providers.firstOrNull{it.id==existingId}?:providers.first()
  updateModelChoices(initial.id,modelValue?:initial.model);endpoint.setText(endpointValue?:initial.endpoint)
  if(existingId=="cloudflare"){
   val savedAccount=endpointValue.orEmpty().substringAfter("/accounts/","").substringBefore("/").takeIf{it.isNotBlank()&&it!="YOUR_ACCOUNT_ID"}.orEmpty()
   accountId.setText(savedAccount)
  }
  showMode()
  val fullPage=ScrollView(this).apply{isFillViewport=true;addView(box)}
  val dialog=AlertDialog.Builder(this).setTitle(if(existingId==null)"Add API / Select local AI" else "Edit AI API").setView(fullPage).setNegativeButton("Cancel",null).setPositiveButton("Test & Save",null).create()
  dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
   if(provider.selectedItemPosition>=providers.size){
    val chosen=localModels.getOrNull(provider.selectedItemPosition-providers.size)
    if(chosen==null){Toast.makeText(this,"Choose a local model from Platform.",Toast.LENGTH_LONG).show();return@setOnClickListener}
    if(qwenManager.snapshot(chosen).state!=QwenModelManager.State.READY){
     Toast.makeText(this,"Download and pass Test Model first. Selection is enabled only after a successful local test.",Toast.LENGTH_LONG).show()
     return@setOnClickListener
    }
    JarvisSettingsStore.setSelectedLocalQwenModel(this,chosen.id)
    if(!getSharedPreferences("chatwork_jarvis_api_manager",MODE_PRIVATE).contains("local_fallback_priority"))JarvisApiStore.setLocalPriority(this,JarvisApiStore.entries(this).size)
    dialog.dismiss();refreshList()
    Toast.makeText(this,chosen.title+" selected for local JARVIS. No API key needed.",Toast.LENGTH_LONG).show()
    return@setOnClickListener
   }
   val p=providers[provider.selectedItemPosition]
   val resolvedEndpoint=if(p.id=="cloudflare"){
    val id=accountId.text?.toString().orEmpty().trim()
    if(id.isBlank()){Toast.makeText(this,"Enter your Cloudflare Account ID.",Toast.LENGTH_LONG).show();return@setOnClickListener}
    "https://api.cloudflare.com/client/v4/accounts/"+id+"/ai/v1/chat/completions"
   } else endpoint.text.toString().trim()
   val secret=key.text?.toString().orEmpty().trim().ifBlank { JarvisApiStore.entries(this).firstOrNull{it.provider.id==p.id}?.apiKey.orEmpty() }

   if(secret.isBlank()){Toast.makeText(this,"Enter the API key first.",Toast.LENGTH_LONG).show();return@setOnClickListener}
   val saveButton=dialog.getButton(AlertDialog.BUTTON_POSITIVE)
   saveButton.isEnabled=false;saveButton.text="Testing API…"
   Thread { runCatching {
    val result=JarvisApiStore.testConnection(this@JarvisApiManagerActivity,p.id,secret,model.text.toString(),resolvedEndpoint)
    JarvisApiStore.save(this,p.id,secret,model.text.toString(),resolvedEndpoint)
    result
   }.onSuccess { result ->
    runOnUiThread{dialog.dismiss();refreshList();Toast.makeText(this,result+" · Saved securely.",Toast.LENGTH_LONG).show()}
   }.onFailure{e->runOnUiThread{saveButton.isEnabled=true;saveButton.text="Test & Save";Toast.makeText(this,e.message?:"API test failed. Nothing was saved.",Toast.LENGTH_LONG).show()}}
   }.start()
  }}
  dialog.show()
  dialog.window?.setLayout(-1,-1)
 }
}
