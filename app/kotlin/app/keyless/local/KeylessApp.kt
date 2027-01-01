package app.keyless.local

import android.app.Application
import app.keyless.local.data.History
import app.keyless.local.data.Settings
import app.keyless.local.speech.Packs
import app.keyless.local.speech.Speech

class KeylessApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Settings.init(this)
        app.keyless.local.data.Lexicon.init(this)
        app.keyless.local.data.NameBook.init(this)
        History.init(this)
        Packs.init(this)
        Speech.init(this)
    }
}
