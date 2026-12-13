package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** ElevenLabs voice-clone manager. Requires a user-owned or explicitly authorized voice sample. */
class VoiceCloneActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var list: LinearLayout
    private lateinit var status: TextView
    private lateinit var ttsText: EditText
    private var sample: File? = null
    private var player: MediaPlayer? = null
    private val api get() = JarvisMediaApiStore.selected(this, JarvisMediaApiStore.Category.TTS)
        ?.takeIf { it.provider.id == "elevenlabs" }
    private val prefs get() = getSharedPreferences("chatwork_voice_clones", MODE_PRIVATE)
    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        ChatWorkTheme.applyWindow(this)
        val root=LinearLayout(this).apply { orientation=1; setPadding(dp(16),dp(10),dp(16),dp(16)); setBackgroundColor(ChatWorkTheme.color(this@VoiceCloneActivity,0xFFF2F2EF.toInt())) }
        root.addView(TextView(this).apply { text="Voice Cloning"; textSize=21f; setTextColor(ChatWorkTheme.color(this@VoiceCloneActivity,0xFF171816.toInt())); setPadding(0,dp(8),0,dp(12)) })
        status=TextView(this).apply { text="Uses your tested ElevenLabs TTS API. Upload only a voice you own or have permission to clone."; textSize=13f; setPadding(0,dp(4),0,dp(12)) }
        root.addView(status)
        root.addView(Button(this).apply { text="Choose Voice Sample"; setOnClickListener { pickSample() } })
        root.addView(Button(this).apply { text="Create Voice Clone"; setOnClickListener { createClone() } })
        root.addView(Button(this).apply { text="Refresh Cloned Voices"; setOnClickListener { refresh() } })
        ttsText=EditText(this).apply { hint="Enter text to speak with selected clone"; minLines=2; setPadding(dp(10),dp(8),dp(10),dp(8)) }
        root.addView(ttsText,LinearLayout.LayoutParams(-1,-2))
        root.addView(Button(this).apply { text="Generate & Play Cloned Voice"; setOnClickListener { generateAndPlay() } })
        root.addView(Button(this).apply { text="Use Selected Clone in JARVIS"; setOnClickListener {
            val id=prefs.getString("selected_id",null)
            if(id.isNullOrBlank()) toast("Select a cloned voice first.") else { prefs.edit().putBoolean("jarvis_enabled",true).apply(); toast("Clone selected for JARVIS. Voice playback integration is still being completed.") }
        } })
        val scroll=ScrollView(this)
        list=LinearLayout(this).apply { orientation=1 }
        scroll.addView(list); root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root)
        refresh()
    }

    private fun pickSample() {
        val i=Intent(Intent.ACTION_GET_CONTENT).setType("audio/*")
        @Suppress("DEPRECATION") startActivityForResult(Intent.createChooser(i,"Choose your voice sample"),4102)
    }
    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode!=4102||resultCode!=RESULT_OK)return
        val uri=data?.data?:return
        worker.execute {
            try {
                val file=File(cacheDir,"voice_clone_sample_${System.currentTimeMillis()}.audio")
                contentResolver.openInputStream(uri)?.use { input->file.outputStream().use { input.copyTo(it) } } ?: error("Could not read audio sample.")
                runOnUiThread { sample=file; status.text="Sample ready · ${file.length()/1024} KB" }
            } catch(e:Throwable) { runOnUiThread { toast(e.message ?: "Sample import failed.") } }
        }
    }

    private fun createClone() {
        val entry=api
        val file=sample
        if(entry==null){toast("Select and test ElevenLabs in API Manager → TTS first.");return}
        if(file==null||!file.isFile||file.length()<1024){toast("Choose a clear voice sample first.");return}
        val name=EditText(this).apply { hint="Voice name"; setText("My Voice") }
        AlertDialog.Builder(this).setTitle("Create Voice Clone").setMessage("Use only your own voice or a voice with explicit permission.").setView(name)
            .setNegativeButton("Cancel",null).setPositiveButton("Create"){_,_->runRequest("Creating voice clone…"){
                val boundary="ChatWorkVoice"+System.nanoTime()
                val conn=(URL(entry.endpoint.trimEnd('/')+"/v1/voices/add").openConnection() as HttpURLConnection).apply {
                    requestMethod="POST"; connectTimeout=20000; readTimeout=90000; doOutput=true
                    setRequestProperty("xi-api-key",entry.apiKey); setRequestProperty("Content-Type","multipart/form-data; boundary=$boundary")
                }
                try {
                    conn.outputStream.use { out ->
                        fun field(k:String,v:String){out.write("--$boundary\\r\\n".toByteArray());out.write("Content-Disposition: form-data; name=\\"$k\\"\\r\\n\\r\\n".toByteArray());out.write(v.toByteArray());out.write("\\r\\n".toByteArray())}
                        field("name",name.text.toString().trim().ifBlank{"My Voice"})
                        field("description","Voice clone created in ChatWork")
                        out.write("--$boundary\\r\\n".toByteArray())
                        out.write("Content-Disposition: form-data; name=\\"files\\"; filename=\\"voice-sample.audio\\"\\r\\n".toByteArray())
                        out.write("Content-Type: application/octet-stream\\r\\n\\r\\n".toByteArray())
                        file.inputStream().use{it.copyTo(out)};out.write("\\r\\n--$boundary--\\r\\n".toByteArray())
                    }
                    val code=conn.responseCode
                    val raw=(if(code in 200..299)conn.inputStream else conn.errorStream)?.bufferedReader()?.use{it.readText()}.orEmpty()
                    check(code in 200..299){"ElevenLabs clone failed · HTTP $code · "+raw.take(240)}
                    val id=JSONObject(raw).optString("voice_id")
                    check(id.isNotBlank()){"Provider did not return a voice ID."}
                    prefs.edit().putString("selected_id",id).putString("selected_name",name.text.toString()).putBoolean("jarvis_enabled",false).apply()
                    file.delete()
                    sample = null
                    runOnUiThread { status.text = "Clone created. Original sample deleted from this device cache." }
                    runOnUiThread { refresh() }
                    "Voice clone created: ${name.text} · $id"
                } finally {conn.disconnect()}
            }}
            .show()
    }

    private fun generateAndPlay() {
        val entry=api
        val id=prefs.getString("selected_id",null)
        val text=ttsText.text.toString().trim()
        if(entry==null){toast("Select and test ElevenLabs TTS in API Manager first.");return}
        if(id.isNullOrBlank()){toast("Create or select a cloned voice first.");return}
        if(text.isBlank()){toast("Enter text to speak.");return}
        runRequest("Generating cloned speech…") {
            val body=JSONObject().put("text",text).put("model_id","eleven_multilingual_v2")
                .put("voice_settings",JSONObject().put("stability",0.5).put("similarity_boost",0.75)).toString()
            val conn=(URL(entry.endpoint.trimEnd('/')+"/v1/text-to-speech/"+id+"?output_format=mp3_44100_128").openConnection() as HttpURLConnection).apply {
                requestMethod="POST";connectTimeout=20000;readTimeout=90000;doOutput=true
                setRequestProperty("xi-api-key",entry.apiKey);setRequestProperty("Content-Type","application/json");setRequestProperty("Accept","audio/mpeg")
            }
            try {
                conn.outputStream.use{it.write(body.toByteArray())}
                val code=conn.responseCode
                val bytes=if(code in 200..299)conn.inputStream.use{it.readBytes()} else conn.errorStream?.bufferedReader()?.use{it.readText()}?.toByteArray() ?: ByteArray(0)
                check(code in 200..299){"Clone speech failed · HTTP $code · "+bytes.toString(Charsets.UTF_8).take(220)}
                check(bytes.size>128){"Provider returned empty audio."}
                val output=File(cacheDir,"voice_clone_preview.mp3")
                output.writeBytes(bytes)
                runOnUiThread {
                    runCatching {
                        player?.release()
                        player=MediaPlayer().apply {
                            setDataSource(output.absolutePath)
                            setOnPreparedListener{it.start()}
                            setOnCompletionListener{it.release();if(player===it)player=null}
                            prepareAsync()
                        }
                    }.onFailure{toast(it.message ?: "Playback failed.")}
                }
                "Cloned voice audio generated."
            } finally {conn.disconnect()}
        }
    }

    private fun refresh() {
        val entry=api
        if(entry==null){status.text="Add and test ElevenLabs TTS in API Manager to manage voice clones.";return}
        runRequest("Loading cloned voices…") {
            val conn=(URL(entry.endpoint.trimEnd('/')+"/v1/voices").openConnection() as HttpURLConnection).apply {
                requestMethod="GET";connectTimeout=15000;readTimeout=30000;setRequestProperty("xi-api-key",entry.apiKey);setRequestProperty("Accept","application/json")
            }
            try {
                val code=conn.responseCode
                val raw=(if(code in 200..299)conn.inputStream else conn.errorStream)?.bufferedReader()?.use{it.readText()}.orEmpty()
                check(code in 200..299){"Voice list failed · HTTP $code · "+raw.take(200)}
                val arr=JSONObject(raw).optJSONArray("voices") ?: org.json.JSONArray()
                val rows=(0 until arr.length()).mapNotNull{arr.optJSONObject(it)?.let{o->o.optString("voice_id") to o.optString("name")}}
                runOnUiThread {
                    list.removeAllViews()
                    rows.forEach{(id,n)->addVoiceRow(n,id)}
                    status.text="${rows.size} cloned/provider voices available."
                }
                "Voice list refreshed."
            } finally {conn.disconnect()}
        }
    }

    private fun addVoiceRow(name:String,id:String) {
        val selected=prefs.getString("selected_id",null)==id
        val row=LinearLayout(this).apply{orientation=1;setPadding(dp(10),dp(8),dp(10),dp(8))}
        row.addView(TextView(this).apply{text=(if(selected)"✓ " else "")+name+"\\n"+id;textSize=14f})
        row.addView(Button(this).apply{text="Select";setOnClickListener{prefs.edit().putString("selected_id",id).putString("selected_name",name).putBoolean("jarvis_enabled",false).apply();toast("$name selected.");refresh()}})
        row.addView(Button(this).apply{text="Delete";setOnClickListener{AlertDialog.Builder(this@VoiceCloneActivity).setMessage("Delete $name from ElevenLabs?").setNegativeButton("Cancel",null).setPositiveButton("Delete"){_,_->deleteVoice(id)}.show()}})
        list.addView(row)
    }

    private fun deleteVoice(id:String) {
        val entry=api?:return
        runRequest("Deleting clone…") {
            val conn=(URL(entry.endpoint.trimEnd('/')+"/v1/voices/"+id).openConnection() as HttpURLConnection).apply{requestMethod="DELETE";connectTimeout=15000;readTimeout=30000;setRequestProperty("xi-api-key",entry.apiKey)}
            try {val code=conn.responseCode;val raw=(if(code in 200..299)conn.inputStream else conn.errorStream)?.bufferedReader()?.use{it.readText()}.orEmpty();check(code in 200..299){"Delete failed · HTTP $code · "+raw.take(180)}
                if(prefs.getString("selected_id",null)==id)prefs.edit().remove("selected_id").remove("selected_name").putBoolean("jarvis_enabled",false).apply()
                refresh(); "Voice clone deleted."
            } finally {conn.disconnect()}
        }
    }

    private fun runRequest(message:String,work:()->String) {
        status.text=message
        worker.execute { try { val result=work();runOnUiThread{toast(result)} } catch(e:Throwable){runOnUiThread{toast(e.message ?: "Voice clone request failed.")}} }
    }
    private fun toast(value:String){Toast.makeText(this,value,Toast.LENGTH_LONG).show()}
    override fun onDestroy(){player?.release();player=null;worker.shutdownNow();super.onDestroy()}
}
