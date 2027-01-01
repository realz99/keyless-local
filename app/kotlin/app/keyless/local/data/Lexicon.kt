package app.keyless.local.data

import org.json.JSONArray
import org.json.JSONObject

data class Entry(val text:String, val heard:String="") {
    val key get()=heard.ifEmpty { text }.lowercase()
    fun valid()=text.isNotBlank() && listOf(text,heard).all { it.length<=100 && it.none(Char::isISOControl) }
}

class Names(val list:List<String>) {
    // Full-name casing is safe to restore. Avoid turning every occurrence of a common word into a first name.
    val index=PhraseIndex(list.filter { ' ' in it }.map { Entry(it) })
}

class PhraseIndex(entries:List<Entry>) {
    private class Node {
        val next=HashMap<String,Node>()
        var value:String?=null
    }
    private val root=Node()
    private val token=Regex("\\S+")
    private fun clean(s:String)=s.trimStart('“','"','(','[').trimEnd('.',',','!', '?',':',';',')',']','”','"').lowercase()
    init {
        for(e in entries) {
            var node=root
            for(t in token.findAll(e.key)) node=node.next.getOrPut(clean(t.value)){Node()}
            node.value=e.text
        }
    }
    data class Hit(val end:Int,val replacement:String)
    private fun match(keys:List<String>,i:Int):Hit? {
        var node=root
        var best:Hit?=null
        for(j in i until keys.size) {
            node=node.next[keys[j]] ?: break
            node.value?.let { best=Hit(j,it) }
        }
        return best
    }
    fun apply(text:String,contacts:PhraseIndex):String {
        val tokens=token.findAll(text).toList()
        val keys=tokens.map { clean(it.value) }
        val out=StringBuilder()
        var pos=0
        var i=0
        while(i<tokens.size) {
            val hit=match(keys,i) ?: contacts.match(keys,i)
            if(hit==null || keys[i].isBlank()) { i++; continue }
            val first=tokens[i]
            val last=tokens[hit.end]
            val start=first.range.first+first.value.takeWhile { it in "“\"([" }.length
            val end=last.range.last+1-last.value.takeLastWhile { it in ".,!?:;)]”\"" }.length
            if(end<=start || text.substring(start,end).contains('\n')) { i++; continue }
            out.append(text,pos,start).append(hit.replacement)
            pos=end
            i=hit.end+1
        }
        return out.append(text,pos,text.length).toString()
    }
}

object Lexicon {
    fun difference(before:String,after:String):Entry? {
        fun parts(s:String)=s.trim().split(Regex("\\s+")).map { it.trim('.',',','!','?',':',';') }
        val a=parts(before)
        val b=parts(after)
        val common=minOf(a.size,b.size)
        var start=0
        while(start<common && a[start]==b[start]) start++
        var end=0
        while(end<common-start && a[a.lastIndex-end]==b[b.lastIndex-end]) end++
        if(start+end>=common) return null
        val e=Entry(b.subList(start,b.size-end).joinToString(" "),a.subList(start,a.size-end).joinToString(" "))
        return e.takeIf { it.valid() && it.heard.isNotBlank() }
    }
    const val LIMIT=2000
    private lateinit var prefs:android.content.SharedPreferences
    @Volatile var entries:List<Entry> = emptyList()
        private set
    @Volatile private var index=PhraseIndex(emptyList())
    fun init(c:android.content.Context) {
        prefs=c.getSharedPreferences("dictionary",0)
        val data=prefs.getString("entries",null)
        update(if(data==null) Settings.words.map { Entry(it) } else runCatching { decode(data) }.getOrDefault(emptyList()))
    }
    private fun update(list:List<Entry>) {
        entries=list
        index=PhraseIndex(list.sortedBy { it.heard.isNotEmpty() })
    }
    fun save(list:List<Entry>) {
        val unique=list.distinctBy { it.key }
        require(unique.size<=LIMIT && unique.all { it.valid() })
        update(unique)
        prefs.edit().putString("entries",encode(unique)).apply()
        Bus.send("dictionary")
    }
    fun encode(list:List<Entry>)=JSONObject().put("version",1).put("words",JSONArray(list.map {
        JSONObject().put("text",it.text).put("heard",it.heard)
    })).toString(2)
    fun decode(data:String):List<Entry> {
        val rows=if(data.trimStart().startsWith("{")) {
            val j=JSONObject(data)
            require(j.getInt("version")==1)
            val a=j.getJSONArray("words")
            require(a.length()<=LIMIT)
            List(a.length()) { a.getJSONObject(it).run { Entry(getString("text").trim(),optString("heard").trim()) } }
        } else data.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(LIMIT+1).map { Entry(it) }.toList()
        require(rows.size<=LIMIT && rows.all { it.valid() })
        return rows.distinctBy { it.key }
    }
    fun hints():List<String> {
        val custom=entries.map { it.text }.distinct()
        val names=NameBook.snapshot().list
        val chosen=linkedSetOf<String>()
        chosen.addAll(custom.take(48))
        chosen.addAll(names.take(64-chosen.size))
        chosen.addAll(custom.take(64))
        return chosen.take(64)
    }
    fun correct(s:String)=index.apply(s,NameBook.snapshot().index)
}
