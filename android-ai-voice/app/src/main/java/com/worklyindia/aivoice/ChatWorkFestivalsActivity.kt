package com.worklyindia.aivoice

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class ChatWorkFestivalsActivity : ComponentActivity() {
    private val bg = 0xFF0E1013.toInt()
    private val fg = 0xFFECEEF2.toInt()
    private val muted = 0xFF9BA3AF.toInt()
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = bg
        render()
        ChatWorkFestivalCalendar.ensureCurrentYear(this) { render() }
    }
    private fun render() {
        val root = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setBackgroundColor(bg) }
        val header = LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL; setPadding(dp(12),dp(12),dp(12),dp(12)) }
        header.addView(TextView(this).apply {
            text="‹"; textSize=34f; setTextColor(fg); setPadding(dp(8),0,dp(20),0)
            setOnClickListener { finish() }
        })
        header.addView(TextView(this).apply {
            text="Festivals · " + ChatWorkFestivalCalendar.currentYear()
            textSize=19f; setTextColor(fg); setTypeface(null,android.graphics.Typeface.BOLD)
        })
        root.addView(header)
        val scroll=ScrollView(this)
        val list=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(14),dp(8),dp(14),dp(28)) }
        val rows=ChatWorkFestivalCalendar.cached(this)
        val byMonth=sortedMapOf<String,MutableMap<String,MutableList<String>>>()
        for(i in 0 until rows.length()) {
            val row=rows.optJSONObject(i) ?: continue
            val date=row.optString("date"); val name=row.optString("name")
            if(!date.startsWith(ChatWorkFestivalCalendar.currentYear().toString()+"-")) continue
            byMonth.getOrPut(date.substring(0,7)){sortedMapOf()}
                .getOrPut(date){mutableListOf()}.add(name)
        }
        if(byMonth.isEmpty()) list.addView(TextView(this).apply {
            text="Loading festivals…"; textSize=14f; setTextColor(muted); gravity=Gravity.CENTER
            setPadding(0,dp(64),0,dp(64))
        })
        val today=SimpleDateFormat("yyyy-MM-dd",Locale.US).apply { timeZone=TimeZone.getTimeZone("Asia/Kolkata") }.format(Date())
        byMonth.forEach { (month,days) ->
            val label=SimpleDateFormat("MMMM yyyy",Locale.US).format(SimpleDateFormat("yyyy-MM",Locale.US).parse(month)!!)
            list.addView(TextView(this).apply {
                text=label; textSize=15f; setTextColor(fg); setTypeface(null,android.graphics.Typeface.BOLD)
                setPadding(dp(3),dp(14),0,dp(8))
            })
            days.forEach { (date,names) ->
                val card=LinearLayout(this).apply {
                    orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
                    setPadding(dp(12),dp(12),dp(12),dp(12))
                    background=android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius=dp(14).toFloat()
                        setColor(if(date==today) 0xFF1D3555.toInt() else 0xFF171A1F.toInt())
                        setStroke(dp(1),if(date==today) 0xFF397BFF.toInt() else 0xFF2A2F37.toInt())
                    }
                }
                card.addView(TextView(this).apply {
                    text=date.substring(8,10)+"\n"+date.substring(5,7)
                    textSize=13f; setTextColor(0xFF76A7FF.toInt()); gravity=Gravity.CENTER
                    setTypeface(null,android.graphics.Typeface.BOLD); minWidth=dp(46)
                })
                card.addView(TextView(this).apply {
                    text=names.joinToString("\n")+"\n"+date.substring(8,10)+"/"+date.substring(5,7)+"/"+date.substring(0,4)
                    textSize=14f; setTextColor(if(date==today) 0xFF8CB6FF.toInt() else fg)
                    setPadding(dp(12),0,0,0)
                },LinearLayout.LayoutParams(0,-2,1f))
                if(date==today) card.addView(TextView(this).apply {
                    text="Today"; textSize=11f; setTextColor(0xFF8CB6FF.toInt())
                })
                list.addView(card,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(8) })
            }
        }
        scroll.addView(list)
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root)
    }
}

/** Workly-style live India date and time home-screen widget. */
class ChatWorkDateTimeWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id ->
            val views=RemoteViews(context.packageName,R.layout.chatwork_datetime_widget)
            val hour=java.util.Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata")).get(java.util.Calendar.HOUR_OF_DAY)
            val greeting=when(hour) { in 5..11 -> "☀  Good Morning"; in 12..16 -> "☀  Good Afternoon"; in 17..20 -> "☾  Good Evening"; else -> "☾  Good Night" }
            views.setTextViewText(R.id.chatwork_widget_greeting,greeting)
            val intent=Intent(context,ChatWorkFestivalsActivity::class.java)
            val pending=PendingIntent.getActivity(context,id,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.chatwork_widget_root,pending)
            manager.updateAppWidget(id,views)
        }
    }
    companion object {
        fun refresh(context: Context) {
            val manager=AppWidgetManager.getInstance(context)
            val ids=manager.getAppWidgetIds(ComponentName(context,ChatWorkDateTimeWidgetProvider::class.java))
            if(ids.isNotEmpty()) ChatWorkDateTimeWidgetProvider().onUpdate(context,manager,ids)
        }
    }
}
