package com.oldchat.material.data.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaRefTest {
    @Test
    fun `parses pub and chat scoped refs`() {
        val pub = parseMediaRef("ocmedia://pub/123/orig")!!
        assertEquals(0L, pub.chatId)
        assertEquals(123L, pub.mediaId)
        assertEquals(MediaRef.Kind.ORIG, pub.kind)

        val chat = parseMediaRef("ocmedia://987654321/42/thumb")!!
        assertEquals(987654321L, chat.chatId)
        assertEquals(42L, chat.mediaId)
        assertEquals(MediaRef.Kind.THUMB, chat.kind)
    }

    @Test
    fun `rejects unknown kinds and malformed urls`() {
        assertNull(parseMediaRef("ocmedia://pub/1/large"))
        assertNull(parseMediaRef("ocmedia://pub/0/orig"))
        assertNull(parseMediaRef("https://oc.mcl0.cn/a.png"))
        assertNull(parseMediaRef("ocmedia://pub/abc/orig"))
        assertNull(parseMediaRef("ocmedia://pub/12/orig?x=1"))
    }

    @Test
    fun `avatar falls back to media id in pub scope`() {
        val ref = avatarMediaRef("", 55L)!!
        assertEquals(0L, ref.chatId)
        assertEquals(55L, ref.mediaId)
        assertEquals(MediaRef.Kind.THUMB, ref.kind)
        assertNull(avatarMediaRef("", null))
    }

    @Test
    fun `media ref from url extracts trailing id and kind`() {
        val ref = mediaRefFromUrl("https://cdn.example.com/media/88/orig")!!
        assertEquals(88L, ref.mediaId)
        assertEquals(MediaRef.Kind.ORIG, ref.kind)
    }
}