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
    private var sessionSwitch:Switch?=null
    private var check:ShizukuCheck?=null
    private var pendingStart=false
    private var resumed=false
    private fun LinearLayout.readyToggle() {
        val sw=Switch(this@MainActivity).apply {
            contentDescription="Always ready"
            isChecked=ReadyService.active
            setOnClickListener {
                val start=isChecked
                isChecked=ReadyService.active
                if(start) requestReady()
                else stopService(Intent(this@MainActivity,ReadyService::class.java))
            }
        }
        sessionSwitch=sw
        item("Always ready","Keep dictation available with an ongoing notification. The mic stays idle until you tap or hold it.",sw){sw.performClick()}
    }
    private fun requestReady() {
        if(!resumed){ pendingStart=true; return }
        val manager=getSystemService(android.app.NotificationManager::class.java)
        when {
            checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED ->
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),21)
            android.os.Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED ->
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),22)
            !manager.areNotificationsEnabled() || manager.getNotificationChannel(ReadyService.CHANNEL)?.importance==android.app.NotificationManager.IMPORTANCE_NONE ->
                notificationHelp()
            else -> try { startForegroundService(Intent(this,ReadyService::class.java)) }
                catch(_:RuntimeException){ toast("Android blocked the service. Check app permissions.") }
        }
    }
    private fun notificationHelp() {
        dialog("Allow notifications","Enable notifications for Keyless Local Plus and the Always ready channel. Then turn Always ready on again.","Settings"){
            try { startActivity(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(SystemSettings.EXTRA_APP_PACKAGE,packageName)) }
            catch(_:ActivityNotFoundException){info()}
        }
    }
    private fun batteryHelp() {
        dialog("Allow background use","Open App info and look for Battery or Background power usage. Allow Keyless Local Plus to run in the background. On Vivo, also look for Auto-start in Settings. Menu names vary. This may use more battery.\n\nAndroid can still stop the service. After restarting the phone, open Keyless Local Plus and turn Always ready back on.","App info"){ info() }
    }
    private fun connection(extra:String?=null) {
        val report=AccessCheck.report(this)+(extra?.let { "\n\nShizuku check\n$it" } ?: "")
        AlertDialog.Builder(this).setTitle("Connection check").setMessage(report)
            .setNegativeButton("Close",null)
            .setNeutralButton("Copy"){_,_->
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Keyless connection",report))
            }.setPositiveButton("Check with Shizuku"){_,_->
                dialog("Check app permissions?","Shizuku grants powerful system access. Keyless Local Plus uses it only to read its own restricted settings, background and microphone rules. It cannot keep Accessibility enabled. You can revoke access in Shizuku afterwards.","Check"){
                    if(check==null) check=ShizukuCheck(this){ connection(it) }
                    check?.runCheck()
                }
            }.show()
    }
    private fun adbSetup() {
        val grants=AccessCheck.adbGrants(android.os.Build.VERSION.SDK_INT)
        val exempt=getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        val power="adb shell cmd deviceidle whitelist "+(if(exempt) "-" else "+")+packageName
        val step=if(exempt) "Remove battery exemption" else "Allow background use during Doze"
        val options=arrayOf("Dictation permissions",step,"Check current access")
        AlertDialog.Builder(this).setTitle("ADB setup").setItems(options){_,i->
            when(i){
                0 -> adbCommands("Dictation permissions",grants,
                    "Grant microphone access and, on Android 13 or later, notifications. Revoke them in App info. Enable Accessibility yourself in Android settings.")
                1 -> adbCommands(step,power,if(exempt)
                    "Restore Android’s usual battery limits for Keyless Local Plus."
                    else "Optional. Relaxes battery limits for Keyless Local Plus and may increase battery use. To undo it, reopen ADB setup and choose Remove battery exemption. Vivo may apply other limits.")
                else -> connection()
            }
        }.setNegativeButton("Close",null).show()
    }
    private fun adbCommands(title:String,commands:String,detail:String) {
        AlertDialog.Builder(this).setTitle(title)
            .setMessage("$detail\n\nRun on a trusted computer connected to this phone with ADB. Copying does not run anything.\n\n$commands\n\nReturn to Connection check to verify. Turn off debugging when finished.")
            .setPositiveButton("Copy commands"){_,_->
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Keyless ADB",commands))
                toast("Copied")
            }.setNegativeButton("Close",null).show()
    }
    private fun voiceHelp() {
        AlertDialog.Builder(this).setTitle("Keyless Voice Plus")
            .setMessage("Dictate without Accessibility. Enable Keyless Voice Plus in Android keyboard settings. Return here, tap Choose keyboard and select Keyless Voice Plus.\n\nTap a text field, then Dictate. Tap Stop & type to insert your words. Tap Keyboard to switch back. Only enable keyboards you trust.")
            .setPositiveButton("Settings"){_,_->
                try { startActivity(Intent(SystemSettings.ACTION_INPUT_METHOD_SETTINGS)) }
                catch(_:ActivityNotFoundException){toast("Search for keyboards in Android Settings")}
            }.setNeutralButton("Choose keyboard"){_,_->getSystemService(InputMethodManager::class.java).showInputMethodPicker()}
            .setNegativeButton("Close",null).show()
    }
    private val events: (String,Any?) -> Unit = { event, value ->
        when {
            event=="names" -> refreshNames()
            event=="dictionary" && page==3 -> drawMatches()
            event=="admin" -> refreshAdmin()
            event=="settings" && value=="pulse" && !Settings.pulse -> previewStage?.stop()
            event=="packs" && page!=2 -> {
                refreshEngine()
                if(value!=null) toast(value.toString())
                else if(Packs.installed(Packs.dev) && !Settings.developer && page==1 && Packs.state().none { it["got"]!=null }) toast("Choose TinyASR Dev in Speech model")
            }
            event == "ready" -> {
                sessionSwitch?.isChecked=ReadyService.active
                if(value!=null) toast(value.toString())
            }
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
    override fun onDestroy(){ check?.dispose(); Bus.remove(events); super.onDestroy() }
    override fun onResume(){
        super.onResume()
        resumed=true
        NameBook.refresh()
        refreshAdmin()
        refreshEngine()
        sessionSwitch?.isChecked=ReadyService.active
        if(page==0) drawSetup()
        if(page==3) refreshNames()
        if(pendingStart){ pendingStart=false; requestReady() }
    }
    override fun onPause(){ resumed=false; super.onPause() }
    override fun onSaveInstanceState(b:Bundle) {
        super.onSaveInstanceState(b)
        b.putInt("page",page)
        b.putString("draft",if(page==0) tryIt.text.toString() else draft)
    }
    @Suppress("DEPRECATION","OVERRIDE_DEPRECATION")
    override fun onBackPressed(){ if(page>0) show(if(page==3) 1 else page-1) else super.onBackPressed() }
    private fun show(p:Int) {
        if(page==0 && ::tryIt.isInitialized) {
            draft=tryIt.text.toString()
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(tryIt.windowToken,0)
        }
        previewStage?.removeCallbacks(endDemo)
        previewStage?.stop()
        previewStage=null
        if(p!=3){ contactSwitch=null; nameStatus=null; matches=null; filter="";shownRows=20 }
        page=p
        header.removeAllViews(); content.removeAllViews()
        if(p>0) header.put(icon(R.drawable.ic_back,"Back").apply { pad(13,13); tap { show(if(p==3) 1 else p-1) } },dp(48),dp(48))
        header.put(label(listOf("Keyless Local Plus","Settings","Languages","Your words")[p],20,true).apply { pad(6,0) },0,dp(48),1f)
        (header.getChildAt(header.childCount-1) as TextView).gravity=Gravity.CENTER_VERTICAL
        if(p==0) header.put(icon(R.drawable.ic_tune,"Settings").apply { pad(13,13); tap { show(1) } },dp(48),dp(48))
        when(p){ 0->home(); 1->settings(); 2->languages(); 3->dictionary() }
        content.gap(38)
        scroll.requestFocus(); scroll.post { scroll.scrollTo(0,0) }
    }
    private fun home() {
        setup=column(); content.put(setup); drawSetup()
        content.gap(12)
        content.put(column().apply { background=rect(); pad(16,0); readyToggle() })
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
        setup.gap(8)
        setup.put(label("Accessibility · "+AccessCheck.status(this),15,true,if(access) ink else coral).apply { tap { connection() }; pad(4,10) })
        if(mic && access) {
            setup.apply { gap(6); background=null; put(row().apply {
                background=rect(); pad(14,0)
                toggle("Floating mic","Show above the keyboard", "enabled",Settings.enabled)
            }) }
            return
        }
        setup.gap(6)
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
                dialog("Allow keyboard access?", "Android gives this service broad access. Keyless Local Plus checks for a keyboard and reads the active field to place words and spaces. It inserts text only after you dictate. Your audio and field contents stay on this device.\n\nChoose Keyless Local Plus in Accessibility and switch it on.","Agree") {
                    val name=ComponentName(this,KeylessService::class.java).flattenToString()
                    try { startActivity(Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME,name)) }
                    catch(_:RuntimeException){
                        runCatching { startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS)) }
                            .onFailure { toast("Open Accessibility in Android settings") }
                    }
                }
            },wrap)
            body.put(action("Connection check"){connection()},wrap)
            body.put(action("Use voice keyboard"){voiceHelp()},wrap)
            body.put(action("Can’t switch it on?"){
                dialog("Accessibility help","If the switch turns itself off, try Always ready, allow background use in App info and retry. Check the connection report for startup errors. You can also use Keyless Voice Plus.\n\nAndroid may restrict accessibility for an APK. Only if you trust this build, open App info, tap the top-right menu and choose Allow restricted settings if offered. Return to Accessibility and choose Keyless Local Plus.","App info"){info()}
            },wrap)
        }
        block.put(body,0,wrap,1f); setup.put(block)
    }
    override fun onRequestPermissionsResult(code:Int,perms:Array<out String>,grants:IntArray){
        super.onRequestPermissionsResult(code,perms,grants)
        if(code==45){
            val allowed=grants.firstOrNull()==PackageManager.PERMISSION_GRANTED
            Settings.set("contacts",allowed)
            NameBook.refresh()
            refreshNames()
            if(!allowed) dialog("Contacts access is off","Dictation still works. Allow Contacts in App info, then switch on automatic names here.","App info"){info()}
        }
        if(code==21 || code==22) {
            if(grants.firstOrNull()==PackageManager.PERMISSION_GRANTED) requestReady()
            else if(code==22) notificationHelp()
            else dialog("Microphone needed","Allow microphone access in App info to use dictation.","App info"){info()}
        }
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
        if(list.isNotEmpty()) recent.put(label("Tap to correct and learn a phrase. Hold to delete.",13,false,muted))
        list.take(historyLimit).forEach { item ->
            val t=item["text"].toString()
            val stamp=item["id"] as Long
            val meta=listOf(DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(Date(stamp)),item["app"].toString()).filter{it.isNotBlank()}.joinToString("  ·  ")
            val r=row()
            r.put(column().apply {
                pad(2,14); put(label(t)); gap(6); put(label(meta,13,false,muted))
                tap { revise(stamp,t) }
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
        content.group("Background & access").apply {
            readyToggle()
            item("Battery & auto-start","Allow background use in Android settings"){batteryHelp()}
            adminState=label("",14,true,coral)
            refreshAdmin()
            item("Device administrator","Optional registration without device policies",adminState){manageAdmin()}
            item("ADB setup","Grant dictation permissions or manage the battery exemption from your computer"){adbSetup()}
            item("Connection check","Service status and optional Shizuku checks"){connection()}
            toggle("Compatibility mode","Use the focused field instead of the Android 13 editor connection. Takes effect next time Accessibility connects.","compatibility",Settings.compatibility)
            item("Keyless Voice Plus","Dictate with a voice keyboard without Accessibility"){voiceHelp()}
        }
        content.group("Speech").apply {
            val names=Packs.all.flatMap { it.languages }.associate { it.code to it.name }
            item("Languages",Packs.usable().joinToString { names[it]?:it }){show(2)}
            engineLabel=label("",14,true,coral)
            refreshEngine()
            item("Speech model","Standard or TinyASR Dev for technical English",engineLabel){engine()}
            item("Your words","Automatic contacts, spellings and corrections"){show(3)}
            toggle("Remove “um” and “uh”","In English","removeFillers",Settings.removeFillers)
        }
        content.group("Mic button").apply {
            appearance()
            toggle("Show words as you speak","Uses a little more battery","livePreview",Settings.livePreview)
            toggle("Vibrate on tap","","haptics",Settings.haptics)
        }
        content.group("Privacy").apply {
            toggle("Keep recent dictations","Last 300 on this device. Turning this off stops new saves.","keepHistory",Settings.keepHistory)
            item("Privacy","How your data is used"){
                dialog("Privacy","Audio is processed in memory on this device. The service checks for a keyboard and uses the focused field for spacing and insertion. It skips fields marked as passwords. If insertion fails, you can choose Copy.\n\nHistory is optional. Saved text, time, app name and language remain in app storage until deleted or replaced. Use Clear on the home screen to delete saved entries. Custom words and preferences stay on this device.\n\nContact names and favourite status are read only if enabled. This list is held in memory. Personal dictionary exports contain saved words and corrections. Only optional model downloads use the internet. Hugging Face and its file hosts receive the requested pack name and connection details. No speech is uploaded.")
            }
        }
        content.group("About").item("Keyless Local Plus 1.0.2","Licences and TinyASR speech recognition"){
            val files=listOf("Keyless.txt","NOTICE","TinyASR.txt","TinyASR-Dev-NOTICES.txt","Shizuku.txt","fonts/OFL.txt")
            dialog("Open-source licences","Independent Android build based on Keyless by Adarsh Dubey. Speech model from tinyasr.blood, using the TinyASR Rust engine.\n\n"+files.joinToString("\n\n"){ assets.open(it).bufferedReader().use { f->f.readText() } })
        }
    }
    private var contactSwitch:Switch?=null
    private var nameStatus:TextView?=null
    private var matches:LinearLayout?=null
    private var filter=""
    private var shownRows=20
    private fun refreshNames(){
        if(page!=3) return
        nameStatus?.text=NameBook.status
        contactSwitch?.isChecked=Settings.contacts && NameBook.granted()
        drawMatches()
    }
    private fun askContacts(){
        if(Settings.contacts && NameBook.granted()){
            Settings.set("contacts",false)
            NameBook.refresh()
            refreshNames()
            return
        }
        dialog("Use contact names?","Android will request Contacts access. Keyless Local Plus reads structured names and favourite status for offline recognition. It refreshes automatically and keeps the name list in memory. It does not query phone numbers or email addresses.\n\nTurn this off to clear the list. Words you save yourself and existing dictation history stay until you remove them.","Continue"){
            if(NameBook.granted()) { Settings.set("contacts",true); NameBook.refresh() }
            else requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS),45)
        }
    }
    private fun dictionary(){
        content.group("Contacts").apply {
            val sw=Switch(this@MainActivity).apply {
                contentDescription="Use contact names automatically"
                setOnClickListener { isChecked=Settings.contacts && NameBook.granted(); askContacts() }
            }
            contactSwitch=sw
            item("Use contact names automatically","Favourite names get priority. Names stay on this device.",sw){sw.performClick()}
            nameStatus=label("",14,false,muted).apply { pad(0,12); tap { NameBook.refresh() } }
            put(nameStatus!!)
        }
        content.gap(18)
        content.put(row().apply {
            put(action("Add word",true){ editEntry() },0,wrap,1f)
            put(action("Import"){document(false)},0,wrap,.8f)
            put(action("Export"){document(true)},0,wrap,.8f)
        })
        content.gap(12)
        content.put(label("Add names or phrases, or teach a spelling such as “kay zolo” → “KXOLO”. Tap a contact to save a preferred spelling.",14,false,muted))
        content.gap(12)
        val search=field("Search words and contacts",filter)
        search.addTextChangedListener(object:android.text.TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){}
            override fun afterTextChanged(s:android.text.Editable?){filter=s.toString(); shownRows=20; drawMatches()}
        })
        content.put(search)
        matches=column()
        content.put(matches!!)
        refreshNames()
    }
    private fun drawMatches(){
        val box=matches ?: return
        box.removeAllViews()
        val query=filter.trim()
        val entries=Lexicon.entries
        val names=NameBook.snapshot().list
        val count=entries.size
        val group=box.group("Personal · $count / 2,000")
        val own=entries.filter { it.text.contains(query,true) || it.heard.contains(query,true) }
        for(e in own.take(shownRows)) group.item(e.text,if(e.heard.isBlank()) "Preferred spelling" else "Heard as “${e.heard}”"){editEntry(e)}
        if(own.isEmpty()) group.item(if(count==0) "Add a word to get started" else "No personal matches")
        val selected=names.asSequence().filter{it.contains(query,true)}.take(shownRows+1).toList()
        if(selected.isNotEmpty()) {
            val list=box.group("From contacts")
            for(name in selected.take(shownRows)) list.item(name){editEntry(prefill=name)}
        }
        if(own.size>shownRows || selected.size>shownRows) box.put(action("Show more"){shownRows+=20;drawMatches()})
    }
    private fun field(prompt:String,value:String="",multi:Boolean=false)=EditText(this).apply {
        background=rect(paper,12); pad(12,12); typeface=face; textSize=16f
        hint=prompt; contentDescription=prompt; setTextColor(ink); setHintTextColor(muted)
        inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            (if(multi) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        isSingleLine=!multi
        maxLines=if(multi) 6 else 1
        importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
        setText(value); setSelection(length())
    }
    private fun editEntry(old:Entry?=null,prefill:String="",source:String=""){
        val target=field("Write this",old?.text ?: prefill)
        val heard=field("Heard as (optional)",old?.heard ?: source)
        val body=column().apply { pad(18,10); put(target); gap(10); put(heard) }
        val builder=AlertDialog.Builder(this).setTitle(if(old==null)"Add a word" else "Edit word")
            .setMessage("Use up to 100 characters per field. Leave Heard as blank for a name or term.")
            .setView(body).setPositiveButton("Save",null).setNegativeButton("Cancel",null)
        if(old!=null) builder.setNeutralButton("Delete"){_,_->Lexicon.save(Lexicon.entries-old)}
        val d=builder.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val entry=Entry(target.text.toString().trim(),heard.text.toString().trim())
            val rest=Lexicon.entries.filter { it!=old }
            when {
                !entry.valid()->target.error="Use 1–100 characters and one line per field"
                rest.any { it.key==entry.key }->heard.error="This phrase is already saved. Edit its entry."
                rest.size>=Lexicon.LIMIT->target.error="Dictionary is full"
                else->{ Lexicon.save(listOf(entry)+rest); d.dismiss(); toast("Word saved") }
            }
        }
    }
    private fun revise(stamp:Long,original:String){
        val box=field("Correct your dictation",original,true)
        val remember=CheckBox(this).apply { text="Learn the changed phrase"; setTextColor(ink) }
        val body=column().apply { pad(16,8); put(box); put(remember) }
        val d=AlertDialog.Builder(this).setTitle("Edit recent dictation")
            .setMessage("This edits your local history. Review a spelling rule before saving it for future dictations.")
            .setView(body).setPositiveButton("Save",null).setNegativeButton("Cancel",null).show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val changed=box.text.toString().trim()
            if(changed.isBlank()) {box.error="Enter some text";return@setOnClickListener}
            History.revise(stamp,changed)
            d.dismiss()
            if(remember.isChecked && changed!=original) {
                val diff=Lexicon.difference(original,changed)
                if(diff!=null) editEntry(prefill=diff.text,source=diff.heard)
                else dialog("History updated","Choose a short phrase to remember in Your words.","Add word"){editEntry()}
            }
        }
    }
    @Suppress("DEPRECATION")
    private fun document(export:Boolean) {
        val i=if(export) Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json")
            .putExtra(Intent.EXTRA_TITLE,"Keyless-words.json") else Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
        i.addCategory(Intent.CATEGORY_OPENABLE)
        val msg=if(export) "Save only your personal words and corrections. Synced contacts and recent dictations are excluded. Choose a private destination."
            else "Choose a Keyless JSON file or a UTF-8 text file with one phrase per line. Existing entries take priority."
        dialog(if(export)"Export dictionary" else "Import dictionary",msg,"Choose file"){
            try { startActivityForResult(i,if(export) 52 else 51) }
            catch(_:ActivityNotFoundException){toast("No file picker available")}
        }
    }
    @Suppress("DEPRECATION","OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==53) refreshAdmin()
        if(requestCode !in 51..52 || resultCode!=RESULT_OK) return
        val uri=data?.data?.takeIf { it.scheme=="content" } ?: return
        val resolver=contentResolver
        val exported=Lexicon.entries
        kotlin.concurrent.thread {
            val result=runCatching {
                if(requestCode==52) {
                    checkNotNull(resolver.openOutputStream(uri,"wt")).bufferedWriter().use { it.write(Lexicon.encode(exported)) }
                    emptyList()
                } else {
                    val bytes=checkNotNull(resolver.openInputStream(uri)).use { input ->
                        val buf=ByteArray(8192)
                        val out=java.io.ByteArrayOutputStream()
                        while(true){
                            val n=input.read(buf)
                            if(n<0) break
                            require(out.size()+n<=2_000_000)
                            out.write(buf,0,n)
                        }
                        out.toByteArray()
                    }
                    Lexicon.decode(bytes.decodeToString(throwOnInvalidSequence=true).removePrefix("\uFEFF"))
                }
            }
            runOnUiThread {
                if(isDestroyed || isFinishing) return@runOnUiThread
                val rows=result.getOrNull()
                if(rows==null) dialog("File unavailable","Check file access. Imports accept up to 2,000 words, 100 characters each, and 2 MB.")
                else if(requestCode==52) toast("Personal dictionary exported")
                else {
                    val merged=(Lexicon.entries+rows).distinctBy { it.key }
                    if(merged.size>Lexicon.LIMIT) toast("Too many words. No changes made.")
                    else if(merged.size==Lexicon.entries.size) toast("No new entries")
                    else dialog("Import words?","Add ${merged.size-Lexicon.entries.size} personal entries?","Import"){Lexicon.save(merged)}
                }
            }
        }
    }
    private var adminState:TextView?=null
    private fun refreshAdmin(){adminState?.text=if(LocalAdmin.active(this)) "Active" else "Off"}
    private fun manageAdmin(){
        if(LocalAdmin.active(this)){
            dialog("Remove administrator?","Dictation and your saved words will keep working.","Remove"){
                runCatching { LocalAdmin.remove(this) }.onFailure { toast("Use Device admin apps in Android settings") }
                refreshAdmin()
                header.postDelayed({refreshAdmin()},800)
            }
        } else dialog("Device administrator","Optional registration only. No device control policies are requested. This cannot grant Accessibility, enable the microphone or prevent Android from stopping the app. Deactivate it here or under Device admin apps before uninstalling.","Review"){
            try { startActivityForResult(LocalAdmin.request(this),53) }
            catch(_:RuntimeException){toast("Device administration unavailable on this phone")}
        }
    }
    private var engineLabel:TextView?=null
    private fun refreshEngine(){
        val n=Packs.devProgress()
        engineLabel?.text=when {
            n!=null && n<0 -> "Stopping…"
            n!=null -> "${100*n/Packs.dev.bytes}%"
            Settings.developer && Packs.installed(Packs.dev) -> "Dev"
            else -> "Standard"
        }
    }
    private fun engine(){
        val busy=Packs.devProgress()!=null
        val installed=Packs.installed(Packs.dev)
        val choices=mutableListOf("Standard · multilingual",when{
            busy -> "Cancel download"
            installed -> "TinyASR Dev · English"
            else -> "Get TinyASR Dev · 33.4 MB"
        })
        if(installed) choices.add("Remove TinyASR Dev")
        AlertDialog.Builder(this).setTitle("Speech model").setItems(choices.toTypedArray()){_,i->
            when {
                i==0 -> Settings.set("developer",false)
                i==2 -> dialog("Remove TinyASR Dev?","English will use the bundled model.","Remove"){Packs.remove(Packs.dev.id);refreshEngine()}
                busy -> Packs.stop(Packs.dev.id)
                installed -> {
                    Settings.set("developer",true)
                    if("en" !in Settings.languages) Settings.set("languages",Settings.languages+"en")
                }
                else -> dialog("Download TinyASR Dev?","G1600 by reubenroy is tuned for English technical terms. Download from Hugging Face, then select it here. Other languages keep their standard models. Recognition runs offline.","Download"){Packs.download(Packs.dev.id)}
            }
            refreshEngine()
        }.setNegativeButton("Close",null).show()
    }
    private fun pickColor(key:String,initial:Int,changed:()->Unit){
        val value=field("#RRGGBB",String.format("#%06X",initial and 0xffffff))
        val body=column().apply { pad(14,10) }
        val names=listOf("Green","Blue","Purple","Red","Amber","Teal","White","Charcoal")
        val colors=listOf("#22C55E","#3B82F6","#A855F7","#EF4444","#F59E0B","#14B8A6","#FFFFFF","#27272A")
        val sample=label("Preview",16,true).apply{gravity=Gravity.CENTER}
        fun paint(c:Int){sample.background=rect(c);sample.setTextColor(contrast(c))}
        paint(initial)
        for(i in 0..1) body.put(row().apply {
            for(j in 0..3) {
                val n=i*4+j
                val hex=colors[n]
                val col=Color.parseColor(hex)
                val square=label(if(initial==col)"✓" else "",18,true,contrast(col)).apply {
                    contentDescription=names[n];gravity=Gravity.CENTER;background=rect(col,14)
                    tap {value.setText(hex);paint(col)}
                }
                addView(square,LinearLayout.LayoutParams(0,dp(48),1f).apply{setMargins(dp(3),dp(3),dp(3),dp(3))})
            }
        })
        body.gap(10);body.put(value);body.gap(10);body.put(sample,fill,dp(46))
        value.addTextChangedListener(object:android.text.TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){}
            override fun afterTextChanged(s:android.text.Editable?){parseHex(s.toString())?.let{paint(it)}}
        })
        val d=AlertDialog.Builder(this).setTitle(if(key=="idleColor")"Idle colour" else "Recording colour")
            .setView(body).setNegativeButton("Cancel",null).setPositiveButton("Apply",null).show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val col=parseHex(value.text.toString())
            if(col==null)value.error="Enter a six-digit HEX colour"
            else {Settings.set(key,col);changed();d.dismiss()}
        }
    }
    private fun parseHex(s:String):Int? {
        val hex=s.trim().removePrefix("#")
        return if(hex.matches(Regex("[a-fA-F0-9]{6}"))) Color.parseColor("#"+hex) else null
    }
    private fun contrast(c:Int)=if(Color.luminance(c)>.179f) Color.BLACK else Color.WHITE
    private fun LinearLayout.adjust(title:String,key:String,low:Int,high:Int,value:Int,units:String,change:()->Unit){
        gap(12)
        val caption=label("$title · $value$units",15,true)
        put(caption)
        put(SeekBar(this@MainActivity).apply {
            contentDescription=title; max=high-low;progress=value-low
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(s:SeekBar){}
                override fun onStopTrackingTouch(s:SeekBar){}
                override fun onProgressChanged(s:SeekBar,n:Int,user:Boolean){
                    if(!user) return
                    val x=low+n
                    caption.text="$title · $x$units"
                    Settings.set(key,x)
                    change()
                }
            })
        },fill,dp(48))
    }
    private fun LinearLayout.appearance(){
        val preview=icon(R.drawable.ic_mic,"Mic preview")
        val stage=app.keyless.local.bubble.PulseFrame(this@MainActivity)
        val idle=View(this@MainActivity)
        val recording=View(this@MainActivity)
        val holder=FrameLayout(this@MainActivity)
        stage.addView(preview)
        holder.addView(stage,FrameLayout.LayoutParams(wrap,wrap,Gravity.CENTER))
        fun refresh(){
            val size=dp(Settings.size)
            preview.layoutParams=FrameLayout.LayoutParams(size,size).apply{setMargins(dp(10),dp(10),dp(10),dp(10))}
            preview.pad(Settings.size/4,Settings.size/4)
            preview.background=rect(Settings.idleColor,48)
            preview.setColorFilter(contrast(Settings.idleColor))
            preview.alpha=Settings.opacity/100f
            idle.background=rect(Settings.idleColor,20)
            recording.background=rect(Settings.recordColor,20)
        }
        fun demo(){
            stage.start(false)
            stage.level=.8f
            stage.removeCallbacks(endDemo)
            stage.postDelayed(endDemo,3000)
        }
        previewStage=stage
        put(holder,fill,dp(102))
        put(action("Preview pulse"){demo()})
        fun swatch(v:View)=FrameLayout(this@MainActivity).apply {addView(v,FrameLayout.LayoutParams(dp(32),dp(32)))}
        item("Idle colour","Choose a preset or enter HEX",swatch(idle)){pickColor("idleColor",Settings.idleColor){refresh()}}
        item("Recording colour","Pulse and recording controls",swatch(recording)){pickColor("recordColor",Settings.recordColor){refresh();demo()}}
        refresh()
        adjust("Size","size",32,80,Settings.size," dp"){refresh()}
        adjust("Opacity","opacity",25,100,Settings.opacity,"%"){refresh()}
        toggle("Pulse while active","Responds to your voice and slows while processing","pulse",Settings.pulse)
        adjust("Pulse speed","speed",50,200,Settings.speed,"%"){demo()}
        adjust("Pulse intensity","intensity",10,100,Settings.intensity,"%"){demo()}
        put(action("Reset appearance"){Settings.resetAppearance();show(1)})
    }
    private var previewStage:app.keyless.local.bubble.PulseFrame?=null
    private val endDemo=Runnable {previewStage?.stop()}
    private fun languages() {
        packRows.clear()
        content.put(label("Select one or more languages. When several are on, Keyless Local Plus detects which one you speak.",15,false,muted).apply { pad(4,12) })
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
