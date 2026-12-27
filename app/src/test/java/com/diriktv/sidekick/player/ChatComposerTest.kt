package com.diriktv.sidekick.player

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatComposerTest {
    private val picked = mapOf("KEKW" to 37226, "Clap" to 37218)

    @Test fun `picked emotes are sent in Kick's form`() =
        assertEquals("nice [emote:37226:KEKW] [emote:37218:Clap]", ChatComposer.encode("nice :KEKW: :Clap:", picked))

    @Test fun `emotes picked twice and typed colons survive`() =
        assertEquals("[emote:37226:KEKW][emote:37226:KEKW] at 10:30:15 :nope:", ChatComposer.encode(":KEKW::KEKW: at 10:30:15 :nope:", picked))

    @Test fun `Arabic text is left as it is`() =
        assertEquals("مرحبا [emote:37218:Clap]", ChatComposer.encode("مرحبا :Clap:", picked))

    @Test fun `speech is added after what was typed`() {
        assertEquals("hello", ChatComposer.join("", "hello"))
        assertEquals("hi there chat", ChatComposer.join("hi ", "there chat"))
    }
}
