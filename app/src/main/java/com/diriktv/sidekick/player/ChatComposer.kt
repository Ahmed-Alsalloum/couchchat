package com.diriktv.sidekick.player

import android.annotation.SuppressLint
import android.content.Intent
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.ComponentDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.diriktv.sidekick.R
import com.diriktv.sidekick.data.KickApi
import com.diriktv.sidekick.data.PhoneChat
import com.diriktv.sidekick.ui.AppFonts
import com.diriktv.sidekick.ui.LoginActivity
import com.diriktv.sidekick.ui.dp
import com.diriktv.sidekick.ui.font
import com.diriktv.sidekick.ui.loadThumb
import com.diriktv.sidekick.ui.setVisible
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Writing in chat with the remote: a bar at the top of the screen (the TV's keyboard opens at the
 * bottom) to type in, speak into, or pick emotes from. The stream and its chat stay in view.
 */
internal class ChatComposer private constructor(private val act: PlayerActivity, private val slug: String, private val chatroomId: Int) {
    companion object {
        const val MAX_LENGTH = 500
        /** Languages the microphone can listen for; the first is the TV's own. */
        private val VOICE_LANGUAGES = listOf(
            null to null, "en-US" to "English", "ar-SA" to "العربية", "es-ES" to "Español",
            "pt-BR" to "Português", "tr-TR" to "Türkçe", "fr-FR" to "Français", "de-DE" to "Deutsch",
        )
        /** A message that wasn't sent, kept for the next time the box opens on that channel. */
        private var draft: Pair<String, String>? = null

        fun show(act: PlayerActivity) {
            val c = act.channel
            if (c == null || c.chatroomId == 0 || act.mode == PlayerActivity.Mode.VOD) {
                act.controls.flashOsd(act.getString(R.string.composer_not_ready), R.drawable.ic_chat, 2500)
                return
            }
            if (KickApi.authToken == null) {
                android.widget.Toast.makeText(act, R.string.composer_sign_in, android.widget.Toast.LENGTH_LONG).show()
                act.startActivity(Intent(act, LoginActivity::class.java))
                return
            }
            ChatComposer(act, c.slug, c.chatroomId).open(c.username)
        }

        private val EMOTE = Regex(":([A-Za-z0-9_]+):")

        /** Turns the `:name:` of each picked emote into the form Kick's chat uses. */
        fun encode(text: String, picked: Map<String, Int>): String =
            EMOTE.replace(text) { m -> picked[m.groupValues[1]]?.let { "[emote:$it:${m.groupValues[1]}]" } ?: m.value }

        /** [typed] with [spoken] added after it, with one space between. */
        fun join(typed: String, spoken: String): String =
            if (typed.isBlank()) spoken else typed.trimEnd() + " " + spoken
    }

    /** One tile of the emote row: a Kick emote ([id] set) or a 7TV one, which is sent as its name. */
    private class Tile(val name: String, val url: String, val id: Int?)

    @SuppressLint("InflateParams") // a dialog's content: it has no parent yet
    private val root = LayoutInflater.from(act).inflate(R.layout.dialog_composer, null)
    private val dialog = ComponentDialog(act, R.style.KickSheet)
    private val field: EditText = root.findViewById(R.id.composerText)
    private val mic: ImageButton = root.findViewById(R.id.composerMic)
    private val send: ImageButton = root.findViewById(R.id.composerSend)
    private val language: TextView = root.findViewById(R.id.composerLanguage)
    private val status: TextView = root.findViewById(R.id.composerStatus)
    private val emotes: RecyclerView = root.findViewById(R.id.composerEmotes)
    private val picked = HashMap<String, Int>()
    private val sp = act.getSharedPreferences("sidekick", android.content.Context.MODE_PRIVATE)
    private var voiceLanguage = sp.getInt("voice_language", 0).coerceIn(VOICE_LANGUAGES.indices)
    private var sending: Job? = null
    /** What was in the box before the microphone started adding to it. */
    private var before = ""

    private val speech = SpeechInput(act, object : SpeechInput.Listener {
        override fun onListening() = note(act.getString(R.string.composer_listening))
        override fun onText(text: String, final: Boolean) {
            put(join(before, text))
            if (final) {
                micOn(false)
                note(act.getString(R.string.composer_check))
                send.requestFocus()
            }
        }
        override fun onProblem(message: Int) {
            micOn(false)
            note(act.getString(message), error = true)
        }
        override fun onLevel(level: Float) {
            mic.scaleX = 1f + level * 0.15f
            mic.scaleY = mic.scaleX
        }
    })

    private fun open(channel: String) {
        dialog.setContentView(root)
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.TOP)
            setDimAmount(0f)
            // Stays put at the top; the keyboard covers the bottom of the stream instead.
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        }
        root.findViewById<TextView>(R.id.composerTitle).text = act.getString(R.string.composer_to, channel)
        field.apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_FULLSCREEN
            filters = arrayOf(InputFilter.LengthFilter(MAX_LENGTH))
            font(AppFonts.Weight.REGULAR)
            setOnEditorActionListener { _, action, event ->
                val enter = event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                if (action == EditorInfo.IME_ACTION_SEND || action == EditorInfo.IME_ACTION_DONE || enter) { submit(); true } else false
            }
            setOnClickListener { keyboard(true) }
        }
        draft?.takeIf { it.first == slug }?.let { put(it.second) }
        mic.setVisible(speech.available)
        language.setVisible(speech.available)
        mic.setOnClickListener { if (speech.listening) stopListening() else listen() }
        send.setOnClickListener { submit() }
        language.setOnClickListener {
            stopListening()
            voiceLanguage = (voiceLanguage + 1) % VOICE_LANGUAGES.size
            sp.edit().putInt("voice_language", voiceLanguage).apply()
            showLanguage()
        }
        showLanguage()
        note(act.getString(if (speech.available) R.string.composer_hint_voice else R.string.composer_hint))
        loadEmotes()

        // The OK press that opened this may still be held: its release isn't meant for the box.
        var armed = false
        dialog.setOnKeyListener { _, _, event ->
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) armed = true
            !armed
        }
        val leaving = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY || (event == Lifecycle.Event.ON_STOP && !speech.away)) dialog.dismiss()
        }
        act.lifecycle.addObserver(leaving)
        dialog.setOnDismissListener {
            act.lifecycle.removeObserver(leaving)
            speech.close()
            val left = field.text.toString()
            draft = if (left.isBlank()) null else slug to left
            if (act.controls.up) act.controls.scheduleHide()
        }
        act.controls.hide()
        dialog.show()
        field.requestFocus()
    }

    private fun keyboard(show: Boolean) {
        val imm = act.getSystemService(InputMethodManager::class.java) ?: return
        if (show) imm.showSoftInput(field, 0) else imm.hideSoftInputFromWindow(field.windowToken, 0)
    }

    private fun put(text: String) {
        field.setText(text)
        field.setSelection(field.text.length)
    }

    private fun note(text: String, error: Boolean = false) {
        status.text = text
        status.setTextColor(act.getColor(if (error) R.color.error_text else R.color.text_secondary))
    }

    private fun showLanguage() {
        language.text = VOICE_LANGUAGES[voiceLanguage].second ?: act.getString(R.string.composer_tv_language)
    }

    // region microphone

    private fun listen() {
        if (sending?.isActive == true) return
        keyboard(false)
        before = field.text.toString()
        micOn(true)
        note(act.getString(R.string.composer_starting))
        speech.start(VOICE_LANGUAGES[voiceLanguage].first)
    }

    private fun stopListening() {
        if (!speech.listening) return
        speech.cancel()
        micOn(false)
        note(act.getString(R.string.composer_hint_voice))
    }

    private fun micOn(on: Boolean) {
        mic.isActivated = on
        if (!on) { mic.scaleX = 1f; mic.scaleY = 1f }
    }

    // endregion

    private fun submit() {
        if (sending?.isActive == true) return
        stopListening()
        val text = field.text.toString().trim()
        if (text.isEmpty()) return note(act.getString(R.string.phone_chat_empty), error = true)
        // The stream may have moved on (a raid) while this was being written.
        if (!act.slug.equals(slug, true)) return note(act.getString(R.string.composer_channel_changed), error = true)
        keyboard(false)
        note(act.getString(R.string.composer_sending))
        sending = act.lifecycleScope.launch {
            val error = KickApi.sendChat(chatroomId, encode(text, picked))
            if (error == null) {
                field.setText("")
                dialog.dismiss()
                act.controls.flashOsd(act.getString(R.string.composer_sent), R.drawable.ic_check)
            } else {
                note(PhoneChat.explain(error).resolve(act), error = true)
                field.requestFocus()
            }
        }
    }

    // region emotes

    private fun loadEmotes() {
        val sevenTv = act.chat.adapter.thirdPartyEmotes.entries.take(80).map { Tile(it.key, it.value, null) }
        emotes.layoutManager = LinearLayoutManager(act, LinearLayoutManager.HORIZONTAL, false)
        emotes.itemAnimator = null
        show(sevenTv)
        act.lifecycleScope.launch {
            val kick = runCatching { KickApi.emotes(slug) }.getOrNull() ?: return@launch
            // The channel's free emotes first, then Kick's own, then the subscriber-only ones.
            val sorted = kick.sortedBy { (if (it.subsOnly) 10 else 0) + when (it.set) { "channel" -> 0; "global" -> 1; else -> 2 } }
            // Someone already moving along the row keeps their place.
            if (!emotes.hasFocus()) show(sorted.map { Tile(it.name, it.url, it.id) } + sevenTv)
        }
    }

    private fun show(tiles: List<Tile>) {
        emotes.setVisible(tiles.isNotEmpty())
        emotes.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = tiles.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val v = ImageView(act).apply {
                    layoutParams = RecyclerView.LayoutParams(act.dp(42), act.dp(42)).apply { marginEnd = act.dp(4) }
                    setPadding(act.dp(6), act.dp(6), act.dp(6), act.dp(6))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setBackgroundResource(R.drawable.bg_key)
                    isFocusable = true
                }
                return object : RecyclerView.ViewHolder(v) {}
            }
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val t = tiles[position]
                (holder.itemView as ImageView).apply {
                    contentDescription = t.name
                    loadThumb(t.url)
                    setOnClickListener { pick(t) }
                }
            }
        }
    }

    private fun pick(t: Tile) {
        stopListening()
        if (t.id != null) picked[t.name] = t.id
        put(join(field.text.toString(), if (t.id != null) ":${t.name}:" else t.name) + " ")
    }

    // endregion
}
