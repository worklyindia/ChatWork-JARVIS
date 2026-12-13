package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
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
import android.graphics.drawable.GradientDrawable

/** Category-wise API manager for speech recognition, speech synthesis and live avatars. */
class JarvisMediaApiManagerActivity:Activity() {
 private var category=JarvisMediaApiStore.Category.STT
 private lateinit var content:LinearLayout
 private val dark get()=ChatWorkTheme.isDark(this)
 private val ink get()=if(dark)0xFFECEEF2.toInt() else 0xFF171816.toInt()
 private val muted get()=if(dark)0xFF9BA3AF.toInt() else 0xFF62666D.toInt()
 private val surface get()=if(dark)0xFF171A1F.toInt() else 0xFFFFFFFF.toInt()
 private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);category=JarvisMediaApiStore.Category.values().firstOrNull{it.id==intent.getStringExtra("category")}?:JarvisMediaApiStore.Category.STT;ChatWorkTheme.applyWindow(this);render()}
 private fun render(){
  val root=LinearLayout(this).apply{orientation=1;setBackgroundColor(if(dark)0xFF0E1013.toInt() else 0xFFF2F2EF.toInt())}
  val head=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(dp(14),dp(8),dp(16),dp(8))}
  head.addView(TextView(this).apply{text="‹";textSize=32f;gravity=Gravity.CENTER;setTextColor(ink);setOnClickListener{finish()}},LinearLayout.LayoutParams(dp(44),dp(48)))
  head.addView(TextView(this).apply{text="Speech & Avatar APIs";textSize=19f;setTextColor(ink);typeface=android.graphics.Typeface.DEFAULT_BOLD},LinearLayout.LayoutParams(0,dp(48),1f))
  head.addView(Button(this).apply{text="＋ Add";isAllCaps=false;minWidth=dp(76);setOnClickListener{showAddDialog()}},LinearLayout.LayoutParams(-2,dp(40)))
  root.addView(head)
  val tabs=LinearLayout(this).apply{orientation=0;setPadding(dp(10),dp(4),dp(10),dp(8))}
  JarvisMediaApiStore.Category.values().forEach{item->tabs.addView(Button(this).apply{text=when(item){JarvisMediaApiStore.Category.STT->"STT";JarvisMediaApiStore.Category.TTS->"TTS";else->"☺︎ AVATAR"};isAllCaps=false;setOnClickListener{category=item;renderContent()}},LinearLayout.LayoutParams(0,dp(44),1f).apply{marginEnd=dp(5)})}
  root.addView(tabs)
  val scroll=ScrollView(this);content=LinearLayout(this).apply{orientation=1;setPadding(dp(16),dp(8),dp(16),dp(24))};scroll.addView(content);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
  setContentView(root);renderContent()
 }
 private fun renderContent(){
  content.removeAllViews()
  val entries=JarvisMediaApiStore.entries(this,category)
  content.addView(TextView(this).apply{text=category.title;textSize=19f;setTextColor(ink);typeface=android.graphics.Typeface.DEFAULT_BOLD})
  content.addView(TextView(this).apply{text=when(category){
   JarvisMediaApiStore.Category.STT->"Add an API key to verify a real transcription request and automatically fetch supported speech models."
   JarvisMediaApiStore.Category.TTS->"Add an API key to generate a real test audio response and automatically fetch supported voices/models."
   JarvisMediaApiStore.Category.AVATAR->"Add an API key to verify access and automatically fetch available avatars. Live video session is checked when you start a call."
  };textSize=13f;setTextColor(muted);setPadding(0,dp(6),0,dp(12))})

  val selected=JarvisMediaApiStore.selected(this,category)
  if(entries.isEmpty())content.addView(TextView(this).apply{text="No saved "+category.id.uppercase()+" API yet.";textSize=14f;setTextColor(muted);setPadding(0,dp(20),0,dp(20))})
  entries.forEachIndexed{index,entry->
   val card=LinearLayout(this).apply{orientation=1;setPadding(dp(14),dp(14),dp(14),dp(14));background=GradientDrawable().apply{setColor(surface);setStroke(dp(1),if(dark)0xFF303640.toInt() else 0xFFE1E4E8.toInt());cornerRadius=dp(16).toFloat()}}
   card.addView(TextView(this).apply{text=entry.provider.label+(if(selected?.id==entry.id)"  ·  SELECTED" else "");textSize=16f;setTextColor(ink);typeface=android.graphics.Typeface.DEFAULT_BOLD})
   card.addView(TextView(this).apply{text="API key: ••••••••••••\\n"+entry.endpoint;textSize=12f;setTextColor(muted);setPadding(0,dp(6),0,dp(10))})
   val resources=JarvisMediaResourceCatalog.selected(this,entry.provider.id,category)
   card.addView(TextView(this).apply{text=JarvisMediaResourceCatalog.modeLabel(entry.provider.id);textSize=11f;setTextColor(muted);setPadding(0,dp(4),0,dp(2))})
   card.addView(TextView(this).apply{text=if(resources.isEmpty())"No voice/model/avatar IDs saved yet" else "Available resources";textSize=13f;setTextColor(muted);setPadding(0,dp(2),0,dp(6))})
   card.addView(TextView(this).apply{
    text="＋ Manual Add · Multiple IDs";textSize=12f;gravity=Gravity.END
    setTextColor(0xFF2589FF.toInt());setPadding(0,dp(2),0,dp(6));isClickable=true
    setOnClickListener{showManualResourceDialog(entry)}
   })
   resources.forEach{resource->
    val row=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
    row.addView(TextView(this@JarvisMediaApiManagerActivity).apply{text=resource.name+" · "+resource.id+(if(JarvisMediaResourceCatalog.default(this@JarvisMediaApiManagerActivity,entry.provider.id,category)?.id==resource.id)"  ✓" else "");textSize=13f;setTextColor(ink)},LinearLayout.LayoutParams(0,dp(40),1f))
    row.addView(Button(this@JarvisMediaApiManagerActivity).apply{text="Use";isAllCaps=false;setOnClickListener{JarvisMediaResourceCatalog.selectDefault(this@JarvisMediaApiManagerActivity,entry.provider.id,category,resource.id);JarvisMediaApiStore.select(this@JarvisMediaApiManagerActivity,category,entry.id);renderContent()}},LinearLayout.LayoutParams(dp(64),dp(38)))
    row.addView(Button(this@JarvisMediaApiManagerActivity).apply{text="×";isAllCaps=false;setOnClickListener{JarvisMediaResourceCatalog.remove(this@JarvisMediaApiManagerActivity,entry.provider.id,category,resource.id);renderContent()}},LinearLayout.LayoutParams(dp(44),dp(38)))
    card.addView(row)
   }
   card.isClickable=true
   card.isFocusable=true
   card.setOnClickListener{
    JarvisMediaApiStore.select(this@JarvisMediaApiManagerActivity,category,entry.id)
    renderContent()
   }
   val actions=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER}
   fun iconAction(glyph:String,description:String,enabled:Boolean=true,run:()->Unit){
    val v=TextView(this@JarvisMediaApiManagerActivity).apply{
     text=glyph;textSize=19f;gravity=Gravity.CENTER;setTextColor(ink)
     contentDescription=description;isEnabled=enabled;alpha=if(enabled)1f else 0.35f
     minHeight=dp(44);minWidth=dp(44)
     background=GradientDrawable().apply{
      setColor(surface)
      setStroke(dp(1),if(dark)0xFF343A43.toInt() else 0xFFE3E3DE.toInt())
      shape=GradientDrawable.OVAL
     }
     setOnClickListener{if(enabled)run()}
    }
    actions.addView(v,LinearLayout.LayoutParams(0,dp(44),1f))
   }
   iconAction("↑","Move API up",index>0){JarvisMediaApiStore.move(this@JarvisMediaApiManagerActivity,category,entry.id,-1);renderContent()}
   iconAction("↓","Move API down",index<entries.lastIndex){JarvisMediaApiStore.move(this@JarvisMediaApiManagerActivity,category,entry.id,1);renderContent()}
   iconAction("✎","Edit API"){showAddDialog(entry.provider.id,entry.endpoint)}
   iconAction("×","Remove API"){AlertDialog.Builder(this@JarvisMediaApiManagerActivity).setTitle("Remove "+entry.provider.label+"?").setNegativeButton("Cancel",null).setPositiveButton("Remove"){_,_->JarvisMediaApiStore.remove(this@JarvisMediaApiManagerActivity,entry.id);renderContent()}.show()}
   card.addView(actions);content.addView(card,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(10)})
  }
  content.addView(TextView(this).apply{text="Free-plan note: free quotas can change and may be one-time signup credits, not a monthly reset. Check the provider dashboard before use.";textSize=12f;setTextColor(muted);setPadding(0,dp(14),0,0)})
 }
 private fun showManualResourceDialog(entry:JarvisMediaApiStore.Entry){
  data class ManualRow(val name:EditText,val id:EditText,val container:LinearLayout)
  val box=LinearLayout(this).apply{orientation=1;setPadding(dp(20),dp(8),dp(20),0)}
  val rows=mutableListOf<ManualRow>()
  val guide=JarvisMediaProviderGuide.forProvider(entry.provider.id)
  box.addView(TextView(this).apply{
   text=guide.resourceLabel+"\\n"+guide.resourceWhere+"\\nExample: "+guide.examples+"\\n"+guide.extra
   textSize=12f;setTextColor(muted);setPadding(0,dp(4),0,dp(12))
  })
  val scroll=ScrollView(this).apply{isFillViewport=false}
  val rowList=LinearLayout(this).apply{orientation=1}
  scroll.addView(rowList)
  box.addView(scroll,LinearLayout.LayoutParams(-1,dp(420)))
  fun makeRow():ManualRow{
   val card=LinearLayout(this).apply{
    orientation=1
    setPadding(dp(12),dp(10),dp(12),dp(10))
    background=GradientDrawable().apply{
     setColor(surface)
     setStroke(dp(1),if(dark)0xFF303640.toInt() else 0xFFE1E4E8.toInt())
     cornerRadius=dp(12).toFloat()
    }
   }
   val name=EditText(this).apply{
    hint="Display name (optional)"
    setSingleLine(true)
    setTextColor(ink)
    setHintTextColor(muted)
   }
   val id=EditText(this).apply{
    hint=guide.resourceLabel+" · paste exact ID"
    setSingleLine(true)
    setTextColor(ink)
    setHintTextColor(muted)
   }
   card.addView(name,LinearLayout.LayoutParams(-1,dp(54)))
   card.addView(id,LinearLayout.LayoutParams(-1,dp(54)))
   rowList.addView(card,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(10)})
   return ManualRow(name,id,card)
  }
  fun renderRows(){
   rows.forEachIndexed{index,row->
    val card=row.container
    // Rebuild only the action area so every earlier row has a full-width Delete,
    // while the final row keeps Add and Delete side by side.
    if(card.childCount>2)card.removeViewAt(2)
    val actions=LinearLayout(this).apply{
     orientation=0
     gravity=Gravity.CENTER
    }
    if(index==rows.lastIndex && rows.size==1){
     actions.addView(Button(this).apply{
      text="＋ Add"
      isAllCaps=false
      setOnClickListener{
       rows.add(makeRow())
       renderRows()
       scroll.post{scroll.fullScroll(View.FOCUS_DOWN)}
      }
     },LinearLayout.LayoutParams(-1,dp(46)))
    }else if(index==rows.lastIndex){
     actions.addView(Button(this).apply{
      text="＋ Add"
      isAllCaps=false
      setOnClickListener{
       rows.add(makeRow())
       renderRows()
       scroll.post{scroll.fullScroll(View.FOCUS_DOWN)}
      }
     },LinearLayout.LayoutParams(0,dp(46),1f).apply{marginEnd=dp(6)})
     actions.addView(Button(this).apply{
      text="Delete"
      isAllCaps=false
      setOnClickListener{
       rowList.removeView(row.container)
       rows.removeAt(index)
       renderRows()
      }
     },LinearLayout.LayoutParams(0,dp(46),1f))
    }else{
     actions.addView(Button(this).apply{
      text="Delete"
      isAllCaps=false
      setOnClickListener{
       rowList.removeView(row.container)
       rows.removeAt(index)
       renderRows()
      }
     },LinearLayout.LayoutParams(-1,dp(44)))
    }
    card.addView(actions)
   }
  }
  rows.add(makeRow())
  renderRows()
  AlertDialog.Builder(this).setTitle("Resource selection").setView(box)
   .setNegativeButton("Cancel",null).setPositiveButton("Test & Save",null).create().also{dialog->
    dialog.setOnShowListener{
     dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
      val values=rows.map{it.name.text.toString().trim() to it.id.text.toString().trim()}
       .filter{it.second.isNotBlank()}
      if(values.isEmpty()){
       Toast.makeText(this,"Enter at least one Model ID.",Toast.LENGTH_LONG).show()
       return@setOnClickListener
      }
      runCatching{
       values.forEach{(name,id)->JarvisMediaResourceCatalog.addManual(this,entry.provider.id,category,id,name)}
       values.size
      }.onSuccess{count->
       dialog.dismiss()
       renderContent()
       Toast.makeText(this,"Saved $count resource(s).",Toast.LENGTH_SHORT).show()
      }.onFailure{error->
       Toast.makeText(this,error.message?: "Could not save resources.",Toast.LENGTH_LONG).show()
      }
     }
    }
    dialog.show()
   }
 }
 private fun refreshResources(entry:JarvisMediaApiStore.Entry){
  Toast.makeText(this,"Fetching available resources…",Toast.LENGTH_SHORT).show()
  Thread{runCatching{JarvisMediaResourceCatalog.fetch(entry)}.onSuccess{items->
   JarvisMediaResourceCatalog.mergeFetched(this,entry.provider.id,category,items)
   runOnUiThread{renderContent();Toast.makeText(this,"Fetched "+items.size+" resources. Manual IDs preserved.",Toast.LENGTH_LONG).show()}
  }.onFailure{e->runOnUiThread{AlertDialog.Builder(this).setTitle("Automatic Fetch unavailable").setMessage((e.message?: "Fetch failed.")+"\\nYou can still add any number of IDs manually.").setPositiveButton("Manual Add"){_,_->showManualResourceDialog(entry)}.setNegativeButton("Close",null).show()}}}.start()
 }
 private fun showAddDialog(existingId:String?=null,endpointValue:String?=null){
  val providers=JarvisMediaApiStore.providers.filter{it.category==category}
  val existing=providers.firstOrNull{it.id==existingId}
  val box=LinearLayout(this).apply{orientation=1;setPadding(dp(20),dp(8),dp(20),0)}
  val platform=Spinner(this).apply{adapter=ArrayAdapter(this@JarvisMediaApiManagerActivity,android.R.layout.simple_spinner_dropdown_item,providers.map{it.label});isEnabled=existing==null;if(existing!=null)setSelection(providers.indexOf(existing))}
  val endpoint=EditText(this).apply{hint="API base URL (HTTPS)";setSingleLine(true);setTextColor(ink);setHintTextColor(muted);setText(endpointValue?:existing?.endpoint?:providers.first().endpoint);inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI}
  val guideText=TextView(this).apply{
   textSize=12f;setTextColor(muted);setPadding(0,dp(8),0,dp(8))
  }
  fun updateGuide(){
   val selectedProvider=providers.getOrNull(platform.selectedItemPosition)?:providers.first()
   val guide=JarvisMediaProviderGuide.forProvider(selectedProvider.id)
   guideText.text="API KEY\\n"+guide.apiKeyWhere+"\\n\\n"+guide.resourceLabel+"\\n"+guide.resourceWhere+"\\nExamples: "+guide.examples+"\\n\\nResource discovery: "+guide.automatic+"\\n"+guide.extra+"\\n\\nNo common User ID is required unless this provider explicitly asks for one."
  }
  updateGuide()
  platform.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
   override fun onNothingSelected(parent:android.widget.AdapterView<*>?){}
   override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:View?,position:Int,id:Long){
    if(existing==null){val selected=providers.getOrNull(position)?:return;endpoint.setText(selected.endpoint)}
    updateGuide()
   }
  }
  val key=EditText(this).apply{hint=if(existing==null)"Paste provider API key / token" else "New API key (blank keeps current)";setSingleLine(true);setTextColor(ink);setHintTextColor(muted);inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD}
  box.addView(TextView(this).apply{text="Platform";setTextColor(ink)});box.addView(platform);box.addView(guideText);box.addView(TextView(this).apply{text="API base URL";setTextColor(ink);setPadding(0,dp(8),0,0)});box.addView(endpoint);box.addView(TextView(this).apply{text="API key";setTextColor(ink);setPadding(0,dp(8),0,0)});box.addView(key)
  val dialog=AlertDialog.Builder(this).setTitle(if(existing==null)"Add API" else "Edit API").setView(box).setNegativeButton("Cancel",null).setPositiveButton(if(existing==null)"Add API" else "Update API",null).create()
  dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
   val p=providers.getOrNull(platform.selectedItemPosition)?:return@setOnClickListener
   val secret=key.text.toString().trim().ifBlank{JarvisMediaApiStore.entries(this,category).firstOrNull{it.provider.id==p.id}?.apiKey.orEmpty()}
   if(secret.isBlank()){Toast.makeText(this,"Enter the API key first.",Toast.LENGTH_LONG).show();return@setOnClickListener}
   val button=dialog.getButton(AlertDialog.BUTTON_POSITIVE)
   val originalLabel=if(existing==null)"Add API" else "Update API"
   button.isEnabled=false;button.text="Verifying & fetching…"
   val base=endpoint.text.toString().trim()
   Thread{
    runCatching{
     val message=JarvisMediaApiStore.test(this@JarvisMediaApiManagerActivity,p.id,secret,base)
     val pending=JarvisMediaApiStore.Entry(p.id,p,secret,base.trimEnd('/'))
     val fetched=runCatching{JarvisMediaResourceCatalog.fetch(pending)}
     val resources=fetched.getOrDefault(emptyList())
     if(resources.isNotEmpty()){
      JarvisMediaResourceCatalog.mergeFetched(this,p.id,category,resources)
      if(JarvisMediaResourceCatalog.default(this,p.id,category)==null)JarvisMediaResourceCatalog.selectDefault(this,p.id,category,resources.firstOrNull()?.id)
     }
     JarvisMediaApiStore.save(this,p.id,secret,base)
     JarvisMediaApiStore.select(this,category,p.id)
     message+" · "+resources.size+" resources fetched"+(fetched.exceptionOrNull()?.message?.let{" · Manual Add available: "+it}?: "")
    }.onSuccess{message->runOnUiThread{if(!isFinishing){dialog.dismiss();renderContent();Toast.makeText(this,message+" · Saved securely on this phone.",Toast.LENGTH_LONG).show()}}}
     .onFailure{error->runOnUiThread{button.isEnabled=true;button.text=originalLabel;Toast.makeText(this,error.message?: "API verification or automatic fetch failed. Nothing was saved.",Toast.LENGTH_LONG).show()}}
   }.start()
  }}
  dialog.show()
 }
}