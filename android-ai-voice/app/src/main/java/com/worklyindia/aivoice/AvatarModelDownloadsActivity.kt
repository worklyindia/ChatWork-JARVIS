package com.worklyindia.aivoice

import android.app.Activity
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.net.URL

/** One-at-a-time offline Duix avatar model picker based on PocketCompanion's public catalog. */
class AvatarModelDownloadsActivity : Activity() {
    private data class Avatar(val id:String,val name:String,val sizeMb:Int,val modelUrl:String)
    private val avatars = listOf(
        Avatar("yiyao","Yi Yao",271,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194263441/yiyao_20240418.zip"),
        Avatar("sophie","Sophie",45,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719193425133/sufei_20240409.zip"),
        Avatar("murongxiao","Mu Rong Xiao",397,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719193516102/murongxiao_20240410.zip"),
        Avatar("coldflame","Cold Flame",149,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719193451931/lengyan_20240407.zip"),
        Avatar("amelia","Amelia",408,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719193625986/amelia_20240411.zip"),
        Avatar("zhaoya","Zhao Ya",111,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194234727/zhaoya_20240411.zip"),
        Avatar("xinyan","Xin Yan",401,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194373660/xinyan_20240411.zip"),
        Avatar("xiaoxuan","Xiao Xuan",356,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194313414/xiaoxuan_20240418.zip"),
        Avatar("siyao","Si Yao",410,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194450521/siyao_20240418.zip"),
        Avatar("shiya","Shi Ya",61,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194516880/shiya_20240409.zip"),
        Avatar("dearsister","Dear Sister",58,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194007931/bendi1_0329.zip")
    )
    private val prefs by lazy { getSharedPreferences("chatwork_avatar_models", MODE_PRIVATE) }
    private val manager by lazy { getSystemService(DOWNLOAD_SERVICE) as DownloadManager }
    private val handler=Handler(Looper.getMainLooper())
    private val dark get()=(resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES
    private val bg get()=if(dark) 0xFF101318.toInt() else 0xFFF4F5F7.toInt()
    private val surface get()=if(dark) 0xFF1B2028.toInt() else 0xFFFFFFFF.toInt()
    private val ink get()=if(dark) 0xFFE9EDF3.toInt() else 0xFF18202B.toInt()
    private val muted get()=if(dark) 0xFF9AA6B5.toInt() else 0xFF667085.toInt()
    private var downloadId= -1L
    private var downloadReceiverRegistered=false
    private val downloadReceiver=object:BroadcastReceiver(){
        override fun onReceive(context:Context?,intent:android.content.Intent?){
            if(intent?.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID,-2L)==downloadId) finishDownload()
        }
    }
    private val poll=object:Runnable{
        override fun run(){ refreshCards(); if(downloadId!=-1L && queryStatus(downloadId)==DownloadManager.STATUS_RUNNING) handler.postDelayed(this,900L) }
    }
    private val buttons=mutableMapOf<String,Button>()
    private val states=mutableMapOf<String,TextView>()
    private val bars=mutableMapOf<String,ProgressBar>()

    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        window.statusBarColor=bg;window.navigationBarColor=bg
        if(android.os.Build.VERSION.SDK_INT>=23){ @Suppress("DEPRECATION") window.decorView.systemUiVisibility=if(dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR }
        downloadId=prefs.getLong("download_id",-1L)
        buildUi();registerDownloadReceiver();if(prefs.getString("pending_id","").orEmpty().isNotBlank() && queryStatus(downloadId)==DownloadManager.STATUS_SUCCESSFUL)finishDownload();refreshCards();handler.post(poll)
    }
    private fun buildUi(){
        val root=LinearLayout(this).apply{orientation=1;setBackgroundColor(bg)}
        val header=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(dp(14),dp(8),dp(14),dp(8))}
        header.addView(TextView(this).apply{text="‹";textSize=34f;gravity=Gravity.CENTER;setTextColor(ink);setOnClickListener{finish()}},LinearLayout.LayoutParams(dp(42),dp(48)))
        header.addView(TextView(this).apply{text="Choose Your AI Avatar";textSize=19f;setTypeface(typeface,android.graphics.Typeface.BOLD);setTextColor(ink)})
        root.addView(header)
        val scroll=ScrollView(this).apply{isVerticalScrollBarEnabled=false}
        val list=LinearLayout(this).apply{orientation=1;setPadding(dp(14),dp(10),dp(14),dp(28))}
        scroll.addView(list);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        list.addView(label("POCKETCOMPANION · 11 HUMAN AVATARS",17,ink,true))
        list.addView(label("Preview the faces and download only ONE avatar. Each model is downloaded separately; the other 10 are not downloaded.",13,muted,false))
        list.addView(label("Compatibility: this phone has 6 GB RAM. PocketCompanion lists 8 GB minimum and 12 GB recommended, so smooth real-time rendering is not guaranteed.",13,if(dark)0xFFFFC66D.toInt() else 0xFF9A5A00.toInt(),false))
        list.addView(label("Note: this adds the avatar catalog, single-model download and saved selection. The Duix rendering engine must still be connected before the selected face can appear in AI Chat.",12,muted,false))
        avatars.forEach{addAvatarCard(list,it)}
        list.addView(label("Duix Community License applies. Check its terms before commercial distribution.",11,muted,false))
        setContentView(root)
    }
    private fun addAvatarCard(parent:LinearLayout,a:Avatar){
        val card=LinearLayout(this).apply{
            orientation=1;setPadding(dp(13),dp(12),dp(13),dp(12))
            background=android.graphics.drawable.GradientDrawable().apply{setColor(surface);cornerRadius=dp(18).toFloat();setStroke(dp(1),if(dark)0xFF303B49.toInt() else 0xFFE0E5EC.toInt())}
            elevation=dp(1).toFloat()
        }
        val row=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        val preview=ImageView(this).apply{scaleType=ImageView.ScaleType.CENTER_CROP;background=android.graphics.drawable.GradientDrawable().apply{setColor(if(dark)0xFF28313D.toInt() else 0xFFE9EDF2.toInt());cornerRadius=dp(12).toFloat()}}
        row.addView(preview,LinearLayout.LayoutParams(dp(88),dp(104)))
        val info=LinearLayout(this).apply{orientation=1;setPadding(dp(12),0,0,0)}
        info.addView(label(a.name,17,ink,true));info.addView(label(a.sizeMb.toString()+" MB · Offline avatar model",13,muted,false))
        val state=label("",12,muted,false);states[a.id]=state;info.addView(state)
        val progress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{max=100;visibility=View.GONE}
        bars[a.id]=progress;info.addView(progress,LinearLayout.LayoutParams(-1,dp(5)))
        row.addView(info,LinearLayout.LayoutParams(0,-2,1f));card.addView(row)
        val actions=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        val action=Button(this).apply{isAllCaps=false;minHeight=dp(44)}
        buttons[a.id]=action
        actions.addView(action,LinearLayout.LayoutParams(0,dp(48),1f))
        val delete=Button(this).apply{isAllCaps=false;minHeight=dp(44);text="Delete";visibility=View.GONE}
        delete.setOnClickListener{confirmDeleteAvatar(a)}
        actions.addView(delete,LinearLayout.LayoutParams(dp(104),dp(48)).apply{leftMargin=dp(8)})
        card.addView(actions)
        action.setOnClickListener{onAvatarAction(a)}
        action.tag=delete
        parent.addView(card,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(12)})
        Thread{
            runCatching{URL("https://raw.githubusercontent.com/SolvAI/PocketCompanion/main/app/src/main/assets/avatars/"+a.id+".jpg").openStream().use{BitmapFactory.decodeStream(it)}}
                .getOrNull()?.let{bitmap->runOnUiThread{preview.setImageBitmap(bitmap)}}
        }.start()
    }
    private fun avatarFile(id:String)=File(getExternalFilesDir("avatar_models"),id+".zip")
    private fun isAvatarDownloaded(id:String):Boolean {
        val file=avatarFile(id)
        return file.isFile && file.length() > 10_000L
    }
    private fun onAvatarAction(a:Avatar){
        val installed=prefs.getString("downloaded_id","")
        val active=prefs.getString("active_id","")
        if(isAvatarDownloaded(a.id)) prefs.edit().putString("downloaded_id",a.id).apply()
        if(isAvatarDownloaded(a.id) || installed==a.id){
            if(active==a.id){prefs.edit().putString("active_id","").apply();refreshCards();Toast.makeText(this,"Avatar turned off. Video Call will use the no-avatar layout.",Toast.LENGTH_SHORT).show();return}
            prefs.edit().putString("active_id",a.id).apply();refreshCards()
            Toast.makeText(this,a.name+" activated for Video Call.",Toast.LENGTH_LONG).show();return
        }
        val previous=avatars.firstOrNull{it.id==installed}
        val prompt=if(previous!=null)"Only one avatar is kept. Downloading "+a.name+" will replace "+previous.name+"." else "Download only "+a.name+" ("+a.sizeMb+" MB)? The other 10 avatars will not be downloaded."
        android.app.AlertDialog.Builder(this).setTitle("Download "+a.name+"?").setMessage(prompt)
            .setNegativeButton("Cancel",null).setPositiveButton("Download"){_,_->startDownload(a,installed)}.show()
    }
    private fun startDownload(a:Avatar,oldId:String?){
        if(isAvatarDownloaded(a.id)){
            prefs.edit().putString("downloaded_id",a.id).putString("pending_id","").apply()
            refreshCards()
            Toast.makeText(this,a.name+" is already downloaded. No need to download again.",Toast.LENGTH_LONG).show()
            return
        }
        if(downloadId!=-1L && queryStatus(downloadId)==DownloadManager.STATUS_RUNNING)manager.remove(downloadId)
        if(!oldId.isNullOrBlank() && oldId!=a.id)prefs.edit().putString("replace_id",oldId).apply()
        val request=DownloadManager.Request(Uri.parse(a.modelUrl)).apply{
            setTitle("ChatWork Avatar · "+a.name);setDescription("Downloading one selected avatar model")
            setAllowedOverMetered(true);setAllowedOverRoaming(false)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            setDestinationInExternalFilesDir(this@AvatarModelDownloadsActivity,"avatar_models",a.id+".zip")
        }
        downloadId=manager.enqueue(request)
        prefs.edit().putLong("download_id",downloadId).putString("pending_id",a.id).apply()
        refreshCards();handler.removeCallbacks(poll);handler.post(poll)
    }
    private fun finishDownload(){
        val id=prefs.getString("pending_id","").orEmpty();if(id.isBlank())return
        when(queryStatus(downloadId)){
            DownloadManager.STATUS_SUCCESSFUL->{
                val a=avatars.firstOrNull{it.id==id}?:return
                if(!isAvatarDownloaded(id)){
                    prefs.edit().putString("pending_id","").apply()
                    Toast.makeText(this,"Download finished but avatar file is missing or incomplete. Please retry.",Toast.LENGTH_LONG).show()
                    refreshCards();return
                }
                val previous=prefs.getString("replace_id","").orEmpty()
                if(previous.isNotBlank() && previous!=id)deleteAvatarFiles(previous)
                prefs.edit().putString("downloaded_id",id).putString("pending_id","").remove("replace_id").apply()
                Toast.makeText(this,a.name+" downloaded successfully. Tap Set Active Avatar.",Toast.LENGTH_LONG).show()
            }
            DownloadManager.STATUS_FAILED->{prefs.edit().putString("pending_id","").apply();Toast.makeText(this,"Avatar download failed. Check connection and retry.",Toast.LENGTH_LONG).show()}
        }
        refreshCards()
    }
    private fun queryStatus(id:Long):Int{
        if(id<0)return -1
        return runCatching{manager.query(DownloadManager.Query().setFilterById(id)).use{c->if(c.moveToFirst())c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) else -1}}.getOrDefault(-1)
    }
    private fun refreshCards(){
        val savedInstalled=prefs.getString("downloaded_id","")
        val installed=if(!savedInstalled.isNullOrBlank() && isAvatarDownloaded(savedInstalled)) savedInstalled else ""
        if(savedInstalled!=installed) prefs.edit().remove("downloaded_id").remove("active_id").apply()
        val active=prefs.getString("active_id","").orEmpty();val pending=prefs.getString("pending_id","").orEmpty()
        avatars.forEach{a->
            val downloaded=isAvatarDownloaded(a.id) || installed==a.id
            val state=states[a.id]?:return@forEach;val button=buttons[a.id]?:return@forEach;val progress=bars[a.id]?:return@forEach
            val running=pending==a.id && queryStatus(downloadId)==DownloadManager.STATUS_RUNNING
            val percent=if(running)runCatching{manager.query(DownloadManager.Query().setFilterById(downloadId)).use{c->if(c.moveToFirst()){val total=c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));val got=c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));if(total>0)(got*100/total).toInt() else 0}else 0}}.getOrDefault(0) else 0
            progress.visibility=if(running)View.VISIBLE else View.GONE;progress.progress=percent
            state.text=when{running->"Downloading · "+percent+"%";downloaded && active==a.id->"Downloaded · Active avatar";downloaded && active.isBlank()->"Downloaded · Ready to activate";downloaded->"Downloaded · Inactive";else->"Not downloaded"}
            button.text=when{running->"Downloading…";downloaded && active==a.id->"Turn Avatar Off";downloaded->"Set Active Avatar";else->"Download · "+a.sizeMb+" MB"}
            button.isEnabled=!running
            val delete=button.tag as? Button
            delete?.visibility=if(downloaded && !running)View.VISIBLE else View.GONE
            delete?.isEnabled=downloaded && !running
        }
    }
    private fun confirmDeleteAvatar(a:Avatar){
        android.app.AlertDialog.Builder(this)
            .setTitle("Delete " + a.name + "?")
            .setMessage("Only this avatar's downloaded ZIP and extracted avatar folder will be deleted. JARVIS AI, STT and TTS models will not be touched.")
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Delete"){_,_->deleteAvatarFiles(a.id);refreshCards();Toast.makeText(this,a.name+" deleted. Other AI models are safe.",Toast.LENGTH_LONG).show()}
            .show()
    }
    private fun deleteAvatarFiles(id:String){
        val pending=prefs.getString("pending_id","").orEmpty()
        if(pending==id && downloadId!=-1L){runCatching{manager.remove(downloadId)}}
        runCatching{avatarFile(id).delete()}
        runCatching{File(filesDir,"avatar_models/"+id).deleteRecursively()}
        val edit=prefs.edit()
        if(prefs.getString("downloaded_id","")==id)edit.remove("downloaded_id")
        if(prefs.getString("active_id","")==id)edit.putString("active_id","")
        if(pending==id)edit.putString("pending_id","")
        edit.apply()
    }
    private fun registerDownloadReceiver(){
        val filter=IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if(android.os.Build.VERSION.SDK_INT>=33)registerReceiver(downloadReceiver,filter,Context.RECEIVER_NOT_EXPORTED) else { @Suppress("DEPRECATION") registerReceiver(downloadReceiver,filter) }
        downloadReceiverRegistered=true
    }
    override fun onResume(){super.onResume();refreshCards();handler.post(poll)}
    override fun onDestroy(){handler.removeCallbacksAndMessages(null);if(downloadReceiverRegistered)runCatching{unregisterReceiver(downloadReceiver)};super.onDestroy()}
    private fun label(value:String,size:Int,color:Int,bold:Boolean)=TextView(this).apply{text=value;textSize=size.toFloat();setTextColor(color);if(bold)setTypeface(typeface,android.graphics.Typeface.BOLD);setPadding(0,dp(5),0,dp(7))}
    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
}
