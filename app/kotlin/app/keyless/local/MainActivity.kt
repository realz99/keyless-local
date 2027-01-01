package app.keyless.local

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.*
import android.net.Uri
import android.os.Bundle
import android.provider.Settings as SystemSettings
import android.text.InputType
import android.view.*
import android.view.inputmethod.InputMethodManager
import android.widget.*
import app.keyless.local.bubble.KeylessService
import app.keyless.local.data.*
import app.keyless.local.speech.Packs
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

/** Native Android front end for the Keyless service. */
class MainActivity : Activity() {
    private val ink = Color.rgb(243,242,238)
    private val paper = Color.rgb(17,18,21)
    private val muted = Color.rgb(177,178,184)
    private val line = Color.rgb(47,48,53)
    private val surface = Color.rgb(29,30,34)
    private val coral = Color.rgb(255,126,95)
    private val face by lazy { Typeface.createFromAsset(assets,"fonts/InstrumentSans.ttf") }
    private val medium by lazy { Typeface.create(face,600,false) }
    private val fill = -1
    private val wrap = -2
    private var page = 0
    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private lateinit var header: LinearLayout
    private lateinit var setup: LinearLayout
    private lateinit var recent: LinearLayout
    private lateinit var tryIt: EditText
    private var draft = ""
    private var historyLimit = 12
    private val packRows = mutableMapOf<String,TextView>()
    private val events: (String,Any?) -> Unit = { event, value ->
        when {
            event == "history" && page == 0 -> drawHistory()
            event == "service" && page == 0 -> drawSetup()
            event == "packs" && page == 2 -> {
                value?.let { toast(it.toString()) }
                updatePacks()
            }
        }
    }
    private fun dp(n:Int)=(n*resources.displayMetrics.density).roundToInt()
    private fun rect(colour:Int=surface,radius:Int=16,border:Boolean=true)=GradientDrawable().apply {
        cornerRadius=dp(radius).toFloat()
        setColor(colour)
        if(border) setStroke(dp(1),line)
    }
    private fun View.pad(x:Int,y:Int)=setPadding(dp(x),dp(y),dp(x),dp(y))
    private fun View.tap(f:()->Unit) {
        foreground=RippleDrawable(android.content.res.ColorStateList.valueOf(0x33bbbbbb),null,rect(ink,12,false))
        setOnClickListener { f() }
        isFocusable=true
    }
    private fun LinearLayout.put(v:View,w:Int=fill,h:Int=wrap,weight:Float=0f) {
        addView(v,LinearLayout.LayoutParams(w,h,weight))
    }
    private fun column()=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    private fun row()=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
    private fun LinearLayout.gap(v:Int)=put(Space(this@MainActivity),fill,dp(v))
    private fun LinearLayout.rule()=put(View(this@MainActivity).apply { setBackgroundColor(line) },fill,dp(1))
    private fun label(s:String,size:Int=16,bold:Boolean=false,col:Int=ink)=TextView(this).apply {
        text=s; typeface=if(bold) medium else face; textSize=size.toFloat(); setTextColor(col)
        includeFontPadding=false; setLineSpacing(dp(2).toFloat(),1f)
    }
    private fun icon(id:Int,desc:String,col:Int=ink)=ImageView(this).apply {
        setImageResource(id); setColorFilter(col); contentDescription=desc
    }
    private fun action(s:String,solid:Boolean=false,f:()->Unit)=label(s,15,true,if(solid) paper else coral).apply {
        gravity=Gravity.CENTER; minHeight=dp(48); pad(if(solid) 22 else 0,8)
        if(solid) background=rect(ink,14,false)
        tap(f)
    }
    private fun LinearLayout.group(title:String):LinearLayout {
        gap(22); put(label(title,16,true).apply { pad(4,0) }); gap(10)
        return column().also { it.background=rect(); it.pad(16,0); put(it) }
    }
    private fun LinearLayout.item(title:String,sub:String="",end:View?=null,go:(()->Unit)?=null) {
        if(childCount>0) rule()
        val r=row().apply { minimumHeight=dp(64); pad(0,14) }
        r.put(column().apply {
            put(label(title,16,true))
            if(sub.isNotBlank()){ gap(3); put(label(sub,14,false,muted)) }
            setPadding(0,0,dp(12),0)
        },0,wrap,1f)
        if(end!=null) r.put(end,wrap)
        else if(go!=null) r.put(icon(R.drawable.ic_next,title,muted),dp(18),dp(18))
        if(go!=null) r.tap(go)
        put(r)
    }
    private fun LinearLayout.toggle(name:String,sub:String,key:String,initial:Boolean) {
        val sw=Switch(this@MainActivity).apply {
            contentDescription=name; isChecked=initial
            setOnCheckedChangeListener { _,checked -> Settings.set(key,checked) }
        }
        item(name,sub,sw){sw.toggle()}
    }
    private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_SHORT).show()
    private fun dialog(title:String,body:String,yes:String="OK",go:(()->Unit)?=null) {
        val b=AlertDialog.Builder(this).setTitle(title).setMessage(body).setPositiveButton(yes) { _,_->go?.invoke() }
        if(go!=null) b.setNegativeButton("Cancel",null)
        b.show()
    }
    override fun onCreate(b:Bundle?) {
        super.onCreate(b)
        val root=column().apply {
            setBackgroundColor(paper)
            setOnApplyWindowInsetsListener { v,i ->
                val e=i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(0.coerceAtLeast(e.left),e.top,e.right,e.bottom)
                WindowInsets.CONSUMED
            }
        }
        window.setDecorFitsSystemWindows(false)
        header=row().apply { pad(12,4) }
        root.put(header)
        scroll=ScrollView(this).apply { isFocusableInTouchMode=true }
        content=column().apply { pad(20,4) }
        scroll.addView(content)
        root.put(scroll,fill,0,1f)
        setContentView(root)
        draft=b?.getString("draft").orEmpty()
        show(b?.getInt("page")?:0)
        Bus.add(events)
    }
    override fun onDestroy(){ Bus.remove(events); super.onDestroy() }
    override fun onResume(){ super.onResume(); if(page==0) drawSetup() }
    override fun onSaveInstanceState(b:Bundle) {
        super.onSaveInstanceState(b)
        b.putInt("page",page)
        b.putString("draft",if(page==0) tryIt.text.toString() else draft)
    }
    @Suppress("DEPRECATION","OVERRIDE_DEPRECATION")
    override fun onBackPressed(){ if(page>0) show(page-1) else super.onBackPressed() }
    private fun show(p:Int) {
        if(page==0 && ::tryIt.isInitialized) {
            draft=tryIt.text.toString()
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(tryIt.windowToken,0)
        }
        page=p
        header.removeAllViews(); content.removeAllViews()
        if(p>0) header.put(icon(R.drawable.ic_back,"Back").apply { pad(13,13); tap { show(p-1) } },dp(48),dp(48))
        header.put(label(listOf("Keyless Local","Settings","Languages")[p],20,true).apply { pad(6,0) },0,dp(48),1f)
        (header.getChildAt(header.childCount-1) as TextView).gravity=Gravity.CENTER_VERTICAL
        if(p==0) header.put(icon(R.drawable.ic_tune,"Settings").apply { pad(13,13); tap { show(1) } },dp(48),dp(48))
        when(p){ 0->home(); 1->settings(); 2->languages() }
        content.gap(38)
        scroll.requestFocus(); scroll.post { scroll.scrollTo(0,0) }
    }
    private fun home() {
        setup=column(); content.put(setup); drawSetup()
        content.gap(24); content.put(label("Try it",16,true)); content.gap(10)
        tryIt=EditText(this).apply {
            background=rect(); minHeight=dp(110); gravity=Gravity.TOP or Gravity.START
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(draft); setSelection(length()); pad(17,15); typeface=face; textSize=16f
            setTextColor(ink); setHintTextColor(muted)
            hint="Tap here, then tap the mic above your keyboard and talk."
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
        }
        content.put(tryIt)
        content.put(label("Tap the tick to type, hold to talk, or drag the mic out of the way.",13,false,muted).apply { pad(3,10) })
        recent=column(); content.put(recent); drawHistory()
    }
    private fun info()=startActivity(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+packageName)))
    private fun drawSetup() {
        setup.removeAllViews()
        val mic=checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED
        val access=KeylessService.running!=null
        if(mic && access) {
            setup.apply { gap(6); background=null; put(row().apply {
                background=rect(); pad(14,0)
                toggle("Floating mic","Show above the keyboard", "enabled",Settings.enabled)
            }) }
            return
        }
        setup.gap(12); setup.put(label("Keyless Local needs your help to work.",16,true)); setup.gap(12)
        val block=row().apply { gravity=Gravity.TOP; background=rect(); pad(16,16) }
        block.put(icon(if(!mic) R.drawable.ic_mic else R.drawable.ic_keyboard,""),dp(23),dp(23))
        val body=column().apply { setPadding(dp(14),0,0,0) }
        body.put(label(if(!mic)"Microphone" else "Accessibility",16,true)); body.gap(6)
        body.put(label(if(!mic)"Audio stays on this device. The mic only listens when you tap or hold it." else
            "Show the mic when your keyboard opens and type into the focused field. Password fields are excluded.",14,false,muted))
        body.gap(14)
        if(!mic) {
            body.put(action("Allow microphone",true){ requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),1) },wrap)
            body.put(action("App permissions"){info()},wrap)
        } else {
            body.put(action("Open settings",true){
                dialog("Allow keyboard access?", "Android gives this service broad access. Keyless Local checks for a keyboard and reads the active field to place words and spaces. It inserts text only after you dictate. Your audio and field contents stay on this device.\n\nChoose Keyless Local in Accessibility and switch it on.","Agree") {
                    val name=ComponentName(this,KeylessService::class.java).flattenToString()
                    try { startActivity(Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME,name)) }
                    catch(_:ActivityNotFoundException){ startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS)) }
                }
            },wrap)
            body.put(action("Can’t switch it on?"){
                dialog("Restricted settings","Android may restrict accessibility for an APK. Only if you trust this build, open App info, tap the top-right menu and choose Allow restricted settings if offered. Return to Accessibility and choose Keyless Local.","App info"){info()}
            },wrap)
        }
        block.put(body,0,wrap,1f); setup.put(block)
    }
    override fun onRequestPermissionsResult(code:Int,perms:Array<out String>,grants:IntArray){
        super.onRequestPermissionsResult(code,perms,grants)
        if(page==0) drawSetup()
    }
    private fun drawHistory() {
        recent.removeAllViews(); recent.gap(14)
        val list=History.all()
        val bar=row()
        bar.put(label("Recent",16,true),0,dp(48),1f)
        (bar.getChildAt(0) as TextView).gravity=Gravity.CENTER_VERTICAL
        if(list.isNotEmpty()) bar.put(action("Clear"){
            dialog("Clear recent dictations?","All saved dictations on this device will be deleted.","Clear"){History.clear()}
        }.apply { setTextColor(ink); minWidth=dp(54) },wrap)
        recent.put(bar)
        if(list.isEmpty()) recent.put(label(if(Settings.keepHistory)"Your next dictation will appear here." else "History is off. Turn it on in Settings to keep recent dictations on this device.",14,false,muted))
        list.take(historyLimit).forEach { item ->
            val t=item["text"].toString()
            val stamp=item["id"] as Long
            val meta=listOf(DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(Date(stamp)),item["app"].toString()).filter{it.isNotBlank()}.joinToString("  ·  ")
            val r=row()
            r.put(column().apply {
                pad(2,14); put(label(t)); gap(6); put(label(meta,13,false,muted))
                setOnLongClickListener { dialog("Remove dictation?",t.take(200),"Delete"){History.remove(stamp)};true }
            },0,wrap,1f)
            r.put(icon(R.drawable.ic_copy,"Copy dictation",muted).apply { pad(14,14); tap {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Dictation",t))
                toast("Copied")
            } },dp(48),dp(48))
            recent.put(r); recent.rule()
        }
        if(list.size>historyLimit) recent.put(action("Show more"){ historyLimit+=20; drawHistory() })
    }
    private fun settings() {
        content.group("Speech").apply {
            val names=Packs.all.flatMap { it.languages }.associate { it.code to it.name }
            item("Languages",Packs.usable().joinToString { names[it]?:it }){show(2)}
            item("Your words","Names and terms Keyless Local should know"){words()}
            toggle("Remove “um” and “uh”","In English","removeFillers",Settings.removeFillers)
        }
        content.group("Mic button").apply {
            gap(14); put(label("Size",16,true))
            val r=row().apply { minimumHeight=dp(80) }
            val preview=icon(R.drawable.ic_mic,"Mic size preview").apply { background=rect(paper,50) }
            val holder=FrameLayout(this@MainActivity)
            fun size(f:Float) {
                val d=dp((52*f).roundToInt())
                preview.layoutParams=FrameLayout.LayoutParams(d,d,Gravity.CENTER)
                preview.pad((14*f).roundToInt(),(14*f).roundToInt())
            }
            holder.addView(preview); size(Settings.bubbleScale)
            val slider=SeekBar(this@MainActivity).apply {
                contentDescription="Mic size"; max=7; progress=(Settings.bubbleScale*10).roundToInt()-7
                setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(s:SeekBar) {}
                    override fun onStopTrackingTouch(s:SeekBar) {}
                    override fun onProgressChanged(s:SeekBar,n:Int,user:Boolean){
                        val f=(7+n)/10f; size(f); Settings.set("bubbleScale",f)
                    }
                })
            }
            r.put(slider,0,dp(52),1f); r.put(holder,dp(78),dp(78)); put(r)
            toggle("Show words as you speak","Uses a little more battery","livePreview",Settings.livePreview)
            toggle("Vibrate on tap","","haptics",Settings.haptics)
        }
        content.group("Privacy").apply {
            toggle("Keep recent dictations","Last 300 on this device. Turning this off stops new saves.","keepHistory",Settings.keepHistory)
            item("Privacy","How your data is used"){
                dialog("Privacy","Audio is processed in memory on this device. The service checks for a keyboard and uses the focused field for spacing and insertion. It skips fields marked as passwords. If insertion fails, you can choose Copy.\n\nHistory is optional. Saved text, time, app name and language remain in app storage until deleted or replaced. Use Clear on the home screen to delete saved entries. Custom words and preferences stay on this device.\n\nOnly optional language downloads use the internet. Hugging Face and its file hosts receive the requested pack name and connection details. No speech is uploaded.")
            }
        }
        content.group("About").item("Keyless Local 1.0.0","Licences and TinyASR speech recognition"){
            val files=listOf("Keyless.txt","NOTICE","TinyASR.txt","fonts/OFL.txt")
            dialog("Open-source licences","Independent Android build based on Keyless by Adarsh Dubey. Speech model from tinyasr.blood, using the TinyASR Rust engine.\n\n"+files.joinToString("\n\n"){ assets.open(it).bufferedReader().use { f->f.readText() } })
        }
    }
    private fun words() {
        val box=EditText(this).apply {
            minLines=4; maxLines=9; gravity=Gravity.TOP; typeface=face
            hint="One name or phrase per line"; setText(Settings.words.joinToString("\n"))
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val d=AlertDialog.Builder(this).setTitle("Your words").setMessage("Up to 64 names or phrases, one per line.").setView(box)
            .setPositiveButton("Save",null).setNegativeButton("Cancel",null).show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val lines=box.text.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if(lines.size>64 || lines.any { it.length>100 }) box.error="Use up to 64 entries of 100 characters each."
            else { Settings.set("words",lines); d.dismiss() }
        }
    }
    private fun languages() {
        packRows.clear()
        content.put(label("Select one or more languages. When several are on, Keyless Local detects which one you speak.",15,false,muted).apply { pad(4,12) })
        val built=content.group("Included")
        val optional=content.group("More languages")
        for(p in Packs.all.sortedBy { it.languages.first().name }) {
            val group=if(p.bundled) built else optional
            val names=p.languages.joinToString { it.name }
            val btn=label("",14,true,coral).apply { gravity=Gravity.CENTER; minHeight=dp(48) }
            packRows[p.id]=btn
            group.item(names,if(p.bundled)"Available offline" else "${p.bytes/1_000_000} MB",btn) {
                val state=Packs.state().first { it["id"]==p.id }
                when {
                    Packs.installed(p)->select(p)
                    state["got"]!=null->Packs.stop(p.id)
                    else->dialog("Download language pack?","$names\n\n${p.bytes/1_000_000} MB from Hugging Face. Tap the installed pack to select languages.","Download"){ Packs.download(p.id) }
                }
            }
        }
        updatePacks()
    }
    private fun updatePacks(){
        for(p in Packs.state()) {
            val id=p["id"] as String
            val n=Packs.all.first { it.id==id }.languages.count { it.code in Settings.languages }
            val got=p["got"] as? Long
            packRows[id]?.text=when {
                got!=null -> "${100*got/(p["bytes"] as Long)}%  ×"
                n>0 -> "$n on  ›"
                p["installed"]==true -> "Select  ›"
                else -> "Get"
            }
        }
    }
    private fun select(p:Packs.Pack) {
        val selected=Settings.languages.toMutableSet()
        val b=AlertDialog.Builder(this).setTitle("Listen for")
            .setMultiChoiceItems(p.languages.map { it.name }.toTypedArray(),BooleanArray(p.languages.size){p.languages[it].code in selected}) { _,i,yes ->
                val c=p.languages[i].code
                if(yes) selected.add(c) else selected.remove(c)
            }.setNegativeButton("Cancel",null).setPositiveButton("Save",null)
        if(!p.bundled) b.setNeutralButton("Remove pack"){_,_->dialog("Remove downloaded pack?","You can download it again.","Remove"){Packs.remove(p.id)}}
        val d=b.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if(selected.isEmpty()) toast("Keep at least one language selected")
            else { Settings.set("languages",selected.toList()); d.dismiss(); updatePacks() }
        }
    }
}
